package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.OutingKind
import io.github.luna.autosinin.protocol.pet.PetCaps
import io.github.luna.autosinin.protocol.pet.PetFatigueText
import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.PetValues
import io.github.luna.autosinin.protocol.pet.StartedStory
import io.github.luna.autosinin.protocol.pet.StoryOutcome
import io.github.luna.autosinin.protocol.pet.StoryStatus
import io.github.luna.autosinin.protocol.pet.api.PetApis
import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.TaskState
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.roundToLong
import kotlin.random.Random

/** 一轮巡检的结果（写入任务流水，并给调度器算下次唤醒）。 */
data class PetCycleOutcome(
    val uin: String,
    val ok: Boolean,
    val skipped: Boolean = false,
    val detail: String,
    val actions: List<String> = emptyList(),
    val nextWakeAtMs: Long = 0,
    val pendingStoryId: String = "",
    val durationMs: Long = 0,
)

/**
 * 单账号宠物巡检执行器（拆解自 `optimizer/AutoRunner.kt` 的巨石循环）。
 *
 * 一轮固定四步：**读快照 → 算决策 → 执单步 → 写账本**。
 * 与服务端调度的关系：本类无状态（状态全在 [PetAccountState] / SQLite），
 * 由 [PetSchedulerService] 在账号处于在线窗口且长连接就绪时按 nextWakeAtMs 调用。
 *
 * 写包语义与风控沿用原项目：
 *  - 所有写命令 one-shot，绝不重发；生效判定靠后续数值复查；
 *  - 喂食/洗澡撞 “Ban state” 进指数冷却，语义性连拒 3 次当天跳过；
 *  - 付费/点券分支默认硬锁；金币直购受预留金 + 当日支出上限约束。
 */
fun interface PetCycleExecutor {
    fun runOnce(uin: String, trigger: String): PetCycleOutcome
}

