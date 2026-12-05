package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.TaskState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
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
 * 具体子域由 [PetCareAndClaims]、[PetStoryHandler]、[PetSocialRunner] 与 [PetScheduleResolver] 协作完成。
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

    private val env = PetRunnerEnv(store, runtime, clock, sleeper, random, windowEndAt, zone, log)
    private val care = PetCareAndClaims(env)
    private val story = PetStoryHandler(env)
    private val social = PetSocialRunner(env, story)
    private val scheduleResolver = PetScheduleResolver(env, care, social)

    /** 同一 uin 的巡检串行化：调度器与手动触发并发时也只允许一轮在跑（写命令绝不允许交叠）。 */
    private val uinLocks = ConcurrentHashMap<String, ReentrantLock>()
    private val netHealth = PetNetHealth(threshold = 2)

    fun netStaleAt(uin: String): Long = netHealth.staleAt(uin)

    override fun runOnce(uin: String, trigger: String): PetCycleOutcome =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            store.withStateBatch(uin) { runOnceLocked(uin, trigger) }
        }

    /** 在账号写锁保护下做读-改-写，避免与周期巡检 [runOnce] 发生写丢失竞态。 */
    fun mutateState(uin: String, transform: (PetAccountState) -> PetAccountState): PetAccountState =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val next = transform(store.loadState(uin))
            store.saveState(uin, next)
            next
        }

    fun evict(uin: String) {
        uinLocks.remove(uin)
    }

    fun refreshCatalogNow(uin: String): PetCatalogSnapshot? =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { scheduleResolver.refreshCatalogNow(uin) }

    fun friendRosterNow(uin: String, forceRefresh: Boolean = false): List<PetFriendRef> =
        if (forceRefresh) {
            uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { social.friendRosterNow(uin, true) }
        } else {
            social.friendRosterNow(uin, false)
        }

    fun pokeSparkBatchNow(uin: String, targets: List<String>): Int =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { social.pokeSparkBatchNow(uin, targets) }

    fun pokeSparkNow(uin: String, target: String): Boolean =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { social.pokeSparkNow(uin, target) }

    fun recallNow(uin: String): Boolean =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { story.recallNow(uin) }

    fun pkNow(uin: String): Pair<Boolean, String> =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { social.pkNow(uin) }

    fun dryRunPlan(uin: String): PetDryRunResult? = scheduleResolver.dryRunPlan(uin)

    fun careNow(uin: String): Pair<Boolean, String> =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val apis = runtime.apis(uin)
            val cfg = store.loadConfig(uin)
            val nowMs = clock()
            var state = store.loadState(uin)
            apis.session.adoptPetId(state.petId, state.petName)
            val values = PetResult.read { apis.profile.values(withGold = true) }.getOrNull()
                ?: return@withLock false to "读取宠物面板失败"
            state = env.observeValues(state, values, nowMs)
            val actions = ArrayList<String>()
            val next = care.runCare(apis, cfg.copy(careEnabled = true), state, nowMs, actions)
            store.saveState(uin, next)
            true to (actions.joinToString("；").ifBlank { "体力/清洁已达标，无需照料" })
        }

    fun resetCareBlock(uin: String): Boolean =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val state = store.loadState(uin)
            val next = state.copy(
                feedFailCount = 0,
                bathFailCount = 0,
                feedBanUntilMs = 0L,
                bathBanUntilMs = 0L,
                counters = state.counters - listOf("feed-fail", "bath-fail"),
            ).clearAlert("care_blocked")
            store.saveState(uin, next)
            true
        }

    fun resetSchedule(uin: String): Boolean =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val state = store.loadState(uin)
            store.saveState(
                uin,
                state.copy(
                    scheduleCursor = 0,
                    scheduleRound = 0,
                    scheduleFinished = false,
                    scheduleStepCount = emptyMap(),
                    scheduleStepMinutes = emptyMap(),
                    ledger = state.ledger.map { if (it.stepId.isEmpty()) it else it.copy(stepId = "", stepRound = 0) },
                ),
            )
            true
        }

    fun cancelHireNow(uin: String, friendPetId: String = ""): Pair<Boolean, String> =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val apis = runtime.apis(uin)
            val state = store.loadState(uin)
            apis.session.adoptPetId(state.petId, state.petName)
            val targetPetId = friendPetId.ifBlank { state.activeHire?.petId.orEmpty() }
            if (targetPetId.isBlank()) return@withLock false to "当前没有已建立的雇佣对象"
            val r = PetResult.write { apis.friend.cancelHire(targetPetId) }
            if (r.ok) {
                store.saveState(uin, state.copy(activeHire = null))
                true to "已取消雇佣"
            } else {
                false to "取消雇佣失败：${r.describe()}"
            }
        }

    fun refreshSparksNow(uin: String): List<PetSparkSnapshot>? =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val apis = runtime.apis(uin)
            val nowMs = clock()
            val list = PetResult.read { apis.friend.sparks() }.getOrNull() ?: return@withLock null
            val state = store.loadState(uin)
            val snaps = list.map {
                PetSparkSnapshot(it.uin, it.nick, it.stage.name, it.days, it.gapDays, it.pokedToday, it.text, nowMs)
            }
            store.saveState(uin, state.copy(sparkRoster = snaps, sparkRosterAtMs = nowMs, lastSparkListAtMs = nowMs))
            snaps
        }

    fun claimCoinBagsNow(uin: String): Pair<Boolean, String> =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val apis = runtime.apis(uin)
            val cfg = store.loadConfig(uin).copy(coinBagEnabled = true)
            val nowMs = clock()
            val state = store.loadState(uin).copy(lastCoinBagScanAtMs = 0L)
            apis.session.adoptPetId(state.petId, state.petName)
            val actions = ArrayList<String>()
            val next = care.runDailyClaims(
                apis,
                cfg.copy(checkinEnabled = false, mailEnabled = false, dailyItemEnabled = false, diaryLikeEnabled = false, vipGiftEnabled = false, adGiftOn = false),
                state,
                nowMs,
                actions,
            )
            store.saveState(uin, next)
            true to (actions.joinToString("；").ifBlank { "当前没有可领取的福袋" })
        }

    fun claimAdGiftNow(uin: String): Pair<Boolean, String> =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val apis = runtime.apis(uin)
            val state = store.loadState(uin)
            apis.session.adoptPetId(state.petId, state.petName)
            val petId = runCatching { apis.ensurePetId() }.getOrDefault("")
            if (petId.isEmpty()) return@withLock false to "还没读到 petId，请先在线巡检一次"
            val r = apis.rewardAd.watchDailyGift(petId)
            if (r.ok) {
                store.saveState(uin, state.bump("ad_gift").bump("ad_gift_try"))
                true to "已领取每日广告免费福利"
            } else {
                false to "每日广告福利未领取：${r.message}"
            }
        }

    internal fun runtimeApis(uin: String) = runtime.apis(uin)

    fun claimMailNow(uin: String): Pair<Boolean, String> =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val apis = runtime.apis(uin)
            val cfg = store.loadConfig(uin).copy(mailEnabled = true)
            val nowMs = clock()
            val state = store.loadState(uin).copy(lastMailCheckAtMs = 0L)
            apis.session.adoptPetId(state.petId, state.petName)
            val actions = ArrayList<String>()
            val next = care.runDailyClaims(
                apis,
                cfg.copy(checkinEnabled = false, dailyItemEnabled = false, diaryLikeEnabled = false, vipGiftEnabled = false, coinBagEnabled = false, adGiftOn = false),
                state,
                nowMs,
                actions,
            )
            store.saveState(uin, next)
            true to (actions.joinToString("；").ifBlank { "信箱领取完成" })
        }

    fun settleNow(uin: String, force: Boolean = false): Pair<Boolean, String> =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock {
            val apis = runtime.apis(uin)
            val nowMs = clock()
            val cfg = store.loadConfig(uin)
            var state = store.loadState(uin)
            apis.session.adoptPetId(state.petId, state.petName)
            val st = PetResult.read { apis.story.status() }.getOrNull()
            val sid = st?.storyId?.ifBlank { state.pending?.storyId.orEmpty() } ?: state.pending?.storyId.orEmpty()
            if (sid.isBlank()) return@withLock false to "当前没有可结算的任务"
            if (!force && st != null && st.remainingSeconds > 0L) {
                return@withLock false to "任务尚未到期（剩 ${st.remainingSeconds} 秒），可传 force=true 或改用召回"
            }
            val r = PetResult.write { apis.story.settle(sid) }
            if (r.ok) {
                var outcome = r.getOrNull()?.takeIf { !it.empty }
                if (outcome == null && cfg.settleViewOn) {
                    outcome = PetResult.read { apis.story.settlementOutcome(sid, nowMs) }.getOrNull()?.takeIf { !it.empty }
                }
                val matchedPending = state.pending?.takeIf { it.storyId == sid }
                if (matchedPending != null && state.isMine(sid)) {
                    val minutes = ((matchedPending.durationSec + 59) / 60).toInt().coerceAtLeast(0)
                    val (counted, _) = state.countTaskOnce(sid, matchedPending.kind, minutes)
                    state = counted
                }
                if (outcome != null) {
                    state = story.recordOutcome(state, outcome)
                    val rewardMap = outcome.rewards.filter { it.amount != 0L }.associate { it.name to it.amount }
                    if (rewardMap.isNotEmpty()) state = state.attachLedgerRewards(sid, rewardMap)
                }
                val keepPending = state.pending?.takeIf { it.storyId != sid }
                store.saveState(
                    uin,
                    state.markSettled(sid).copy(
                        pending = keepPending,
                        recallNotifiedStoryId = if (state.recallNotifiedStoryId == sid) "" else state.recallNotifiedStoryId,
                        lastTaskEndAtMs = nowMs,
                    ),
                )
                true to "结算成功：${outcome?.let { story.describeOutcome(it) } ?: r.describe()}"
            } else {
                false to "结算未成功：${r.describe()}"
            }
        }

    private fun runOnceLocked(uin: String, trigger: String): PetCycleOutcome {
        val startedAt = clock()
        val ioBefore = PetIoStats.snap()
        val perfBefore = PetPerfStats.snap()
        val cfg = store.loadConfig(uin)
        if (!cfg.enabled && trigger != "manual") {
            return PetCycleOutcome(uin, ok = true, skipped = true, detail = "宠物托管未开启（配置 enabled=false）", durationMs = 0)
        }
        val today = Instant.ofEpochMilli(startedAt).atZone(zone).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
        var state = store.loadState(uin).rolledTo(today, startedAt, buildReport = cfg.dailyReportOn)
        val initialAlertKeys = state.alerts.map { "${it.id}|${it.incident}" }.toSet()
        val actions = ArrayList<String>()
        var fatal: Throwable? = null
        var nextWake = startedAt + cfg.idleRecheckSeconds * 1000L

        if (state.pausedUntilMs > startedAt) {
            val text = "已暂停到 ${env.clockText(state.pausedUntilMs)}${if (state.pauseReason.isBlank()) "" else "（${state.pauseReason}）"}"
            return saveIdleCycle(uin, trigger, today, state.copy(lastCycleAtMs = startedAt, lastAction = text, nextWakeAtMs = state.pausedUntilMs), text, state.pausedUntilMs)
        }

        if (cfg.nightPauseEnabled) {
            val arm = PetPauseGate.armMs(startedAt, zone, cfg.nightStartMin, cfg.nightEndMin)
            if (arm != null) {
                val text = "夜间暂停中（${env.clockText(startedAt)}，${cfg.nightStartMin / 60}:${"%02d".format(cfg.nightStartMin % 60)}–${cfg.nightEndMin / 60}:${"%02d".format(cfg.nightEndMin % 60)} 不发包）"
                return saveIdleCycle(uin, trigger, today, state.copy(lastCycleAtMs = startedAt, lastAction = text, nextWakeAtMs = startedAt + arm), text, startedAt + arm)
            }
        }

        try {
            val apis = runtime.apis(uin)
            apis.session.adoptPetId(state.petId, state.petName)

            val profile = apis.session.loadProfile()
                ?: throw PetGateway.PetNotReady("服务器未返回本人宠物资料（账号可能未开通 QQ 宠物）")
            if (profile.petId != state.petId || profile.petName != state.petName) {
                state = state.copy(petId = profile.petId, petName = profile.petName)
            }

            val values = PetResult.read { apis.profile.values(withGold = true) }
                .getOrNull() ?: throw PetGateway.PetNotReady("读取宠物面板失败")
            state = env.observeValues(state, values, startedAt).copy(lastError = "", consecutiveFailures = 0)
            state = env.refreshProfileDetails(apis, cfg, state, startedAt)
            state = social.refreshFriendRosterIfDue(apis, cfg, state, startedAt, actions)

            // 1) STORY / RECALL / SETTLE（对齐 AutoRunner.tickInner 阶段顺序）
            state = story.handleStory(apis, cfg, state, startedAt, actions)

            if (PetPayMonitor.overallTired(state.fatigueMinutes, cfg.payTiredMinutes)) {
                state = state.withAlert(
                    id = "pay_tired",
                    text = "今日学工已满 ${state.fatigueMinutes / 60}h${state.fatigueMinutes % 60}m，收益已进入疲劳档",
                    nowMs = startedAt,
                    level = "info",
                )
            }

            if (state.pending != null) {
                // 2a) BUSY：长任务中途每 30 分钟重判降效 + 每日白捡/杂事 + 顺带 1/3 概率打 PK（不进照料与派活）
                state = scheduleResolver.recheckPayIfDue(apis, cfg, state, startedAt)
                state = care.runDailyClaims(apis, cfg, state, startedAt, actions)
                state = social.bypassPk(apis, cfg, state, startedAt, actions)
            } else {
                // 2b) IDLE：对账 → 照料（失败立刻中止并 30s 后重试）→ 杂事 → 喂食 Ban 冷却闸 → 决策/PK
                state = story.syncHistoryIfStale(apis, state, startedAt, actions)
                val (afterCare, careRetry30s) = care.runCareWithRetry(apis, cfg, state, startedAt, actions)
                state = afterCare
                state = care.runDailyClaims(apis, cfg, state, startedAt, actions)
                if (careRetry30s) {
                    state = state.copy(nextWakeAtMs = startedAt + 30_000L)
                } else {
                    val feedTarget = if (cfg.feedFull) 100 else cfg.feedThreshold
                    val banLeftMs = (state.feedBanUntilMs - startedAt).coerceAtLeast(0L)
                    val hungerLow = if (cfg.feedFull) state.values.hunger < feedTarget else state.values.hunger <= cfg.feedThreshold
                    if (cfg.careEnabled && banLeftMs > 0L && hungerLow) {
                        val waitMs = minOf(banLeftMs, 5 * 60_000L).coerceAtLeast(5_000L)
                        actions += "喂食 Ban 冷却中（剩 ${(banLeftMs + 59_999L) / 60_000L} 分钟）且体力不足，暂停派发新任务"
                        state = state.copy(nextWakeAtMs = startedAt + waitMs)
                    } else {
                        state = social.maybePk(apis, cfg, state, startedAt, actions)
                        if (state.pending == null) {
                            state = scheduleResolver.maybeStart(apis, cfg, state, startedAt, actions)
                        }
                    }
                }
            }

            state = social.maybeFriends(apis, cfg, state, startedAt, actions)
            state = social.maybePat(apis, cfg, state, startedAt, actions)
            state = social.maybeFriendCare(apis, cfg, state, startedAt, actions)
            state = social.maybeSpark(apis, cfg, state, startedAt, actions)
            state = social.maybePollHiredNotices(apis, cfg, state, startedAt, actions)

            nextWake = state.nextWakeAtMs.takeIf { it > 0 } ?: (startedAt + cfg.idleRecheckSeconds * 1000L)
            val bagNextAt = care.coinBagNextAtMs(cfg, state)
            if (bagNextAt != null && bagNextAt < nextWake) {
                nextWake = bagNextAt
            }
            if (cfg.sparkTonightOn && !state.sparkTonightChecked) {
                val tonightAt = Instant.ofEpochMilli(startedAt).atZone(zone).toLocalDate()
                    .atStartOfDay(zone).plusMinutes(cfg.sparkTonightAtMin.coerceIn(0, 1439).toLong())
                    .toInstant().toEpochMilli()
                if (tonightAt > startedAt && tonightAt < nextWake) {
                    nextWake = tonightAt
                }
            }
        } catch (e: PetGateway.PetServerError) {
            fatal = e
            state = state.bump("error").copy(lastError = e.message.orEmpty().take(300), consecutiveFailures = state.consecutiveFailures + 1)
            nextWake = startedAt + env.backoffMs(state.consecutiveFailures)
            log(PetRunnerEnv.TAG, "uin=$uin 业务失败 code=${e.code}: ${e.message}")
        } catch (e: PetGateway.PetNotReady) {
            fatal = e
            state = state.bump("error").copy(lastError = e.message.orEmpty().take(300), consecutiveFailures = state.consecutiveFailures + 1)
            val delay = env.netRetryMs(state.consecutiveFailures)
            nextWake = startedAt + delay
            log(PetRunnerEnv.TAG, "uin=$uin 传输未就绪（${delay / 1000}s 后重试）: ${e.message}")
        } catch (e: Throwable) {
            fatal = e
            state = state.bump("error").copy(lastError = "${e.javaClass.simpleName}: ${e.message}".take(300), consecutiveFailures = state.consecutiveFailures + 1)
            val delay = env.netRetryMs(state.consecutiveFailures)
            nextWake = startedAt + delay
            log(PetRunnerEnv.TAG, "uin=$uin 巡检异常（${delay / 1000}s 后重试）: ${e.javaClass.simpleName}: ${e.message}")
        }

        val finishedAt = clock()
        netHealth.recordRound(uin, bad = fatal is PetGateway.PetNotReady, nowMs = finishedAt)
        val meaningful = actions.filterNot { it.startsWith("决策：") }
        state = state.copy(
            lastCycleAtMs = finishedAt,
            nextWakeAtMs = nextWake.coerceAtLeast(finishedAt),
            lastAction = meaningful.lastOrNull()?.take(200) ?: state.lastAction,
        )
        store.saveState(uin, state)
        store.flushState(uin)
        val ioDelta = PetIoStats.snap() - ioBefore
        val perfDelta = PetPerfStats.snap() - perfBefore
        val perfTag = buildString {
            append("[io=R")
            append(ioDelta.readOk + ioDelta.readFail)
            append("/W")
            append(ioDelta.writeOk + ioDelta.writeEmpty + ioDelta.writeTimeout)
            if (perfDelta.dpCacheHits > 0L || perfDelta.dpCacheMisses > 0L) {
                append(" dp=")
                append(perfDelta.dpSolveMs)
                append("ms(")
                append(perfDelta.dpCacheHits)
                append("h/")
                append(perfDelta.dpCacheMisses)
                append("m)")
            }
            append(" save=")
            append(perfDelta.stateWrites)
            append("/")
            append(perfDelta.stateWriteMs)
            append("ms]")
        }
        val webhookTarget = when {
            cfg.notifyWebhookEnabled && cfg.notifyWebhookUrl.isNotBlank() -> cfg.notifyWebhookUrl
            else -> PetWebhookNotifier.globalWebhookUrl()
        }
        if (webhookTarget.isNotBlank()) {
            state.alerts
                .filter { "${it.id}|${it.incident}" !in initialAlertKeys }
                .forEach { alert -> notifier(webhookTarget, alert.text) }
        }
        val detail = buildString {
            append(if (fatal == null) "ok" else "failed: ${fatal.message?.take(120)}")
            if (actions.isNotEmpty()) append(" | ").append(actions.joinToString(" → ").take(360))
            append(" ")
            append(perfTag)
        }
        if (fatal != null || actions.isNotEmpty() || trigger != "schedule") {
            store.recordRun(
                uin = uin,
                taskKey = PetLedgerStore.TASK_KEY_CYCLE,
                ok = fatal == null,
                pending = state.pending != null,
                detail = "[$trigger] $detail",
                durationMs = finishedAt - startedAt,
                day = today,
            )
        }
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

    private fun saveIdleCycle(
        uin: String,
        trigger: String,
        today: String,
        state: PetAccountState,
        text: String,
        wakeAt: Long,
    ): PetCycleOutcome {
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
            nextWakeAtMs = wakeAt,
            pendingStoryId = state.pending?.storyId.orEmpty(),
            durationMs = 0,
        )
    }
}