class PetCycleRunner(
    private val store: PetLedgerStore,
    private val runtime: PetRuntime,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val random: Random = Random.Default,
    private val windowEndAt: (String, Long) -> Long = { _, _ -> 0L },
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai"),
    private val log: (String, String) -> Unit = { tag, msg -> ServerLog.i(tag, msg) },
    /** webhook 通知（url, text）；默认关闭，Main 注入 PetWebhookNotifier。 */
    private val notifier: (String, String) -> Unit = { _, _ -> },
) : PetCycleExecutor {

    /** 同一 uin 的巡检串行化：调度器与手动触发并发时也只允许一轮在跑（写命令绝不允许交叠）。 */
    private val uinLocks = ConcurrentHashMap<String, ReentrantLock>()

    override fun runOnce(uin: String, trigger: String): PetCycleOutcome =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { runOnceLocked(uin, trigger) }

    private fun runOnceLocked(uin: String, trigger: String): PetCycleOutcome {
        val startedAt = clock()
        val cfg = store.loadConfig(uin)
        // 手动触发是显式操作，允许在总开关关闭时临时跑一轮；自动调度仍严格看 enabled。
        if (!cfg.enabled && trigger != "manual") {
            return PetCycleOutcome(uin, ok = true, skipped = true, detail = "宠物托管未开启（配置 enabled=false）", durationMs = 0)
        }
        val today = java.time.Instant.ofEpochMilli(startedAt)
            .atZone(zone)
            .toLocalDate()
            .format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE)
        var state = store.loadState(uin).rolledTo(today, startedAt, buildReport = cfg.dailyReportOn)
        val initialAlertKeys = state.alerts.map { "${it.id}|${it.incident}" }.toSet()
        val actions = ArrayList<String>()
        var fatal: Throwable? = null
        var nextWake = startedAt + cfg.idleRecheckSeconds * 1000L

        if (state.pausedUntilMs > startedAt) {
            val text = "已暂停到 ${clockText(state.pausedUntilMs)}${if (state.pauseReason.isBlank()) "" else "（${state.pauseReason}）"}"
            state = state.copy(lastAction = text, nextWakeAtMs = state.pausedUntilMs)
            store.saveState(uin, state)
            store.recordRun(
                uin = uin,
                taskKey = PetLedgerStore.TASK_KEY_CYCLE,
                ok = true,
                pending = state.pending != null,
                detail = "[$trigger] $text",
                durationMs = 0,
                day = today,
            )
            return PetCycleOutcome(
                uin = uin,
                ok = true,
                detail = text,
                nextWakeAtMs = state.pausedUntilMs,
                pendingStoryId = state.pending?.storyId.orEmpty(),
                durationMs = 0,
            )
        }

        if (cfg.nightPauseEnabled) {
            val arm = PetPauseGate.armMs(startedAt, zone, cfg.nightStartMin, cfg.nightEndMin)
            if (arm != null) {
                val text = "夜间暂停中（${clockText(startedAt)}，${cfg.nightStartMin / 60}:${"%02d".format(cfg.nightStartMin % 60)}–${cfg.nightEndMin / 60}:${"%02d".format(cfg.nightEndMin % 60)} 不发包）"
                state = state.copy(lastCycleAtMs = startedAt, lastAction = text, nextWakeAtMs = startedAt + arm)
                store.saveState(uin, state)
                store.recordRun(
                    uin = uin,
                    taskKey = PetLedgerStore.TASK_KEY_CYCLE,
                    ok = true,
                    pending = state.pending != null,
                    detail = "[$trigger] $text",
                    durationMs = 0,
                    day = today,
                )
                return PetCycleOutcome(
                    uin = uin,
                    ok = true,
                    detail = text,
                    nextWakeAtMs = startedAt + arm,
                    pendingStoryId = state.pending?.storyId.orEmpty(),
                    durationMs = 0,
                )
            }
        }

        try {
            val apis = runtime.apis(uin)
            apis.session.adoptPetId(state.petId, state.petName)

            // 1) 身份：每轮读一次本人资料，既拿最新 petId，也验证账号是否开通宠物。
            val profile = apis.session.loadProfile()
                ?: throw PetGateway.PetNotReady("服务器未返回本人宠物资料（账号可能未开通 QQ 宠物）")
            if (profile.petId != state.petId || profile.petName != state.petName) {
                state = state.copy(petId = profile.petId, petName = profile.petName)
            }

            // 2) 面板快照（含金币）。金币基线同时做手动消费校正。
            val values = PetResult.read { apis.profile.values(withGold = true) }
                .getOrNull() ?: throw PetGateway.PetNotReady("读取宠物面板失败")
            state = observeValues(state, cfg, values, startedAt)
            state = refreshProfileDetails(apis, cfg, state, startedAt)
            state = refreshFriendRosterIfDue(apis, cfg, state, startedAt, actions)

            // 3) 每日领取（幂等，按当日计数只做一次）。
            state = runDailyClaims(apis, cfg, state, startedAt, actions)

            // 4) 照顾（体力/清洁低于阈值时先补）。
            state = runCare(apis, cfg, state, startedAt, actions)

            // 5) 进行中的故事：结算 / 召回 / 等待。
            state = handleStory(apis, cfg, state, startedAt, actions)
            if (PetPayMonitor.overallTired(state.fatigueMinutes, cfg.payTiredMinutes)) {
                state = state.withAlert(
                    id = "pay_tired",
                    text = "今日学工已满 ${state.fatigueMinutes / 60}h${state.fatigueMinutes % 60}m，收益已进入疲劳档",
                    nowMs = startedAt,
                    level = "info",
                )
            }

            // 6) 空闲时先看要不要打一场 PK，再按目录决策开新任务。
            if (state.pending == null) {
                state = maybePk(apis, cfg, state, startedAt, actions)
            }
            if (state.pending == null) {
                state = maybeStart(apis, cfg, state, startedAt, actions)
            }

            // 7) 好友互动/代照顾（按间隔节流，失败不影响主循环）。
            state = maybeFriends(apis, cfg, state, startedAt, actions)
            state = maybeFriendCare(apis, cfg, state, startedAt, actions)
            state = maybeSpark(apis, cfg, state, startedAt, actions)
            state = maybePollHiredNotices(apis, cfg, state, startedAt, actions)

            nextWake = state.nextWakeAtMs.takeIf { it > 0 } ?: (startedAt + cfg.idleRecheckSeconds * 1000L)
        } catch (e: PetGateway.PetServerError) {
            fatal = e
            state = state.bump("error").copy(lastError = e.message.orEmpty().take(300), consecutiveFailures = state.consecutiveFailures + 1)
            nextWake = startedAt + backoffMs(state.consecutiveFailures)
            log(TAG, "uin=$uin 业务失败 code=${e.code}: ${e.message}")
        } catch (e: PetGateway.PetNotReady) {
            fatal = e
            state = state.bump("error").copy(lastError = e.message.orEmpty().take(300), consecutiveFailures = state.consecutiveFailures + 1)
            nextWake = startedAt + backoffMs(state.consecutiveFailures)
            log(TAG, "uin=$uin 传输未就绪: ${e.message}")
        } catch (e: Throwable) {
            fatal = e
            state = state.bump("error").copy(lastError = "${e.javaClass.simpleName}: ${e.message}".take(300), consecutiveFailures = state.consecutiveFailures + 1)
            nextWake = startedAt + backoffMs(state.consecutiveFailures)
            log(TAG, "uin=$uin 巡检异常: ${e.javaClass.simpleName}: ${e.message}")
        }

        val finishedAt = clock()
        val meaningful = actions.filterNot { it.startsWith("决策：") }
        state = state.copy(
            lastCycleAtMs = finishedAt,
            nextWakeAtMs = nextWake.coerceAtLeast(finishedAt),
            lastAction = meaningful.lastOrNull()?.take(200) ?: state.lastAction,
        )
        store.saveState(uin, state)
        if (cfg.notifyWebhookEnabled && cfg.notifyWebhookUrl.isNotBlank()) {
            state.alerts
                .filter { "${it.id}|${it.incident}" !in initialAlertKeys }
                .forEach { alert -> notifier(cfg.notifyWebhookUrl, alert.text) }
        }
        val detail = buildString {
            append(if (fatal == null) "ok" else "failed: ${fatal.message?.take(120)}")
            if (actions.isNotEmpty()) append(" | ").append(actions.joinToString(" → ").take(420))
        }
        store.recordRun(
            uin = uin,
            taskKey = PetLedgerStore.TASK_KEY_CYCLE,
            ok = fatal == null,
            pending = state.pending != null,
            detail = "[$trigger] $detail",
            durationMs = finishedAt - startedAt,
            day = today,
        )
        if (fatal == null) {
            val active = state.pending
            store.recordDayState(
                uin = uin,
                key = PetLedgerStore.TASK_KEY_DAILY,
                state = if (active != null) TaskState.PENDING else TaskState.DONE,
                detail = if (active != null) "进行中：${active.kindCn} ${active.name}" else "今日宠物巡检正常",
                day = today,
            )
        }
        return PetCycleOutcome(
            uin = uin,
            ok = fatal == null,
            detail = detail,
            actions = actions,
            nextWakeAtMs = nextWake,
            pendingStoryId = state.pending?.storyId.orEmpty(),
            durationMs = finishedAt - startedAt,
        )
    }

    // —————————————————————————————— 快照 ——————————————————————————————

    /** 模块自家支出：同时计入当日预算和“上次观测以来”的基线校正。 */
    private fun PetAccountState.noteSpend(amount: Long): PetAccountState =
        if (amount <= 0L) this
        else copy(
            moduleSpendGold = moduleSpendGold + amount,
            selfSpendSinceObserved = selfSpendSinceObserved + amount,
        )

    private fun observeValues(
        state: PetAccountState,
        cfg: PetPolicyConfig,
        values: PetValues,
        nowMs: Long,
    ): PetAccountState {
        val gold = values.gold.roundToLong().coerceAtLeast(0)
        val previous = state.lastObservedGold
        var next = state.copy(
            values = PetValuesSnapshot(values.feel, values.hunger, values.clean, values.total, values.gold),
            valuesAtMs = nowMs,
            lastObservedGold = gold,
        )
        if (next.dayStartGold <= 0L) {
            next = next.copy(dayStartGold = gold)
        } else if (previous > 0L) {
            // 只拿“上次观测以来”的自家支出解释跌幅；观测后清零（对齐原 GoldBaseline 口径）。
            val adjusted = PetGoldBaseline.adjusted(next.dayStartGold, previous, next.selfSpendSinceObserved, gold)
            if (adjusted.unexplained > 0) {
                next = next.copy(dayStartGold = adjusted.newStart)
                log(TAG, "uin=${state.petId} 金币基线校正：手动消费 ${adjusted.unexplained}，新基线 ${adjusted.newStart}")
            }
        }
        return next.copy(selfSpendSinceObserved = 0)
    }

    /** 三属性/每日经验不必每轮都读：6 小时一次足够支撑控制台展示与目标决策。 */
    private fun refreshProfileDetails(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        nowMs: Long,
    ): PetAccountState {
        var next = state
        if (cfg.attrReadOn && nowMs - state.attributesAtMs >= DETAILS_REFRESH_MS) {
            val attrs = PetResult.read { apis.profile.attributes() }.getOrNull()
            if (attrs != null) {
                next = next.copy(
                    strength = attrs.strength,
                    intel = attrs.intel,
                    charm = attrs.charm,
                    attributesAtMs = nowMs,
                )
            }
        }
        if (cfg.expReadOn && nowMs - state.dailyExpAtMs >= DETAILS_REFRESH_MS) {
            val exp = PetResult.read { apis.profile.dailyExp() }.getOrNull()
            if (exp != null) {
                next = next.copy(dailyExpToday = exp.today, dailyExpCap = exp.cap, dailyExpAtMs = nowMs)
            }
        }
        return next
    }

    // —————————————————————————————— 每日领取 ——————————————————————————————

    private fun runDailyClaims(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        var state = stateIn

        if (cfg.checkinEnabled && state.count("checkin") == 0) {
            val r = PetResult.write { apis.care.claimCheckinFood() }
            state = state.bump("checkin")
            when (r) {
                is PetResult.Ok -> {
                    actions += r.value?.let { "签到领食物（库存 $it）" } ?: "签到已领过"
                }
                is PetResult.Rejected -> actions += "签到被拒 ${r.describe()}"
                else -> actions += "签到${r.describe()}"
            }
        }

        if (cfg.mailEnabled && nowMs - state.lastMailCheckAtMs >= MAIL_CHECK_INTERVAL_MS && state.count("mail_claim") == 0) {
            // 0x9c19 本身就是“能不能领”的唯一权威：成功=领到，136610=没东西，其它=未确认。
            // 0x9c11 的“带附件”没有已领标志，不能当可领数（原项目 R7 定案）。
            val r = PetResult.write { apis.mail.batchClaim() }
            state = state.copy(lastMailCheckAtMs = nowMs)
            when {
                r is PetResult.Rejected && r.code == PetProto.CODE_MAIL_NOTHING -> {
                    state = state.bump("mail_claim")
                    actions += "信箱暂无可领"
                }
                r.ok -> {
                    state = state.bump("mail_claim")
                    actions += "信箱一键领取"
                }
                else -> actions += "信箱领取${r.describe()}"
            }
        }

        if (cfg.dailyItemEnabled && state.count("daily_item") == 0) {
            val r = PetResult.write { apis.item.claimDaily() }
            state = state.bump("daily_item")
            if (r.ok) actions += "领取每日免费学习道具"
        }

        if (cfg.diaryLikeEnabled && state.count("diary_like_try") == 0) {
            state = state.bump("diary_like_try")
            val month = java.time.LocalDate.now(zone).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM"))
            val entries = PetResult.read { apis.diary.month(month) }.getOrNull()
            if (entries == null) {
                actions += "日记列表读取失败，明天再试"
            } else if (entries.isEmpty()) {
                actions += "本月还没有日记"
            } else {
                var liked = 0
                for (entry in entries.takeLast(cfg.diaryLikeTailDays.coerceIn(1, 7))) {
                    val w = PetResult.write { apis.diary.like(entry.uuid) }
                    if (w.ok && w.getOrNull()?.isNotEmpty() == true) liked++
                    jitter()
                }
                if (liked > 0) actions += "日记点赞 $liked 篇"
            }
        }

        if (cfg.vipGiftEnabled && state.count("vip_gift") == 0) {
            val gift = PetResult.read { apis.vip.receiveInfo() }.getOrNull()
            if (gift?.claimable == true) {
                val r = PetResult.read { apis.vip.claim(gift.subActId) }
                if (r.ok) {
                    val json = r.getOrNull().orEmpty()
                    val code = runCatching { org.json.JSONObject(json).optInt("Code", Int.MIN_VALUE) }
                        .getOrDefault(Int.MIN_VALUE)
                    when (code) {
                        0 -> {
                            state = state.bump("vip_gift")
                            actions += "领取 VIP 礼包 ${json.take(80)}"
                        }
                        -4020 -> {
                            state = state.bump("vip_gift")
                            actions += "VIP 礼包今天已经领过（-4020）"
                        }
                        else -> actions += "VIP 礼包领取未确认（${json.take(80)}）"
                    }
                }
            } else {
                state = state.bump("vip_gift")
            }
        }

        val coinBagDue = cfg.coinBagEnabled &&
            (state.lastCoinBagScanAtMs <= 0L ||
                nowMs - state.lastCoinBagScanAtMs >= cfg.coinBagEveryMin.coerceAtLeast(1) * 60_000L)
        if (coinBagDue) {
            state = state.copy(lastCoinBagScanAtMs = nowMs)
            val maxBags = if (cfg.coinBagMaxPerDay < 0) Int.MAX_VALUE else cfg.coinBagMaxPerDay
            val remainingBags = (maxBags - state.count("coin_bag")).coerceAtLeast(0)
            val ownIds = if (remainingBags <= 0) emptyList() else PetResult.read { apis.friend.ownCoinBagIds() }.getOrNull()
            if (remainingBags <= 0) {
                // 今日额度已满，等明天。
            } else if (ownIds == null) {
                actions += "金币袋查询失败，稍后重试"
            } else {
                // 事件流里混有好友的袋：先用好友池把好友袋剔出去，自己的袋用自己 petId 领，
                // 好友袋用好友 petId 领（原 FriendManager.coinBagRound 口径）。
                val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
                val friendBags = pool
                    .filter { it.uin != apis.selfUin() && it.bagId.isNotEmpty() }
                    .associateBy { it.bagId }
                var opened = 0
                var ownOpened = 0
                var friendOpened = 0
                fun claim(ownerPetId: String, bagId: String): Boolean {
                    if (opened >= remainingBags) return false
                    if (bagId in state.claimedCoinBags) return false
                    val r = PetResult.write { apis.friend.openCoinBag(ownerPetId, bagId) }
                    if (r.ok) {
                        opened++
                        state = state.copy(
                            claimedCoinBags = (state.claimedCoinBags + bagId).takeLast(PetAccountState.MAX_CLAIMED_BAGS),
                        )
                        return true
                    }
                    return false
                }
                for (bag in ownIds.filter { it !in friendBags }) {
                    if (opened >= remainingBags) break
                    if (claim(state.petId, bag)) ownOpened++
                }
                for ((bag, friend) in friendBags) {
                    if (opened >= remainingBags) break
                    if (claim(friend.petId, bag)) friendOpened++
                }
                if (opened > 0) {
                    state = state.copy(
                        counters = state.counters + ("coin_bag" to (state.count("coin_bag") + opened)),
                    )
                    actions += "领取金币袋 $opened 个（自己 $ownOpened / 好友 $friendOpened）"
                }
            }
        }

        return state
    }

    // —————————————————————————————— 照顾 ——————————————————————————————

    private fun runCare(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.careEnabled) return stateIn
        var state = stateIn
        var values = state.values
        var guard = 0
        var fed = 0
        var bathed = 0

        val feedUntil = if (cfg.feedFull) 100 else cfg.feedThreshold
        while (values.hunger < feedUntil && guard < cfg.maxCareActionsPerCycle) {
            if (PetGuards.careBlocked(state, PetGuards.KEY_FEED, nowMs)) {
                if (guard == 0) actions += "喂食被冷却/连拒拦下，跳过"
                break
            }
            guard++
            val foodStock = ensureFoodStock(apis, cfg, state, values, actions)
            state = state.noteSpend(foodStock.spent)
            if (!foodStock.ok) break
            val before = values.hunger
            val r = PetResult.write { apis.care.feed() }
            pace(cfg)
            val after = PetResult.read { apis.profile.values(withGold = false) }.getOrNull()
            if (after != null && after.hunger > before) {
                state = PetGuards.clearCareFailure(state.bump("feed"), PetGuards.KEY_FEED)
                values = values.copy(hunger = after.hunger, feel = after.feel, clean = after.clean)
                fed++
                actions += "喂食 ${before.toInt()}→${after.hunger.toInt()}"
            } else {
                val (ns, msg) = PetGuards.noteCareFailure(state, PetGuards.KEY_FEED, r.describe(), nowMs)
                state = ns
                actions += "喂食未生效：$msg"
                break
            }
            if (values.hunger >= if (cfg.feedFull) 100 else cfg.careTarget) break
        }

        guard = 0
        while (values.clean < cfg.cleanThreshold && guard < cfg.maxCareActionsPerCycle) {
            if (PetGuards.careBlocked(state, PetGuards.KEY_BATH, nowMs)) {
                if (guard == 0) actions += "洗澡被冷却/连拒拦下，跳过"
                break
            }
            guard++
            val soapStock = ensureSoapStock(apis, cfg, state, values, actions)
            state = state.noteSpend(soapStock.spent)
            if (!soapStock.ok) break
            val before = values.clean
            val r = PetResult.write { apis.care.bathRaw() }
            val replied = r.getOrNull()?.let { PetParsers.bathClean(it)?.toDouble() }
            val after = replied ?: PetResult.read { apis.profile.values(withGold = false) }.getOrNull()?.clean ?: before
            pace(cfg)
            if (after > before) {
                state = PetGuards.clearCareFailure(state.bump("bath"), PetGuards.KEY_BATH)
                values = values.copy(clean = after)
                bathed++
                actions += "洗澡 ${before.toInt()}→${after.toInt()}"
            } else {
                val (ns, msg) = PetGuards.noteCareFailure(state, PetGuards.KEY_BATH, r.describe(), nowMs)
                state = ns
                actions += "洗澡未生效：$msg"
                break
            }
            if (values.clean >= cfg.careTarget) break
        }

        state = state.copy(values = values, valuesAtMs = nowMs)
        if (fed > 0 || bathed > 0) {
            state = state.addEvent(
                PetTimelineEvent(
                    atMs = nowMs,
                    kind = "care",
                    name = "照顾",
                    note = listOfNotNull(
                        if (fed > 0) "喂食 $fed 次" else null,
                        if (bathed > 0) "洗澡 $bathed 次" else null,
                    ).joinToString(" · "),
                ),
            )
        }
        return state
    }

    private data class StockResult(val ok: Boolean, val spent: Long = 0L)

    private fun ensureFoodStock(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        actions: MutableList<String>,
    ): StockResult {
        val stock = PetResult.read { apis.care.biscuits() }.getOrNull() ?: 0L
        if (stock > 0L) return StockResult(true)
        if (!cfg.autoBuyFood) {
            actions += "饼干缺货且自动购买关闭"
            return StockResult(false)
        }
        val cost = cfg.foodRestock.toLong() * cfg.biscuitPrice
        if (!PetGuards.spendAllowed(cfg, state, values.gold.roundToLong(), cost)) {
            actions += "饼干补货超出预算/预留金（需 $cost）"
            return StockResult(false)
        }
        val buy = PetResult.write { apis.care.buyFood(cfg.foodRestock) }
        if (!buy.ok) {
            actions += "买饼干失败：${buy.describe()}"
            return StockResult(false)
        }
        val paid = buy.getOrNull()?.let { Regex("""cost=(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() } ?: cost
        actions += "自动补货饼干 ${cfg.foodRestock} 个（花费 $paid）"
        return StockResult(PetResult.read { apis.care.biscuits() }.getOrNull().orZero() > 0, paid)
    }

    private fun ensureSoapStock(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        actions: MutableList<String>,
    ): StockResult {
        val soap = PetResult.read { apis.care.soap() }.getOrNull() ?: 0L
        if (soap > 0L) return StockResult(true)
        if (!cfg.autoBuyBath) {
            actions += "香皂缺货且自动购买关闭"
            return StockResult(false)
        }
        val cost = cfg.bathRestock.toLong() * cfg.soapPrice
        if (!PetGuards.spendAllowed(cfg, state, values.gold.roundToLong(), cost)) {
            actions += "香皂补货超出预算/预留金（需 $cost）"
            return StockResult(false)
        }
        val buy = PetResult.write { apis.care.buyBathItem(PetProto.SOAP_ITEM_ID, cfg.bathRestock) }
        val code = buy.getOrNull()?.let { Regex("""result=(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }
        if (code != 1L) {
            actions += "买香皂失败：${buy.describe()}"
            return StockResult(false)
        }
        actions += "自动补货香皂 ${cfg.bathRestock} 个（花费 $cost）"
        return StockResult(PetResult.read { apis.care.soap() }.getOrNull().orZero() > 0, cost)
    }

    // —————————————————————————————— 故事生命周期 ——————————————————————————————

    private fun handleStory(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        var state = stateIn
        var status = PetResult.read { apis.story.status() }.getOrNull() ?: return state

        // 0) 过期认领：10 分钟还没被状态读领回去，就按“没生效”处理。
        state.startClaim?.let { claim ->
            if (claim.expired(nowMs)) {
                state = state.copy(startClaim = null)
                actions += "开工认领已过期（10 分钟）"
            }
        }

        // 1) 0x975a 有的形态只回 {状态,剩余,总}、不带 storyId —— 用 pending 补上，
        //    绝不能当成“任务已结束”去结算（原 StoryStatus.fillStoryId 口径）。
        status = fillStoryId(status, state.pending)

        if (status.remainingSeconds > 0) {
            if (status.storyId.isEmpty()) {
                actions += "状态显示任务进行中但缺 storyId，等待下一轮"
                return state.copy(nextWakeAtMs = nowMs + 60_000L)
            }
            val storyId = status.storyId
            val kind = kindOfStory(storyId)
            var mine = state.isMine(storyId) ||
                (state.pending?.storyId == storyId && state.pending.external == false)

            // 2) 开工写回包丢失/为空：状态里出现一份陌生任务时，用 10 分钟认领领回自家任务。
            if (!mine) {
                val claim = state.startClaim
                if (claim != null && claim.matches(kind, "", nowMs)) {
                    state = state.markMine(storyId).copy(startClaim = null)
                    mine = true
                    actions += "认领开工：${claim.kind}「${claim.name}」→ ${storyId.take(24)}"
                }
            }

            var pending = state.pending?.takeIf { it.storyId == storyId }
            if (pending == null) {
                pending = if (mine) {
                    val claim = state.startClaim
                    pendingFromStatus(
                        status = status,
                        kind = kind,
                        external = false,
                        name = claim?.name.orEmpty(),
                        dispatchedAtMs = claim?.atMs ?: 0L,
                        nowMs = nowMs,
                    )
                } else {
                    adoptExternal(status, nowMs)
                }
                state = state.copy(pending = pending)
            } else if (mine && pending.external) {
                // 旧版本/认领路径留下 external=true 的自家任务，纠正回来。
                pending = pending.copy(external = false)
                state = state.copy(pending = pending)
            }
            if (mine) state = state.markMine(storyId)

            // 2.5) 进行中补发鼓励：第一次开工已发，其余按 20 秒间隔；被拒就停。
            if (mine && kind != "adventure" &&
                pending.encourageTarget > pending.encourageDone &&
                status.remainingSeconds > cfg.settleGraceSeconds &&
                EncouragePlan.due(pending.encourageTarget, pending.encourageDone, pending.lastEncourageAtMs, nowMs)
            ) {
                val r = PetResult.write { apis.story.encourage(storyId) }
                pending = if (r.ok) {
                    actions += "鼓励已补发（${pending.encourageDone + 1}/${pending.encourageTarget}）"
                    pending.copy(
                        encouraged = true,
                        encourageDone = pending.encourageDone + 1,
                        lastEncourageAtMs = nowMs,
                    )
                } else if (r is PetResult.Rejected) {
                    actions += "鼓励被拒，本趟停止补发"
                    pending.copy(encourageDone = pending.encourageTarget)
                } else {
                    pending
                }
                state = state.copy(pending = pending)
            }

            // 2.6) 任务叙事：进行中最多每 60 秒读一次，供主页显示宠物此刻在做什么。
            if (cfg.progressOn && mine && kind != "adventure" &&
                (pending.lastProgressAtMs <= 0L || nowMs - pending.lastProgressAtMs >= 60_000L)
            ) {
                val progress = PetResult.read { apis.story.progress(storyId) }.getOrNull()
                if (progress != null) {
                    pending = pending.copy(
                        lastProgressAtMs = nowMs,
                        narrative = progress.latest.take(200),
                    )
                    state = state.copy(pending = pending)
                }
            }

            // 3) 外部打工：默认必须由 0x994a“雇佣了”通知确认；recallExternalOn 才允许直接算外部。
            var hiredConfirmed = false
            if (!mine && kind == "work" && status.workingState) {
                val confirm = confirmHired(apis, state, status, nowMs, actions)
                state = confirm.first
                hiredConfirmed = confirm.second
                if (hiredConfirmed && !pending.hired) {
                    pending = pending.copy(hired = true)
                    state = state.copy(pending = pending)
                }
            }

            // 4) 次数兜底：认领/重启后如果还没计过，在这一轮补计（按 storyId 去重）。
            if (mine) {
                val minutes = ((status.durationSeconds + 59) / 60).toInt().takeIf { it > 0 }
                    ?: ((status.remainingSeconds + 59) / 60).toInt()
                val (next, counted) = state.countTaskOnce(storyId, kind, minutes)
                if (counted) {
                    state = next
                    actions += "补记任务次数：$kind ${minutes}分钟"
                }
            }

            // 5) 天气守卫：只对自家冒险；出发约 20 秒后读一次进度。
            if (cfg.weatherGuard && mine && kind == "adventure" &&
                !pending.weatherChecked && status.elapsedSeconds >= WEATHER_CHECK_AFTER_SEC
            ) {
                val progress = PetResult.read { apis.story.progress(storyId) }.getOrNull()
                pending = pending.copy(weatherChecked = true)
                state = state.copy(pending = pending)
                if (progress?.weatherWarned == true) {
                    return recall(apis, cfg, state, pending, nowMs, "叙事出现天气异常，整趟零金币", actions)
                }
            }

            // 6) 召回：自家任务不主动召回；外部任务只认确认被雇/显式开启。
            val reason = PetGuards.recallReason(
                cfg = cfg,
                pending = pending,
                mine = mine,
                hiredConfirmed = hiredConfirmed,
                workingState = status.workingState,
                progress = status.progress,
                remainingSec = status.remainingSeconds,
                weatherWarned = false,
                nowMs = nowMs,
                windowEndAtMs = windowEndAt(apis.session.uin, nowMs),
            )
            if (reason != null && kind != "pk") {
                return recall(apis, cfg, state, pending, nowMs, reason, actions)
            }

            // 7) 到期结算。
            if (status.remainingSeconds <= cfg.settleGraceSeconds) {
                return settle(apis, cfg, state, pending, nowMs, actions)
            }

            // 8) 等待到期：每 5 分钟看一次，避免长时间无包被误判掉线。
            val expectedEnd = nowMs + status.remainingSeconds * 1000L
            state = state.copy(
                pending = pending.copy(
                    expectedEndAtMs = expectedEnd,
                    durationSec = status.durationSeconds.takeIf { it > 0 } ?: pending.durationSec,
                ),
                nextWakeAtMs = nowMs + minOf(status.remainingSeconds, 300L) * 1000L + cfg.settleGraceSeconds * 1000L,
            )
            return state
        }

        // 服务端已无进行中任务。开工未确认但状态还没看到任务：先查出门记录（0x9876），
        // 短冒险可能在两次状态读之间就结束了；记录里对得上就领回、计数并读结算。
        val startClaim = state.startClaim
        if (state.pending == null && startClaim != null) {
            val claim = startClaim
            if (!claim.expired(nowMs)) {
                val recovered = claimFromHistory(apis, state, claim, nowMs, actions)
                if (recovered != null) return recovered
                actions += "开工未确认，状态/出门记录里还没有任务，等待认领"
                return state.copy(nextWakeAtMs = nowMs + 60_000L)
            }
        }

        // 有本地 pending → 尝试结算领奖并清理。
        val pending = state.pending ?: return state
        return settle(apis, cfg, state, pending, nowMs, actions)
    }

    /** 用 0x9876 出门记录把“写回包丢失 + 状态已看不到”的短任务领回来。 */
    private fun claimFromHistory(
        apis: PetApis,
        state: PetAccountState,
        claim: PetStartClaim,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState? {
        val page = PetResult.read { apis.story.history(pageSize = 10) }.getOrNull() ?: return null
        val record = page.records.firstOrNull { r ->
            r.kind.tag == claim.kind &&
                (claim.name.isEmpty() || r.title.contains(claim.name) || claim.name.contains(r.title)) &&
                (r.atMs == 0L || kotlin.math.abs(r.atMs - claim.atMs) <= CLAIM_HISTORY_WINDOW_MS)
        } ?: return null
        var next = state.markMine(record.storyId).copy(startClaim = null)
        val minutes = if (claim.durationSec > 0) ((claim.durationSec + 59) / 60).toInt() else 0
        val (countedState, counted) = next.countTaskOnce(record.storyId, claim.kind, minutes)
        next = countedState
        if (counted) {
            next = next.addEvent(
                PetTimelineEvent(
                    atMs = nowMs,
                    kind = claim.kind,
                    name = claim.name.ifBlank { record.title },
                    seconds = claim.durationSec,
                ),
            )
        }
        val outcome = PetResult.read { apis.story.settlementOutcome(record.storyId, nowMs) }.getOrNull()
        if (outcome != null && !outcome.empty) next = recordOutcome(next, outcome)
        actions += "从出门记录领回开工：${record.storyId.take(24)}「${record.title}」"
        return next.copy(lastTaskEndAtMs = nowMs, nextWakeAtMs = nowMs + 5_000L)
    }

    /** 0x975a 缺 storyId 时用 pending 补；只有种类兼容才补。 */
    private fun fillStoryId(status: StoryStatus, pending: PetPendingStory?): StoryStatus {
        if (status.storyId.isNotEmpty() || status.remainingSeconds <= 0 || pending == null) return status
        val compatible = if (status.workingState) pending.kind == "work" else true
        if (!compatible) return status
        return status.copy(
            storyId = pending.storyId,
            durationSeconds = if (status.durationSeconds > 0) status.durationSeconds else pending.durationSec,
            startedAt = if (status.startedAt > 0) status.startedAt else pending.dispatchedAtMs / 1000L,
        )
    }

    private fun kindOfStory(storyId: String): String =
        OutingKind.ofStoryId(storyId).tag.ifEmpty { "work" }

    private fun pendingFromStatus(
        status: StoryStatus,
        kind: String,
        external: Boolean,
        name: String,
        dispatchedAtMs: Long,
        nowMs: Long,
    ): PetPendingStory {
        val start = if (status.startedAt > 0) status.startedAt * 1000L else nowMs - status.elapsedSeconds * 1000L
        return PetPendingStory(
            storyId = status.storyId,
            kind = kind,
            name = name,
            dispatchedAtMs = dispatchedAtMs.takeIf { it > 0 } ?: start,
            expectedEndAtMs = nowMs + status.remainingSeconds * 1000L,
            durationSec = status.durationSeconds,
            external = external,
        )
    }

    /**
     * 外部打工确认：先看已绑定的通知；否则按节奏拉 0x994a，找时间窗内且未绑给别的任务的通知。
     * 绑定后同一份工后续轮次直接确认，不再重复拉。
     */
    private fun confirmHired(
        apis: PetApis,
        state: PetAccountState,
        status: StoryStatus,
        nowMs: Long,
        actions: MutableList<String>,
    ): Pair<PetAccountState, Boolean> {
        if (state.hiredNoticeBinds.values.any { it == status.storyId }) return state to true
        val freshMs = if (status.elapsedSeconds in 0..1800L) 60_000L else 5 * 60_000L
        if (nowMs - state.lastHiredPollAtMs < freshMs) return state to false
        var next = state.copy(lastHiredPollAtMs = nowMs)
        val notices = PetResult.read { apis.friend.hiredNotices() }.getOrNull()
        if (notices == null) {
            actions += "被雇通知读取失败，暂不召回"
            return next to false
        }
        val match = PetHireDetect.match(status, mine = false, notices = notices, binds = next.hiredNoticeBinds, nowMs = nowMs)
        if (match == null) {
            actions += "外部打工 ${status.storyId.take(12)} 待确认（通知 ${notices.size} 条，未匹配）"
            return next to false
        }
        val key = PetHireDetect.noticeKey(match)
        val binds = (next.hiredNoticeBinds + (key to status.storyId))
            .entries.toList().takeLast(100)
            .associate { it.key to it.value }
        next = next.copy(hiredNoticeBinds = binds)
        actions += "确认被雇：${match.employer.ifBlank { "好友" }}（${clockText(match.atMillis)}）"
        return next to true
    }

    private fun clockText(ms: Long): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA).format(java.util.Date(ms))

    private fun adoptExternal(status: StoryStatus, nowMs: Long): PetPendingStory =
        pendingFromStatus(
            status = status,
            kind = kindOfStory(status.storyId),
            external = true,
            name = "",
            dispatchedAtMs = 0L,
            nowMs = nowMs,
        )

    /** 把一趟结算实收记进学习账；key 与求解器读取口径一致。 */
    private fun learnOutcome(
        state: PetAccountState,
        pending: PetPendingStory,
        outcome: io.github.luna.autosinin.protocol.pet.StoryOutcome,
        recalled: Boolean,
        actions: MutableList<String>,
        nowMs: Long,
        learnRewards: Boolean = true,
    ): PetAccountState {
        if (pending.kind !in setOf("work", "study", "adventure")) return state
        val goldRewards = outcome.rewards.filter {
            it.name.contains("金币") || it.name.contains("金")
        }.sumOf { it.amount }
        val gold = if (recalled) outcome.recallGold.takeIf { it > 0 } ?: goldRewards else goldRewards
        val points = outcome.rewards.filter { it.name.contains("工分") || it.name.contains("点") }.sumOf { it.amount }
        val attr = outcome.rewards.filter {
            it.name.contains("力量") || it.name.contains("智力") || it.name.contains("魅力")
        }.sumOf { it.amount }
        val minutes = ((pending.durationSec + 59) / 60).toInt().coerceAtLeast(1)
        var next = state
        when (pending.kind) {
            "adventure" -> {
                if (pending.dispatchedAtMs > 0 && nowMs > pending.dispatchedAtMs) {
                    next = next.noteAdventureTrip(
                        name = pending.name,
                        elapsedMs = nowMs - pending.dispatchedAtMs,
                        completed = !recalled,
                    )
                }
                val (after, capped) = next.noteAdventureResult(minutes, gold, points, nowMs)
                next = after
                if (learnRewards && pending.name.isNotBlank() && (gold > 0 || points > 0)) {
                    next = next.learnReward("adv:${pending.name}", gold, points, 0, nowMs)
                }
                if (capped) {
                    actions += "冒险金币已达日上限（连续 30 趟 0 金币），回滚 0 样本并停止今日冒险学习"
                    next = next.withAlert(
                        id = "adventure_cap",
                        text = "今日冒险金币已达上限（约 ${next.count("adv_gold")}），自动模式暂停冒险",
                        nowMs = nowMs,
                        level = "info",
                    )
                }
            }
            "study" -> if (learnRewards && pending.subEvent > 0) next = next.learnReward("s${pending.subEvent}", gold, points, attr, nowMs)
            "work" -> {
                val full = if (pending.hired) gold else PetOptimalPlanner.fullTierEquivalent(
                    gold = gold,
                    fatigueStart = (state.fatigueMinutes - minutes).coerceAtLeast(0),
                    durMin = minutes,
                )
                val prefix = if (pending.hired) "h" else "w2"
                if (learnRewards && pending.subEvent > 0) next = next.learnReward("$prefix${pending.subEvent}", full, points, attr, nowMs)
                if (learnRewards && pending.careerType > 0 && pending.durationSec > 0) {
                    next = next.learnReward("${prefix}c${pending.careerType}t$minutes", full, points, attr, nowMs)
                }
            }
        }
        return next
    }

    private fun settle(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        pending: PetPendingStory,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        var state = stateIn
        // 结算前兜底计数（认领/重启后可能还没计过；countTaskOnce 按 storyId 去重）。
        if (state.isMine(pending.storyId)) {
            val minutes = ((pending.durationSec + 59) / 60).toInt().coerceAtLeast(0)
            val (next, counted) = state.countTaskOnce(pending.storyId, pending.kind, minutes)
            if (counted) state = next
        }

        var outcome: StoryOutcome? = null
        var writeDesc = "未发结算包（settleClaimOn=false）"
        if (cfg.settleClaimOn) {
            val r = PetResult.write { apis.story.settle(pending.storyId) }
            if (r is PetResult.Rejected && r.code == PetProto.CODE_SETTLE_NOT_READY) {
                actions += "结算尚未就绪（135004），5 分钟后再试"
                return state.copy(nextWakeAtMs = nowMs + 5 * 60_000L)
            }
            outcome = r.getOrNull()?.takeIf { !it.empty }
            writeDesc = r.describe()
        }
        if (outcome == null && cfg.settleViewOn) {
            outcome = PetResult.read { apis.story.settlementOutcome(pending.storyId, nowMs) }.getOrNull()
        }
        var next = state.markSettled(pending.storyId).copy(pending = null).bump("recall")
        if (outcome != null && !outcome.empty) {
            next = learnOutcome(next, pending, outcome, recalled = false, actions = actions, nowMs = nowMs, learnRewards = cfg.learnRewardsOn)
            next = recordOutcome(next, outcome)
            actions += "结算 ${pending.storyId.take(24)}：${describeOutcome(outcome)}"
        } else {
            actions += "结算 ${pending.storyId.take(24)}（$writeDesc）"
        }
        // 结算后按全局任务间隔再开下一趟。
        return next.copy(lastTaskEndAtMs = nowMs, nextWakeAtMs = nowMs + 5_000L)
    }

    private fun recall(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        pending: PetPendingStory,
        nowMs: Long,
        reason: String,
        actions: MutableList<String>,
    ): PetAccountState {
        var state = stateIn
        if (state.isMine(pending.storyId)) {
            val minutes = ((pending.durationSec + 59) / 60).toInt().coerceAtLeast(0)
            val (next, counted) = state.countTaskOnce(pending.storyId, pending.kind, minutes)
            if (counted) state = next
        }
        val r = PetResult.write { apis.story.recall(pending.storyId) }
        var outcome = r.getOrNull()
        if ((outcome == null || outcome.empty) && cfg.settleViewOn) {
            outcome = PetResult.read { apis.story.settlementOutcome(pending.storyId, nowMs) }.getOrNull()
        }
        var next = state.markSettled(pending.storyId).copy(pending = null).bump("recall")
        if (outcome != null && !outcome.empty) {
            next = learnOutcome(next, pending, outcome, recalled = true, actions = actions, nowMs = nowMs, learnRewards = cfg.learnRewardsOn)
            next = recordOutcome(next, outcome)
            if (PetHireDetect.fromOutcome(outcome)) {
                actions += "结算名确认被雇：${pending.storyId.take(24)}"
            }
        }
        if (next.recallNotifiedStoryId == pending.storyId) next = next.copy(recallNotifiedStoryId = "")
        next = next.withAlert(
            id = "recall",
            text = "已召回 ${pending.name.ifBlank { pending.kindCn }}：$reason",
            nowMs = nowMs,
            incident = pending.storyId,
        )
        actions += "召回 ${pending.storyId.take(24)}（$reason）：${r.describe()}"
        return next.copy(lastTaskEndAtMs = nowMs, nextWakeAtMs = nowMs + CYCLE_CONTINUE_DELAY_MS)
    }

    private fun recordOutcome(state: PetAccountState, outcome: StoryOutcome): PetAccountState {
        val rewards = outcome.rewards.filter { it.amount != 0L }.associate { it.name to it.amount }
        return state.addRewards(rewards).copy(
            lastOutcome = describeOutcome(outcome),
        )
    }

    private fun describeOutcome(outcome: StoryOutcome): String {
        val parts = ArrayList<String>()
        if (outcome.name.isNotBlank()) parts += outcome.name
        if (outcome.title.isNotBlank()) parts += outcome.title
        if (outcome.rewards.isNotEmpty()) parts += outcome.rewards.joinToString(",") { "${it.name}${it.amount}" }
        if (outcome.recallGold > 0) parts += "召回金币${outcome.recallGold}"
        return parts.joinToString(" / ").ifBlank { outcome.notice.ifBlank { "结算完成" } }
    }

    /**
     * PK（原 `FriendManager.pkOnce` 简化版）：空闲时按概率打一场，挑战力 ≤ 我方 * margin% 的好友，
     * 开始 6900 → 等 8~10 秒 → 召回（被拒再试结算）→ 读称号判输赢。输赢只认称号，不拿金币差判。
     */
    private fun maybePk(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.pkEnabled) return stateIn
        val gapWait = taskGapWaitMs(cfg, stateIn, nowMs)
        if (gapWait > 0) {
            actions += "任务间隔：${(gapWait + 999) / 1000}s 后再打 PK"
            return stateIn.copy(nextWakeAtMs = nowMs + gapWait)
        }
        if (cfg.pkMaxPerDay >= 0 && !PetCaps.allows(stateIn.count("pk"), cfg.pkMaxPerDay)) return stateIn
        if (random.nextInt(100) >= cfg.pkChancePercent.coerceIn(0, 100)) return stateIn

        val ownPower = (stateIn.strength + stateIn.intel + stateIn.charm).takeIf { it > 0 }
            ?: PetResult.read { apis.profile.pkPower() }.getOrNull()?.power
            ?: 0L
        if (ownPower <= 0) {
            actions += "PK 跳过：读不到我方战力"
            return stateIn
        }
        val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
        val eligible = pool.filter {
            it.uin != apis.selfUin() && it.petId.isNotEmpty() && it.power > 0 &&
                it.uin !in stateIn.pkExcludedUins
        }.filter { it.power * 100L <= ownPower * cfg.pkMarginPct.coerceIn(1, 200) }
        val opponent = if (eligible.isEmpty()) null else eligible[random.nextInt(eligible.size)]
        if (opponent == null) {
            actions += "PK 跳过：好友池没有战力 ≤ 我方 ${cfg.pkMarginPct}% 的对手"
            return stateIn
        }

        val started = PetResult.write { apis.story.startPk(opponent.uin, opponent.petId) }
        val storyId = started.getOrNull()?.storyId.orEmpty()
        if (!storyId.startsWith("6900_")) {
            actions += "PK 未开成（${started.describe()}）"
            return stateIn.bump("pk-attempt-fail")
        }
        var state = stateIn.markMine(storyId)
        val (counted, _) = state.countTaskOnce(storyId, "pk", 0)
        state = counted
        state = state.addEvent(PetTimelineEvent(nowMs, "pk", opponent.displayName, 8))
        actions += "PK 开始：${opponent.displayName}（战力 ${opponent.power} / 我方 $ownPower）"
        try {
            sleeper(random.nextLong(8_500L, 10_500L))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        var r = PetResult.write { apis.story.recall(storyId) }
        if (r is PetResult.Rejected) r = PetResult.write { apis.story.settle(storyId) }
        var outcome = r.getOrNull()
        if (outcome == null || outcome.pkWon == null) {
            outcome = PetResult.read { apis.story.settlementOutcome(storyId, nowMs) }.getOrNull()
        }
        if (outcome == null || (outcome.empty && outcome.pkWon == null)) {
            // 两手都没确认：登记成 pending，等下一轮结算，别把故事丢掉。
            actions += "PK 结算未确认（${r.describe()}），下一轮再收"
            return state.copy(
                pending = PetPendingStory(
                    storyId = storyId,
                    kind = "pk",
                    name = opponent.displayName,
                    dispatchedAtMs = nowMs,
                    expectedEndAtMs = nowMs + 15_000L,
                    durationSec = 8,
                ),
                nextWakeAtMs = nowMs + 15_000L,
            )
        }
        state = state.markSettled(storyId).copy(pending = null)
        if (!outcome.empty) state = recordOutcome(state, outcome)
        val record = PetPkRecord(
            uin = opponent.uin,
            name = opponent.displayName,
            won = outcome.pkWon,
            power = opponent.power,
            atMs = nowMs,
            title = outcome.title,
            rewards = outcome.rewards.associate { it.name to it.amount },
        )
        state = state.copy(pkHistory = (state.pkHistory + record).takeLast(50))
        when (outcome.pkWon) {
            true -> {
                state = state.bump("pk_win")
                actions += "PK 赢了 ${opponent.displayName}：${describeOutcome(outcome)}"
            }
            false -> {
                state = state.bump("pk_loss")
                actions += "PK 输了 ${opponent.displayName}：${describeOutcome(outcome)}"
                if (cfg.pkBlacklistOnLoss && opponent.uin !in state.pkExcludedUins) {
                    state = state.copy(pkExcludedUins = (state.pkExcludedUins + opponent.uin).takeLast(500))
                    actions += "已把 ${opponent.displayName} 移出 PK/互动范围（可在诊断里解除）"
                }
            }
            null -> actions += "PK 结果未知：${describeOutcome(outcome)}"
        }
        return state.copy(nextWakeAtMs = nowMs + 5_000L)
    }

    // —————————————————————————————— 开新任务 ——————————————————————————————

    /**
     * 雇佣规划（原 `hirePlan` 的简化版）：
     *  - 今天已建立的雇佣还在、且 0x9875 说仍可雇 → 复用；
     *  - 否则从好友池探最多 [PetPolicyConfig.hireProbeLimit] 个，收集可雇候选按顺序试；
     *  - 每日雇佣开工上限按“带雇佣开工的班次”计，-1 不限。
     */
    private fun planHires(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        actions: MutableList<String>,
        targetCareer: Long = 0,
        targetDurationMin: Int = 0,
    ): Pair<PetAccountState, List<PetHireRef>> {
        if (!cfg.autoHireFriend) return state to emptyList()
        if (cfg.hireMaxPerDay >= 0 && state.hiresToday >= cfg.hireMaxPerDay) {
            actions += "今日雇佣开工已达上限（${cfg.hireMaxPerDay}）"
            return state to emptyList()
        }
        var next = state
        val out = ArrayList<PetHireRef>()
        val active = state.activeHire
        if (active != null) {
            val st = PetResult.read { apis.friend.status(active.uin, active.petId) }.getOrNull()
            if (st == null || st.hireable) {
                out += active
                actions += "复用雇佣对象 ${active.name.ifBlank { active.uin }}"
            } else {
                next = next.copy(activeHire = null)
                actions += "已建立的雇佣对象不可雇（${st.reason}），重新挑人"
            }
        }
        if (out.isEmpty()) {
            val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
                .filter {
                    it.uin != apis.selfUin() && it.petId.isNotEmpty() &&
                        FriendLists.allows(it.uin, cfg.hireList, cfg.hireListMode)
                }
            // 有目标岗位时按该岗位的雇佣加成上限从高到低排队；没有目标时保持好友池顺序。
            val ranked = if (targetCareer > 0) {
                pool.take(20).map { friend ->
                    val cap = PetResult.read { apis.story.jobs(targetCareer, friend.petId) }.getOrNull()
                        ?.map { PetSceneEconomics.parseJob(it, targetCareer) }
                        ?.filter { targetDurationMin <= 0 || it.durationMin == targetDurationMin }
                        ?.maxOfOrNull { it.hireBonusCap } ?: -1
                    friend to cap
                }.sortedByDescending { it.second }
            } else {
                pool.map { it to -1 }
            }
            val probe = ranked.take(cfg.hireProbeLimit.coerceAtLeast(1))
            for ((friend, cap) in probe) {
                val st = PetResult.read { apis.friend.status(friend.uin, friend.petId) }.getOrNull()
                if (st?.hireable == true) {
                    out += PetHireRef(friend.uin, friend.petId, friend.displayName)
                    if (cap >= 0) actions += "雇佣候选 ${friend.displayName} 加成上限 $cap"
                }
            }
            if (out.isEmpty()) actions += "好友池里没有可雇对象"
        }
        return next to out
    }


    // —————————————————————————————— 排班规则 ——————————————————————————————

    private enum class ScheduleBlock { NONE, NO_SUCH_SUB, NOT_DOABLE, NO_MONEY, QUOTA, PAY_TIRED }

    private data class SchedulePick(val decision: PetDecision? = null, val block: ScheduleBlock = ScheduleBlock.NONE)

    private data class ScheduleResolution(
        val state: PetAccountState,
        val step: ScheduledStep? = null,
        val decision: PetDecision? = null,
        val stopReason: String? = null,
    )

    private fun payTired(state: PetAccountState, cfg: PetPolicyConfig): Boolean =
        state.fatigueMinutes >= cfg.payTiredMinutes ||
            state.count("study-fatigue") > 0 || state.count("work-fatigue") > 0

    private fun scheduleRuleFires(
        rule: PetScheduleRule,
        step: PetScheduleStep,
        block: ScheduleBlock,
        state: PetAccountState,
        cfg: PetPolicyConfig,
    ): Boolean = when (rule.cond) {
        "gold_below" -> state.values.gold < rule.value
        "stamina_below" -> state.values.hunger < rule.value
        "clean_below" -> state.values.clean < rule.value
        "pay_tired" -> payTired(state, cfg)
        "step_unavailable" -> block != ScheduleBlock.NONE
        "study_fee_unaffordable" -> step.kind == "study" && block == ScheduleBlock.NO_MONEY
        else -> false
    }

    private fun attrName(attr: io.github.luna.autosinin.protocol.pet.Attr): String = when (attr) {
        io.github.luna.autosinin.protocol.pet.Attr.STRENGTH -> "力量"
        io.github.luna.autosinin.protocol.pet.Attr.INTEL -> "智力"
        io.github.luna.autosinin.protocol.pet.Attr.CHARM -> "魅力"
        io.github.luna.autosinin.protocol.pet.Attr.RANDOM -> "随机"
        else -> ""
    }

    /** 按步骤的组（职业/属性）+ 时长取条目，再按 rate 选最好的一条。 */
    private fun pickScheduled(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        catalog: PetCatalog,
        step: PetScheduleStep,
        nowMs: Long,
    ): SchedulePick {
        val windowEnd = windowEndAt(apis.session.uin, nowMs)
        return when (step.kind) {
            "study" -> {
                val all = catalog.courses.filter { it.canDo && it.durationMin > 0 }
                val byGroupAndDur = all.filter {
                    (step.attr.isBlank() || attrName(it.attr) == step.attr) &&
                        (step.dur <= 0 || it.durationMin == step.dur)
                }
                val exact = if (step.sub > 0 || step.itemName.isNotBlank()) {
                    byGroupAndDur.filter {
                        (step.sub <= 0 || it.subEventType == step.sub) &&
                            (step.itemName.isBlank() || it.name == step.itemName)
                    }
                } else {
                    byGroupAndDur
                }
                val grouped = exact.ifEmpty { byGroupAndDur }
                if (grouped.isEmpty()) {
                    return SchedulePick(block = if (step.attr.isNotBlank() || step.dur > 0) ScheduleBlock.NO_SUCH_SUB else ScheduleBlock.NOT_DOABLE)
                }
                val budget = (state.values.gold - cfg.reserveGold).coerceAtLeast(0.0)
                val affordable = grouped.filter { it.fee <= 0 || it.fee <= budget }
                if (affordable.isEmpty()) return SchedulePick(block = ScheduleBlock.NO_MONEY)
                val d = PetPlanner.choose(
                    cfg = cfg.copy(goal = PetGoal.ATTR, usePlanner = false, studyAttr = ""),
                    state = state,
                    values = state.values,
                    catalog = PetCatalog(courses = affordable),
                    nowMs = nowMs,
                    windowEndAtMs = windowEnd,
                    zone = zone,
                )
                if (d.kind == PetActionKind.IDLE || d.option == null) SchedulePick(block = ScheduleBlock.NOT_DOABLE) else SchedulePick(d)
            }
            "work" -> {
                val all = catalog.jobs.filter { it.canDo && it.durationMin > 0 }
                val byGroupAndDur = all.filter {
                    (step.career <= 0 || it.careerType == step.career) &&
                        (step.dur <= 0 || it.durationMin == step.dur)
                }
                val exact = if (step.sub > 0 || step.itemName.isNotBlank()) {
                    byGroupAndDur.filter {
                        (step.sub <= 0 || it.subEventType == step.sub) &&
                            (step.itemName.isBlank() || it.name == step.itemName)
                    }
                } else {
                    byGroupAndDur
                }
                val grouped = exact.ifEmpty { byGroupAndDur }
                if (grouped.isEmpty()) {
                    return SchedulePick(block = if (step.career > 0 || step.dur > 0) ScheduleBlock.NO_SUCH_SUB else ScheduleBlock.NOT_DOABLE)
                }
                val d = PetPlanner.choose(
                    cfg = cfg.copy(goal = PetGoal.GOLD, usePlanner = false, preferCareerType = 0),
                    state = state,
                    values = state.values,
                    catalog = PetCatalog(jobs = grouped),
                    nowMs = nowMs,
                    windowEndAtMs = windowEnd,
                    zone = zone,
                )
                if (d.kind == PetActionKind.IDLE || d.option == null) SchedulePick(block = ScheduleBlock.NOT_DOABLE) else SchedulePick(d)
            }
            "adventure" -> {
                if (capped(cfg, state, "adventure", ignoreAdventureCap = true)) return SchedulePick(block = ScheduleBlock.QUOTA)
                val grouped = catalog.adventures.filter {
                    it.canDo &&
                        (step.sub <= 0 || it.subEventType == step.sub) &&
                        (step.dur <= 0 || it.durationMin == step.dur) &&
                        (step.itemName.isBlank() || it.name == step.itemName)
                }
                if (grouped.isEmpty()) {
                    return SchedulePick(block = if (step.dur > 0 || step.itemName.isNotBlank()) ScheduleBlock.NO_SUCH_SUB else ScheduleBlock.NOT_DOABLE)
                }
                val d = PetPlanner.choose(
                    cfg = cfg.copy(goal = PetGoal.GOLD, usePlanner = false, preferAdventureName = ""),
                    state = state,
                    values = state.values,
                    catalog = PetCatalog(adventures = grouped),
                    nowMs = nowMs,
                    windowEndAtMs = windowEnd,
                    zone = zone,
                )
                if (d.kind == PetActionKind.IDLE || d.option == null) SchedulePick(block = ScheduleBlock.NOT_DOABLE) else SchedulePick(d)
            }
            else -> SchedulePick(block = ScheduleBlock.NOT_DOABLE)
        }
    }

    /**
     * 排班规则链：当前步做不了时按用户规则处理；没写规则默认跳过，绝不空转。
     * 返回 Start（可开工）/ Stop（暂停/先照顾/全部跳过）。
     */
    private fun resolveSchedule(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        catalog: PetCatalog,
        nowMs: Long,
        actions: MutableList<String>,
    ): ScheduleResolution {
        val schedule = cfg.schedule
        var state = stateIn
        repeat(schedule.steps.size * 2 + 1) {
            val current = PetSchedulePlanner.current(schedule, state)
                ?: return ScheduleResolution(state, stopReason = "排班没有可执行步骤")
            val step = current.step
            val tiredBlock = step.kind != "adventure" && payTired(state, cfg) &&
                schedule.rules.any { it.cond == "pay_tired" }
            val pick = if (tiredBlock) SchedulePick(block = ScheduleBlock.PAY_TIRED) else pickScheduled(
                apis = apis,
                cfg = cfg,
                state = state,
                catalog = catalog,
                step = step,
                nowMs = nowMs,
            )
            if (pick.decision != null) return ScheduleResolution(state, current, pick.decision)
            val block = pick.block
            val rule = schedule.rules.firstOrNull { scheduleRuleFires(it, step, block, state, cfg) }
            val then = rule?.then ?: "skip_step"
            val label = "排班第${current.index + 1}/${schedule.steps.size}步（${step.kind}）"
            when (then) {
                "pause" -> {
                    actions += "$label 被规则停下：${rule?.cond}（$block）"
                    return ScheduleResolution(state, stopReason = "$label 按规则暂停")
                }
                "care" -> {
                    val before = state.values
                    if (cfg.careEnabled &&
                        (before.hunger < cfg.feedThreshold || before.clean < cfg.cleanThreshold)
                    ) {
                        actions += "$label 做不了（$block），规则要求先照顾"
                        val cared = runCare(apis, cfg, state, nowMs, actions)
                        if (cared.values.hunger > before.hunger || cared.values.clean > before.clean) {
                            return ScheduleResolution(cared, stopReason = "$label 规则要求先照顾")
                        }
                        actions += "$label 先照顾没有生效，继续按跳过处理"
                    }
                }
                "work", "study", "adventure" -> {
                    val alt = pickScheduled(
                        apis = apis,
                        cfg = cfg,
                        state = state,
                        catalog = catalog,
                        step = step.copy(kind = then, career = 0, attr = "", dur = 0, itemName = ""),
                        nowMs = nowMs,
                    )
                    if (alt.decision != null) {
                        actions += "$label 做不了（$block），规则改做${then}"
                        return ScheduleResolution(state, current, alt.decision)
                    }
                }
                else -> Unit
            }
            actions += "$label 做不了（$block），按规则跳过"
            state = PetSchedulePlanner.advanceAt(schedule, state, current.index)
        }
        return ScheduleResolution(state, stopReason = "排班所有步骤都做不了")
    }

    private fun maybeStart(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        var state = stateIn
        if (state.pending != null) return state

        // 上一笔开工已发出但没拿到 storyId：先等 10 分钟认领窗口，绝不叠发第二发。
        state.startClaim?.let { claim ->
            if (!claim.expired(nowMs)) {
                actions += "上一笔开工未确认（${claim.kind}「${claim.name}」），等待状态认领"
                return state.copy(nextWakeAtMs = nowMs + 60_000L)
            }
            state = state.copy(startClaim = null)
        }

        val gapWait = taskGapWaitMs(cfg, state, nowMs)
        if (gapWait > 0) {
            actions += "任务间隔：${(gapWait + 999) / 1000}s 后再开下一件"
            return state.copy(nextWakeAtMs = nowMs + gapWait)
        }

        val schedule = cfg.schedule
        var scheduled = if (schedule.usable) PetSchedulePlanner.current(schedule, state) else null
        if (schedule.usable && scheduled == null) {
            if (state.scheduleFinished) {
                actions += "排班今日已结束"
                return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
            }
            state = PetSchedulePlanner.advance(schedule, state)
            actions += "排班当前步已完成，前进到下一步"
            return state.copy(nextWakeAtMs = nowMs + 5_000L)
        }

        // 排班步骤可能不在“自动模式”或默认前 3 个职业探测里：读目录时临时放开三类任务并保证探测到目标职业。
        val catalogCfg = if (scheduled != null) {
            cfg.copy(
                workEnabled = true,
                studyEnabled = true,
                adventureEnabled = true,
                preferCareerType = if (scheduled.step.career > 0) scheduled.step.career else cfg.preferCareerType,
                careerProbeLimit = maxOf(cfg.careerProbeLimit, 50),
            )
        } else {
            cfg
        }
        val loaded = loadCatalog(apis, catalogCfg, state.values, state.rewardSamples, state.advEvLive, nowMs)
        val catalog = PetCatalog(
            courses = if (capped(cfg, state, "study")) emptyList() else loaded.courses,
            jobs = if (capped(cfg, state, "work")) emptyList() else loaded.jobs.filter {
                state.count("career-gate-${it.careerType}") == 0
            },
            adventures = if (capped(cfg, state, "adventure", ignoreAdventureCap = scheduled != null)) emptyList() else loaded.adventures,
            careers = loaded.careers,
        )
        state = state.copy(catalog = snapshotOf(catalog, nowMs))
        store.saveState(apis.session.uin, state)
        if (catalog.isEmpty) {
            if (scheduled != null) {
                actions += "排班第${scheduled.index + 1}步「${scheduled.step.kind}」没有可用条目，跳过"
                state = PetSchedulePlanner.advance(schedule, state)
                return state.copy(nextWakeAtMs = nowMs + 5_000L)
            }
            actions += "目录为空（次数上限/无可执行课程/岗位/冒险），本轮不派活"
            return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        }
        val decision: PetDecision
        if (scheduled != null) {
            val resolution = resolveSchedule(apis, cfg, state, catalog, nowMs, actions)
            state = resolution.state
            if (resolution.decision == null) {
                actions += resolution.stopReason ?: "排班暂停"
                val careStop = resolution.stopReason?.contains("先照顾") == true
                return state.copy(nextWakeAtMs = nowMs + if (careStop) 5_000L else cfg.idleRecheckSeconds * 1000L)
            }
            scheduled = resolution.step
            decision = resolution.decision
        } else {
            val mode = cfg.advMode
            val tired = payTired(state, cfg)
            val modeCatalog = when (mode) {
                "only" -> PetCatalog(adventures = catalog.adventures)
                "mix" -> if (tired) PetCatalog(adventures = catalog.adventures) else PetCatalog(courses = catalog.courses)
                "work" -> if (tired) PetCatalog(adventures = catalog.adventures) else PetCatalog(jobs = catalog.jobs)
                else -> catalog
            }
            val rotatedStudyAttr = if (cfg.balancedStudy && (mode == "auto" || mode == "mix")) {
                val available = modeCatalog.courses.filter { it.canDo }.map { it.attr }.toSet()
                attrName(StudyRotation.resolve(state.studyRotationNext, available))
            } else {
                cfg.studyAttr
            }
            val planCfg = when (mode) {
                "mix" -> cfg.copy(goal = PetGoal.ATTR, usePlanner = false, studyAttr = rotatedStudyAttr)
                "work" -> cfg.copy(goal = PetGoal.GOLD, usePlanner = false)
                else -> if (rotatedStudyAttr != cfg.studyAttr) cfg.copy(studyAttr = rotatedStudyAttr) else cfg
            }
            decision = PetPlanner.choose(
                cfg = planCfg,
                state = state,
                values = state.values,
                catalog = modeCatalog,
                nowMs = nowMs,
                windowEndAtMs = windowEndAt(apis.session.uin, nowMs),
                zone = zone,
            )
        }
        actions += if (scheduled != null) {
            "排班 第${scheduled.index + 1}/${schedule.steps.size}步：${decision.reason}"
        } else {
            "决策：${decision.reason}"
        }
        if (decision.kind == PetActionKind.IDLE) {
            return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        }

        val kindKey = when (decision.kind) {
            PetActionKind.START_STUDY -> "study"
            PetActionKind.START_WORK -> "work"
            PetActionKind.START_ADVENTURE -> "adventure"
            else -> return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        }
        if (capped(cfg, state, kindKey, ignoreAdventureCap = scheduled != null)) {
            actions += "$kindKey 已达每日上限"
            if (scheduled != null) {
                state = PetSchedulePlanner.advance(schedule, state)
                return state.copy(nextWakeAtMs = nowMs + 5_000L)
            }
            return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        }
        val option = decision.option ?: return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        val plannedDurationSec = PetSceneEconomics.durationSecondsOf(option.duration)
        val shortAdv = kindKey == "adventure" && plannedDurationSec in 1..ShortAdventurePace.SHORT_ADV_SEC
        if (shortAdv) {
            val wait = ShortAdventurePace.waitMs(state, nowMs, cfg.shortAdvGapSeconds.coerceAtLeast(0) * 1000L)
            if (wait > 0) {
                actions += "短冒险节奏：${(wait + 999) / 1000}s 后再开（连续失败 ${state.shortAdvFails} 次）"
                return state.copy(nextWakeAtMs = nowMs + wait)
            }
            state = ShortAdventurePace.noteSent(state, nowMs)
        }

        if (!pageGate(apis, cfg, kindKey, actions)) {
            return state.copy(nextWakeAtMs = nowMs + FAIL_BACKOFF_MS)
        }

        // 打工时先规划雇佣（复用当天已建立的，否则探好友池）；其它任务只有自己开工。
        val hirePlan = if (kindKey == "work") {
            planHires(
                apis = apis,
                cfg = cfg,
                state = state,
                actions = actions,
                targetCareer = decision.careerType,
                targetDurationMin = ((plannedDurationSec + 59) / 60).toInt(),
            )
        } else state to emptyList()
        state = hirePlan.first
        val hireCandidates = hirePlan.second

        // 开工前先记认领：写回包丢失/为空时，下一轮靠它把状态里的陌生任务领回自家。
        val claimed = state.copy(
            startClaim = PetStartClaim(
                kind = kindKey,
                name = option.name,
                atMs = nowMs,
                durationSec = plannedDurationSec,
            ),
        )
        var started: PetResult<StartedStory>? = null
        var hiredUsed: PetHireRef? = null
        val attempts: List<PetHireRef?> =
            if (kindKey == "work" && hireCandidates.isNotEmpty()) hireCandidates + null else listOf(null)
        for (candidate in attempts) {
            val r = when (kindKey) {
                "study" -> PetResult.write { apis.story.startSchool(option) }
                "work" -> PetResult.write {
                    apis.story.startWork(option, candidate?.let { it.uin to it.petId })
                }
                else -> PetResult.write { apis.story.startAdventure(option) }
            }
            // 只有“服务器明确拒绝”才换下一位雇佣；回包未确认绝不叠发第二发。
            if (r is PetResult.Rejected && candidate != null) {
                actions += "雇佣 ${candidate.name.ifBlank { candidate.uin }} 开工被拒（${r.describe()}），换下一位"
                continue
            }
            started = r
            hiredUsed = candidate
            break
        }
        val startResult = started ?: return claimed.copy(nextWakeAtMs = nowMs + FAIL_BACKOFF_MS)
        val story = startResult.getOrNull()
        if (story == null || story.storyId.isEmpty()) {
            val failureText = startResult.describe()
            val rejected = startResult is PetResult.Rejected
            actions += if (rejected) "开始$kindKey 失败：$failureText" else "开始$kindKey 已发出未确认：$failureText"
            val fatigue = if (rejected) PetFatigueText.detect(failureText, option.unavailableReason) else null
            val careerGate = startResult is PetResult.Rejected && (
                startResult.code in PetProto.CAREER_GATE_CODES ||
                    failureText.contains("未达到该职业参与要求")
                )
            if (careerGate) {
                actions += "职业门禁：$kindKey career=${decision.careerType} 今天不再试该职业"
            }
            val newCounters = buildMap {
                putAll(state.counters)
                if (fatigue != null) put("$kindKey-fatigue", (get("$kindKey-fatigue") ?: 0) + 1)
                if (careerGate) put("career-gate-${decision.careerType}", (get("career-gate-${decision.careerType}") ?: 0) + 1)
            }
            var failed = claimed.copy(
                counters = newCounters,
                startClaim = if (rejected) null else claimed.startClaim,
                consecutiveFailures = if (rejected) state.consecutiveFailures + 1 else state.consecutiveFailures,
                lastError = (if (fatigue != null) "检测到疲劳：${fatigue.take(60)}" else state.lastError).take(300),
                nextWakeAtMs = nowMs + if (!rejected) 60_000L else if (fatigue != null) cfg.idleRecheckSeconds * 1000L else backoffMs(state.consecutiveFailures + 1),
            )
            if (shortAdv) failed = ShortAdventurePace.noteFail(failed, nowMs)
            return failed
        }

        val durationSec = story.durationSeconds.takeIf { it > 0 }
            ?: PetSceneEconomics.durationSecondsOf(option.duration)
        val expectedEnd = nowMs + (if (durationSec > 0) durationSec * 1000L else DEFAULT_TASK_DURATION_MS)
        val encourageTarget = if (cfg.encourageEnabled) cfg.encourageTimes.coerceIn(0, 10) else 0
        val pending = PetPendingStory(
            storyId = story.storyId,
            kind = kindKey,
            name = option.name,
            dispatchedAtMs = nowMs,
            expectedEndAtMs = expectedEnd,
            durationSec = durationSec,
            subEvent = option.subEventType,
            careerType = decision.careerType,
            hired = hiredUsed != null,
            encourageTarget = encourageTarget,
        )
        var next = claimed.markMine(story.storyId).copy(
            pending = pending,
            startClaim = null,
            consecutiveFailures = 0,
            nextWakeAtMs = expectedEnd + cfg.settleGraceSeconds * 1000L,
            lastAction = "开始${pending.kindCn}「${option.name}」",
        )
        if (hiredUsed != null) {
            next = next.bump("hire").copy(
                hiresToday = next.hiresToday + 1,
                activeHire = PetHireRef(hiredUsed.uin, hiredUsed.petId, hiredUsed.name),
            )
            actions += "雇佣 ${hiredUsed.name.ifBlank { hiredUsed.uin }} 开工"
        } else if (hireCandidates.isNotEmpty()) {
            // 候选都试过仍没雇成：清掉已建立的雇佣，按自己开工。
            next = next.copy(activeHire = null)
        }
        val minutes = ((durationSec + 59) / 60).toInt().takeIf { it > 0 }
            ?: PetSceneEconomics.durationMinutes(option.duration)
        val (countedState, counted) = next.countTaskOnce(story.storyId, kindKey, minutes)
        next = countedState
        if (counted) {
            next = next.addEvent(
                PetTimelineEvent(
                    atMs = nowMs,
                    kind = kindKey,
                    name = option.name,
                    seconds = durationSec,
                ),
            )
        }
        // 学费由服务器在开课时扣下：记成模块支出，避免下一轮观测被当成用户手动消费。
        if (kindKey == "study" && decision.costGold > 0) {
            next = next.noteSpend(decision.costGold.toLong())
        }
        actions += "开始${pending.kindCn}「${option.name}」${formatDuration(durationSec)} storyId=${story.storyId.take(24)}"

        if (encourageTarget > 0 && kindKey != "adventure") {
            val r = PetResult.write { apis.story.encourage(story.storyId) }
            if (r.ok) {
                next = next.copy(
                    pending = next.pending?.copy(
                        encouraged = true,
                        encourageDone = 1,
                        lastEncourageAtMs = nowMs,
                    ),
                )
                actions += "鼓励已发送（1/$encourageTarget）"
            } else if (r is PetResult.Rejected) {
                next = next.copy(pending = next.pending?.copy(encourageDone = encourageTarget))
            }
        }

        if (cfg.useTaskItems) {
            next = maybeUseTaskItem(apis, cfg, next, pending, actions)
        }

        if (shortAdv) next = ShortAdventurePace.noteOk(next)

        if (cfg.balancedStudy && scheduled == null && kindKey == "study") {
            val used = catalog.courses.firstOrNull {
                it.subEventType == option.subEventType && it.name == option.name
            }?.attr
            if (used != null) {
                next = next.copy(studyRotationNext = StudyRotation.indexAfter(next.studyRotationNext, used))
            }
        }

        if (scheduled != null) {
            val (advanced, done) = PetSchedulePlanner.recordStart(
                schedule = schedule,
                state = next,
                step = scheduled.step,
                taskMinutes = minutes,
            )
            next = advanced
            actions += "排班 第${scheduled.index + 1}/${schedule.steps.size}步 ${scheduled.step.kind} ${if (done) "已完成" else "进行中"}"
        }
        return next
    }

    private fun maybeUseTaskItem(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        pending: PetPendingStory,
        actions: MutableList<String>,
    ): PetAccountState {
        val enabled = when (pending.kind) {
            "study" -> cfg.studyItemEnabled || cfg.useTaskItems
            "work" -> cfg.workItemEnabled || cfg.useTaskItems
            else -> false
        }
        if (!enabled) return state
        val family = if (pending.kind == "study") 356L else if (pending.kind == "work") 357L else return state
        val stack = PetResult.read { apis.item.inventory(family) }.getOrNull()?.firstOrNull { it.count > 0 } ?: return state
        val r = PetResult.write { apis.item.use(family, pending.storyId) }
        when {
            r.ok -> actions += "使用${pending.kindCn}道具「${stack.name}」"
            r is PetResult.Rejected && r.code == 135109 -> actions += "本趟已喝过 1 杯，跳过（${stack.name}）"
            else -> actions += "使用道具未确认：${r.describe()}"
        }
        return state
    }

    private fun pageGate(
        apis: PetApis,
        cfg: PetPolicyConfig,
        kindKey: String,
        actions: MutableList<String>,
    ): Boolean {
        if (!cfg.pageRulesGate) return true
        val scene = PetPlanner.sceneOf(kindKey)
        if (scene == 0L) return true
        val rules = PetResult.read { apis.story.pageRules(PetProto.PAGE_OUTDOOR) }.getOrNull() ?: return true
        val path = rules.paths.firstOrNull { it.first == PetProto.PAGE_OUTDOOR && it.second == scene }
        if (path == null) {
            if (kindKey != "adventure" && rules.paths.isNotEmpty()) {
                actions += "页面规则未下发事件 $scene（服务端剩余=${rules.serverCount ?: "未知"}），本轮不开新任务"
                return false
            }
            return true
        }
        PetResult.write { apis.story.reportEvent(path.first, path.second, path.third) }
        return true
    }

    /** 手动刷新目录：给排班编辑器选具体条目用；失败返回 null，不改变原快照。 */
    fun refreshCatalogNow(uin: String): PetCatalogSnapshot? {
        val cfg = store.loadConfig(uin)
        val state = store.loadState(uin)
        return runCatching {
            val apis = runtime.apis(uin)
            val nowMs = clock()
            val fullCfg = cfg.copy(workEnabled = true, studyEnabled = true, adventureEnabled = true, careerProbeLimit = 50)
            val loaded = loadCatalog(apis, fullCfg, state.values, state.rewardSamples, state.advEvLive, nowMs)
            val snap = snapshotOf(loaded, nowMs)
            store.saveState(uin, state.copy(catalog = snap))
            snap
        }.onFailure { log("PET_CAT", "uin=$uin 刷新目录失败 ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
    }

    private fun snapshotOf(catalog: PetCatalog, nowMs: Long): PetCatalogSnapshot = PetCatalogSnapshot(
        atMs = nowMs,
        careers = catalog.careers,
        courses = catalog.courses.map {
            PetCatalogEntry(it.name, it.subEventType, 0, "", attrName(it.attr), it.durationMin, it.durationSec, it.fee, it.canDo)
        },
        jobs = catalog.jobs.map {
            PetCatalogEntry(it.name, it.subEventType, it.careerType, it.careerName, "", it.durationMin, it.durationSec, 0, it.canDo)
        },
        adventures = catalog.adventures.map {
            PetCatalogEntry(it.name, it.subEventType, 0, "", attrName(it.attr), it.durationMin, it.durationSec, 0, it.canDo)
        },
    )

    private fun loadCatalog(
        apis: PetApis,
        cfg: PetPolicyConfig,
        values: PetValuesSnapshot,
        learned: Map<String, PetRewardSample>,
        advEvLive: Double,
        nowMs: Long,
    ): PetCatalog {
        val gold = values.gold.roundToLong()
        val courses = if (cfg.studyEnabled) {
            runCatching {
                val stage = apis.story.schoolStage()
                apis.story.courses(stage)
                    .map { PetSceneEconomics.parseCourse(it) }
            }.onFailure { log(TAG, "读取课程目录失败：${it.message}") }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val unlockedCareers = ArrayList<PetCareerRef>()
        val jobs = if (cfg.workEnabled) {
            val careers = runCatching { apis.story.careers().filter { it.unlocked } }
                .onFailure { log(TAG, "读取职业总览失败：${it.message}") }
                .getOrDefault(emptyList())
            careers.forEach { c ->
                if (c.careerType > 0) unlockedCareers += PetCareerRef(c.careerType, c.name)
            }
            val ordered = careers.sortedBy {
                if (cfg.preferCareerType > 0 && it.careerType == cfg.preferCareerType) 0 else 1
            }
            // 单个职业未达参与要求（135061/14561）只跳过该职业；探测预算只算“读成功的职业”，
            // 否则前几个职业都被门禁时整个岗位目录会被拖空。
            val collected = ArrayList<JobInfo>()
            var probed = 0
            for (career in ordered) {
                if (probed >= cfg.careerProbeLimit.coerceAtLeast(1)) break
                val list = runCatching {
                    apis.story.jobs(career.careerType)
                        .map { PetSceneEconomics.parseJob(it, career.careerType).copy(careerName = career.name) }
                }.onFailure { e ->
                    val code = (e as? PetGateway.PetServerError)?.code
                    if (code in PetProto.CAREER_GATE_CODES || e.message?.contains("未达到该职业参与要求") == true) {
                        log(TAG, "职业 ${career.name}(${career.careerType}) 未达参与要求，跳过")
                    } else {
                        log(TAG, "职业 ${career.name}(${career.careerType}) 岗位目录失败：${e.message}")
                    }
                }.getOrDefault(emptyList())
                if (list.isNotEmpty()) {
                    collected += list
                    probed++
                }
            }
            collected
        } else {
            emptyList()
        }
        val adventures = if (cfg.adventureEnabled) {
            runCatching {
                apis.story.adventures()
                    .map { PetSceneEconomics.parseAdventure(it) }
            }.onFailure { log(TAG, "读取冒险目录失败：${it.message}") }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val learnedJobs = jobs.map { job ->
            val key = "w2c${job.careerType}t${job.durationMin}"
            val byCareer = learned[key]?.takeIf { it.count >= 1 && (it.gold > 0 || it.points > 0) }
            val bySub = learned["w2${job.subEventType}"]?.takeIf { it.count >= 1 && (it.gold > 0 || it.points > 0) }
            val legacy = learned["w${job.durationMin}"]?.takeIf { it.count >= 2 && (it.gold > 0 || it.points > 0) }
            val sample = byCareer ?: bySub ?: legacy
            val avgGold = sample?.takeIf { it.gold > 0 }?.let { it.gold / it.count }
            val avgPoints = sample?.takeIf { it.points > 0 }?.let { (it.points / it.count).toInt() }
            val needGold = avgGold != null && (job.income <= 0 || !job.incomeKnown)
            val needPoints = avgPoints != null && job.points <= 0
            if (needGold || needPoints) {
                job.copy(
                    income = if (needGold) avgGold!!.toInt() else job.income,
                    incomeKnown = if (needGold) true else job.incomeKnown,
                    incomeLearned = if (needGold) true else job.incomeLearned,
                    points = if (needPoints) avgPoints!! else job.points,
                )
            } else {
                job
            }
        }
        val learnedAdventures = adventures.map { adv ->
            val key = "a${adv.durationMin}"
            val sample = learned[key]?.takeIf { it.count >= 1 && it.gold > 0 }
            val avg = sample?.let { it.gold / it.count } ?: advEvLive.takeIf { it > 0 }
            if (avg != null && (adv.income <= 0 || !adv.incomeKnown)) {
                adv.copy(income = avg.toInt(), incomeKnown = true)
            } else {
                adv
            }
        }
        log(
            TAG,
            "目录读数 courses=${courses.size} jobs=${learnedJobs.size} adventures=${learnedAdventures.size} learned=${learned.size} @$nowMs",
        )
        return PetCatalog(courses, learnedJobs, learnedAdventures, unlockedCareers)
    }

    private fun capped(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        kindKey: String,
        ignoreAdventureCap: Boolean = false,
    ): Boolean {
        if (state.count("$kindKey-fatigue") > 0) return true
        return when (kindKey) {
            "work" -> cfg.maxWorkPerDay >= 0 && state.count("work") >= cfg.maxWorkPerDay
            "study" -> cfg.maxStudyPerDay >= 0 && state.count("study") >= cfg.maxStudyPerDay
            "adventure" -> (!ignoreAdventureCap && state.count("adv-capped") > 0) ||
                (cfg.maxAdventurePerDay >= 0 && state.count("adventure") >= cfg.maxAdventurePerDay)
            else -> false
        }
    }

    // —————————————————————————————— 好友互动 ——————————————————————————————

    private fun maybeFriends(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.friendEnabled || cfg.friendMaxPerCycle <= 0) return stateIn
        val interval = if (cfg.friendIntervalMinutes <= 0) Long.MAX_VALUE else cfg.friendIntervalMinutes * 60_000L
        if (stateIn.lastFriendCycleAtMs > 0 && nowMs - stateIn.lastFriendCycleAtMs < interval) return stateIn
        val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
        var state = stateIn.copy(lastFriendCycleAtMs = nowMs)
        if (pool.isEmpty()) {
            actions += "好友池为空，跳过互动"
            return state
        }
        var visited = 0
        var poked = 0
        var patted = 0
        for (friend in pool.filter {
            it.uin != apis.selfUin() &&
                FriendLists.allows(it.uin, cfg.friendList, cfg.friendListMode) &&
                it.uin !in stateIn.pkExcludedUins &&
                (!cfg.patSparkOnly || stateIn.sparkRoster.any { s -> s.uin == it.uin })
        }.shuffled(random).take(cfg.friendMaxPerCycle)) {
            if (cfg.friendVisit) {
                val r = PetResult.write { apis.friend.visit(friend.uin, friend.petId) }
                if (r.ok) { visited++; state = state.bump("friend_visit") }
                jitter()
            }
            if (cfg.friendPoke) {
                val r = PetResult.write { apis.friend.poke(friend.uin) }
                when {
                    r.ok -> { poked++; state = state.bump("friend_poke") }
                    r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT -> Unit
                }
                jitter()
            }
            if (cfg.friendPat) {
                val r = PetResult.write { apis.friend.pat(friend.uin, friend.petId) }
                if (r.ok) { patted++; state = state.bump("friend_pat") }
                jitter()
            }
            if (cfg.coinBagEnabled && friend.bagId.isNotEmpty() && friend.bagId !in state.claimedCoinBags &&
                (cfg.coinBagMaxPerDay < 0 || state.count("coin_bag") < cfg.coinBagMaxPerDay)
            ) {
                val r = PetResult.write { apis.friend.openCoinBag(friend.petId, friend.bagId) }
                if (r.ok) {
                    state = state.copy(claimedCoinBags = (state.claimedCoinBags + friend.bagId).takeLast(PetAccountState.MAX_CLAIMED_BAGS))
                    state = state.bump("coin_bag")
                }
            }
        }
        if (cfg.likeBackEnabled) {
            val visitors = PetResult.read { apis.friend.likeVisitors() }.getOrNull().orEmpty()
            for (v in visitors.filter {
                it.today && it.uin != apis.selfUin() &&
                    FriendLists.allows(it.uin, cfg.friendList, cfg.friendListMode)
            }.take(3)) {
                PetResult.write { apis.friend.poke(v.uin) }
                jitter()
            }
        }
        if (visited + poked + patted > 0) actions += "好友互动：访问$visited 踩踩$poked 摸摸$patted"
        // 好友互动单独记一条流水，便于控制台过滤。
        store.recordRun(
            uin = apis.session.uin,
            taskKey = "pet_friend",
            ok = true,
            pending = false,
            detail = "访问$visited 踩踩$poked 摸摸$patted（池 ${pool.size}）",
            durationMs = 0,
        )
        return state
    }

    /**
     * 好友代照顾（原 `FriendManager.careRound` 简化版）：
     * 读好友三属性，低于 floor 时一键照顾或代喂/代洗；每日上限按次计。
     */
    private fun maybeFriendCare(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.friendCareEnabled && !cfg.friendOneClickEnabled) return stateIn
        if (stateIn.lastFriendCareAtMs > 0 && nowMs - stateIn.lastFriendCareAtMs < FRIEND_CARE_INTERVAL_MS) return stateIn
        val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
        var state = stateIn.copy(lastFriendCareAtMs = nowMs)
        if (pool.isEmpty()) {
            actions += "好友池为空，跳过代照顾"
            return state
        }
        var cared = 0
        var oneClick = 0
        for (friend in pool.filter {
            it.uin != apis.selfUin() && it.petId.isNotEmpty() &&
                FriendLists.allows(it.uin, cfg.friendList, cfg.friendListMode) &&
                it.uin !in stateIn.pkExcludedUins
        }.shuffled(random).take(cfg.friendMaxPerCycle.coerceIn(1, 6))) {
            if (cfg.friendOneClickEnabled && cfg.friendOneClickMaxPerDay >= 0 &&
                !PetCaps.allows(state.count("friend_oneclick"), cfg.friendOneClickMaxPerDay)
            ) {
                break
            }
            if (!cfg.friendOneClickEnabled && cfg.friendCareMaxPerDay >= 0 &&
                !PetCaps.allows(state.count("friend_care"), cfg.friendCareMaxPerDay)
            ) {
                break
            }
            val values = PetResult.read { apis.profile.friendValues(friend.petId) }.getOrNull() ?: continue
            val needFeed = values.hunger < cfg.friendCareFloor
            val needBath = values.clean < cfg.friendCareFloor
            if (!needFeed && !needBath) continue
            if (cfg.friendOneClickEnabled) {
                val r = PetResult.write { apis.friend.oneClickCare(friend.petId) }
                if (r.getOrNull() == true) {
                    state = state.bump("friend_oneclick")
                    oneClick++
                }
                jitter()
                continue
            }
            if (needFeed) {
                val stock = PetResult.read { apis.care.biscuits() }.getOrNull() ?: 0L
                if (stock > 0) {
                    val r = PetResult.write { apis.care.feedFriend(friend.uin, friend.petId) }
                    if (r.ok) {
                        state = state.bump("friend_care")
                        cared++
                        if (cfg.feedPushEnabled) {
                            PetResult.write { apis.care.feedPush(friend.uin) }
                        }
                    }
                    jitter()
                }
            }
            if (needBath) {
                val soap = PetResult.read { apis.care.soap() }.getOrNull() ?: 0L
                if (soap > 0) {
                    val r = PetResult.write { apis.care.bath(PetProto.SOAP_ITEM_ID, 1, friend.uin, friend.petId) }
                    if (r.ok) {
                        state = state.bump("friend_care")
                        cared++
                    }
                    jitter()
                }
            }
        }
        if (cared + oneClick > 0) {
            actions += "好友代照顾：代喂/代洗 $cared 次 · 一键 $oneClick 次"
            store.recordRun(
                uin = apis.session.uin,
                taskKey = "pet_friend_care",
                ok = true,
                pending = false,
                detail = "代喂/代洗 $cared 次，一键 $oneClick 次",
                durationMs = 0,
            )
        }
        return state
    }

    /**
     * 控制台昵称导入用：优先返回好友池缓存；缓存过期或强制刷新时现读一次并写回。
     * 现读失败时回退旧缓存，保证离线也能按昵称导入。
     */
    fun friendRosterNow(uin: String, forceRefresh: Boolean = false): List<PetFriendRef> {
        val state = store.loadState(uin)
        val fresh = state.friendRoster.isNotEmpty() &&
            state.friendRosterAtMs > 0 && clock() - state.friendRosterAtMs < FRIEND_ROSTER_TTL_MS
        if (!forceRefresh && fresh) return enrichFriends(state.friendRoster, state.friendMeta)
        val apis = runtime.apis(uin)
        val live = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
            .map { PetFriendRef(it.uin, it.displayName, it.petId) }
            .filter { it.uin.isNotBlank() }
        if (live.isNotEmpty()) {
            val next = state.withFriendRoster(live, clock())
            store.saveState(uin, next)
            return enrichFriends(live, next.friendMeta)
        }
        return enrichFriends(state.friendRoster, state.friendMeta)
    }

    private fun enrichFriends(items: List<PetFriendRef>, meta: Map<String, PetFriendMeta>): List<PetFriendRef> =
        items.map {
            val m = meta[it.uin]
            if (m == null) it else it.copy(remark = m.remark, group = m.group)
        }

    /** 每 [PetPolicyConfig.friendRosterRefreshMinutes] 分钟刷新一次好友池缓存；失败保留旧缓存。 */
    private fun refreshFriendRosterIfDue(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (cfg.friendRosterRefreshMinutes <= 0) return state
        if (state.friendRosterAtMs > 0 && nowMs - state.friendRosterAtMs < cfg.friendRosterRefreshMinutes * 60_000L) return state
        val live = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
            .map { PetFriendRef(it.uin, it.displayName, it.petId) }
            .filter { it.uin.isNotBlank() }
        if (live.isEmpty()) return state
        actions += "好友池缓存更新 ${live.size} 人"
        return state.withFriendRoster(live, nowMs)
    }

    /** 界面“补踩一组人”：逐个 0x985b，成功写本地火花状态；返回成功数。 */
    fun pokeSparkBatchNow(uin: String, targets: List<String>): Int {
        val apis = runtime.apis(uin)
        var state = store.loadState(uin)
        var okCount = 0
        val today = runCatching { java.time.LocalDate.parse(state.day).toEpochDay().toInt() }.getOrDefault(0)
        for (target in targets.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(500)) {
            val r = PetResult.write { apis.friend.poke(target) }
            if (r.ok || (r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT)) {
                state = state.bump("spark").copy(
                    sparkPokedToday = (state.sparkPokedToday + target).distinct().takeLast(1000),
                    sparkLastPokedDay = (state.sparkLastPokedDay + (target to today)).entries.toList().takeLast(1000)
                        .associate { it.key to it.value },
                    sparkRoster = state.sparkRoster.map { if (it.uin == target) it.copy(pokedToday = true) else it },
                )
                okCount++
            }
        }
        store.saveState(uin, state)
        return okCount
    }

    /** 界面“补踩”一个人：只发 0x985b，并同步本地火花名册。 */
    fun pokeSparkNow(uin: String, target: String): Boolean {
        if (target.isBlank()) return false
        val apis = runtime.apis(uin)
        val r = PetResult.write { apis.friend.poke(target) }
        val ok = r.ok || (r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT)
        if (ok) {
            val state = store.loadState(uin)
            store.saveState(
                uin,
                state.copy(
                    sparkRoster = state.sparkRoster.map {
                        if (it.uin == target) it.copy(pokedToday = true) else it
                    },
                ).bump("spark"),
            )
        }
        return ok
    }

    /**
     * 火花互踩（原 `SparkPolicy` 的简化版）：读 0x9b87，给今日还没互踩的前 N 人踩一次。
     * 名册翻页缓存/断火提醒/今晚熄火这些没有迁移，只保留“每天踩一轮”的基本盘。
     */
    private fun maybeSpark(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.sparkEnabled) return stateIn
        if (stateIn.lastSparkAtMs > 0 && nowMs - stateIn.lastSparkAtMs < SPARK_INTERVAL_MS) return stateIn
        var state = stateIn.copy(lastSparkAtMs = nowMs)
        val sparks = PetResult.read { apis.friend.sparks() }.getOrNull().orEmpty()
        if (sparks.isEmpty()) {
            actions += "火花列表为空/读取失败"
            return state
        } else {
            state = state.copy(
                sparkRoster = sparks.map {
                    PetSparkSnapshot(
                        uin = it.uin,
                        nick = it.nick,
                        stage = it.stage.name,
                        days = it.days,
                        gapDays = it.gapDays,
                        pokedToday = it.pokedToday,
                        text = it.text,
                        atMs = nowMs,
                    )
                },
                sparkRosterAtMs = nowMs,
            )
            state = state.withSparkFriendHistory(
                day = state.day,
                rows = sparks.map {
                    PetSparkFriendHistory(
                        day = state.day,
                        uin = it.uin,
                        nick = it.nick,
                        stage = it.stage.name,
                        days = it.days,
                        gapDays = it.gapDays,
                        pokedToday = it.pokedToday,
                        atRisk = it.stage == io.github.luna.autosinin.protocol.pet.SparkStage.REKINDLE &&
                            (it.gapDays < 0 || it.gapDays >= SparkPolicy.REMIND_GAP),
                    )
                },
            )
        }

        val atRisk = SparkPolicy.atRisk(sparks, cfg.sparkBlacklist.toSet(), cfg.sparkListMode)
        if (cfg.sparkRemindOn && atRisk.isNotEmpty()) {
            state = state.withAlert(
                id = "spark",
                text = "火花快断了：${atRisk.take(3).joinToString("、") { "${it.nick.ifBlank { it.uin }}（${it.gapDays}天）" }}",
                nowMs = nowMs,
                level = "info",
            )
        } else {
            state = state.clearAlert("spark")
        }

        // 好友池是“每日踩所有好友”的名册；火花列表只用于状态/排序。
        val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
        val roster = (if (pool.isNotEmpty()) pool.map { it.uin } else sparks.map { it.uin })
            .filter { it.isNotBlank() }
        val pokedSet = (state.sparkPokedToday + sparks.filter { it.pokedToday }.map { it.uin }).toSet()
        val today = runCatching { java.time.LocalDate.parse(state.day).toEpochDay().toInt() }.getOrDefault(0)

        var poked = 0
        val targets = SparkPolicy.dailyTargets(
            roster = roster,
            blacklist = cfg.sparkBlacklist.toSet(),
            pokedToday = pokedSet,
            selfUin = apis.selfUin(),
            sparks = sparks,
            skipToday = state.sparkSkipToday.toSet(),
            lastPokedDay = state.sparkLastPokedDay,
            mode = cfg.sparkListMode,
        )
        for (uin in targets.take(cfg.sparkPerRound.coerceAtLeast(1))) {
            if (cfg.sparkMaxPerDay >= 0 && !PetCaps.allows(state.count("spark"), cfg.sparkMaxPerDay)) break
            val r = PetResult.write { apis.friend.poke(uin) }
            val ok = r.ok || (r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT)
            if (ok) {
                state = state.bump("spark").copy(
                    sparkPokedToday = (state.sparkPokedToday + uin).distinct().takeLast(1000),
                    sparkLastPokedDay = (state.sparkLastPokedDay + (uin to today)).entries.toList().takeLast(1000)
                        .associate { it.key to it.value },
                    sparkRoster = state.sparkRoster.map {
                        if (it.uin == uin) it.copy(pokedToday = true) else it
                    },
                )
                poked++
            } else {
                state = state.copy(sparkSkipToday = (state.sparkSkipToday + uin).distinct().takeLast(1000))
            }
            jitter()
        }

        if (cfg.sparkReturnEnabled) {
            val visitors = PetResult.read { apis.friend.likeVisitors() }.getOrNull()
            if (visitors != null) {
                val returns = SparkPolicy.returnTargets(
                    enabled = true,
                    visitors = visitors,
                    roster = roster.toSet(),
                    blacklist = cfg.sparkBlacklist.toSet(),
                    pokedToday = (pokedSet + state.sparkPokedToday).toSet(),
                    selfUin = apis.selfUin(),
                    dailyOn = true,
                    mode = cfg.sparkListMode,
                )
                for (uin in returns.take(cfg.sparkPerRound.coerceAtLeast(1))) {
                    if (cfg.sparkMaxPerDay >= 0 && !PetCaps.allows(state.count("spark"), cfg.sparkMaxPerDay)) break
                    val r = PetResult.write { apis.friend.poke(uin) }
                    if (r.ok || (r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT)) {
                        state = state.bump("spark").copy(
                            sparkPokedToday = (state.sparkPokedToday + uin).distinct().takeLast(1000),
                            sparkLastPokedDay = (state.sparkLastPokedDay + (uin to today)).entries.toList().takeLast(1000)
                                .associate { it.key to it.value },
                        )
                        poked++
                    }
                    jitter()
                }
            }
        }

        // 今晚断火：只在已点亮、今天还没完成双向互踩的人里提醒。
        val nowTime = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalTime()
        if (cfg.sparkTonightOn && sparks.isNotEmpty() && nowTime.hour * 60 + nowTime.minute >= cfg.sparkTonightAtMin.coerceIn(0, 1439)) {
            val visitors = PetResult.read { apis.friend.likeVisitors() }.getOrNull()
            if (visitors != null) {
                val visited = visitors.filter { it.today }.map { it.uin }.toSet()
                val localPoked = state.sparkPokedToday.toSet()
                val misses = sparks.filter {
                    it.stage == io.github.luna.autosinin.protocol.pet.SparkStage.LIT &&
                        !it.pokedToday && SparkPolicy.allows(it.uin, cfg.sparkBlacklist.toSet(), cfg.sparkListMode) &&
                        !(it.uin in localPoked && it.uin in visited)
                }
                if (misses.isEmpty()) {
                    state = state.clearAlert("spark_tonight")
                } else {
                    state = state.withAlert(
                        id = "spark_tonight",
                        text = "今晚 24 点前不互踩，和 ${SparkPolicy.names(misses.map { it.nick.ifBlank { it.uin } })} 的火花会熄灭",
                        nowMs = nowMs,
                        level = "action",
                        incident = misses.map { it.uin }.sorted().joinToString(","),
                    )
                }
            } else {
                actions += "被踩明细读取失败，今晚断火提醒跳过"
            }
        }

        if (poked > 0) actions += "火花互踩 $poked 人"
        return state
    }

    /** 定时拉 0x994a：新出现的“雇佣了”通知只记日志/动作，供人看；确认仍由 handleStory 现拉。 */
    private fun maybePollHiredNotices(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.hiredPollEnabled) return stateIn
        if (stateIn.lastNoticePollAtMs > 0 && nowMs - stateIn.lastNoticePollAtMs < NOTICE_POLL_MS) return stateIn
        var state = stateIn.copy(lastNoticePollAtMs = nowMs)
        val notices = PetResult.read { apis.friend.hiredNotices() }.getOrNull() ?: return state
        val newest = notices.maxByOrNull { it.atMillis } ?: return state
        if (newest.atMillis <= state.lastNoticeAtMs) return state
        state = state.copy(lastNoticeAtMs = newest.atMillis)
        if (cfg.hireAlertOn && nowMs - newest.atMillis <= 6 * 3600_000L) {
            actions += "被 ${newest.employer.ifBlank { "好友" }} 雇佣（${clockText(newest.atMillis)}）"
            state = state.withAlert(
                id = "hired",
                text = "被 ${newest.employer.ifBlank { "好友" }} 雇佣（${clockText(newest.atMillis)}）",
                nowMs = nowMs,
                incident = newest.atMillis.toString(),
            )
        }
        return state
    }

    // —————————————————————————————— 工具 ——————————————————————————————

    private fun taskGapWaitMs(cfg: PetPolicyConfig, state: PetAccountState, nowMs: Long): Long {
        if (cfg.taskGapSeconds <= 0 || state.lastTaskEndAtMs <= 0) return 0L
        return (state.lastTaskEndAtMs + cfg.taskGapSeconds * 1000L - nowMs).coerceAtLeast(0L)
    }

    private fun pace(cfg: PetPolicyConfig) {
        if (cfg.maxActionDelayMs <= 0L) return
        val low = cfg.minActionDelayMs.coerceAtLeast(0)
        val high = cfg.maxActionDelayMs.coerceAtLeast(low)
        val ms = if (high <= low) low else random.nextLong(low, high + 1)
        try {
            sleeper(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun jitter() {
        try {
            sleeper(random.nextLong(250L, 900L))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun backoffMs(failures: Int): Long {
        val n = failures.coerceIn(1, 6)
        return minOf(FAIL_BACKOFF_MS shl (n - 1), 30 * 60_000L)
    }

    private fun formatDuration(sec: Long): String = when {
        sec <= 0 -> "(时长未知)"
        sec < 60 -> "(${sec}秒)"
        else -> "(${sec / 60}分钟)"
    }

    private fun Long?.orZero(): Long = this ?: 0L

    companion object {
        private const val TAG = "PET_RUN"
        private const val MAIL_CHECK_INTERVAL_MS = 6 * 60 * 60_000L
        private const val FRIEND_CARE_INTERVAL_MS = 30 * 60_000L
        private const val SPARK_INTERVAL_MS = 30 * 60_000L
        private const val NOTICE_POLL_MS = 10 * 60_000L
        private const val FRIEND_ROSTER_TTL_MS = 6 * 60 * 60_000L
        private const val DETAILS_REFRESH_MS = 6 * 60 * 60_000L
        private const val MAX_BAGS_PER_DAY = 5
        private const val WEATHER_CHECK_AFTER_SEC = 20L
        private const val CLAIM_HISTORY_WINDOW_MS = 15 * 60_000L
        private const val DEFAULT_TASK_DURATION_MS = 30 * 60_000L
        private const val FAIL_BACKOFF_MS = 5 * 60_000L
        private const val CYCLE_CONTINUE_DELAY_MS = 30_000L
    }
}
