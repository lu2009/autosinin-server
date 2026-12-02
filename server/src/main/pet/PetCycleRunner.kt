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

    override fun runOnce(uin: String, trigger: String): PetCycleOutcome =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { runOnceLocked(uin, trigger) }

    fun refreshCatalogNow(uin: String): PetCatalogSnapshot? = scheduleResolver.refreshCatalogNow(uin)

    fun friendRosterNow(uin: String, forceRefresh: Boolean = false): List<PetFriendRef> =
        social.friendRosterNow(uin, forceRefresh)

    fun pokeSparkBatchNow(uin: String, targets: List<String>): Int = social.pokeSparkBatchNow(uin, targets)

    fun pokeSparkNow(uin: String, target: String): Boolean = social.pokeSparkNow(uin, target)

    fun recallNow(uin: String): Boolean =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { story.recallNow(uin) }

    fun pkNow(uin: String): Pair<Boolean, String> =
        uinLocks.computeIfAbsent(uin) { ReentrantLock() }.withLock { social.pkNow(uin) }

    private fun runOnceLocked(uin: String, trigger: String): PetCycleOutcome {
        val startedAt = clock()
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
            return saveIdleCycle(uin, trigger, today, state.copy(lastAction = text, nextWakeAtMs = state.pausedUntilMs), text, state.pausedUntilMs)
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
            state = env.observeValues(state, values, startedAt)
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
            nextWake = startedAt + env.backoffMs(state.consecutiveFailures)
            log(PetRunnerEnv.TAG, "uin=$uin 传输未就绪: ${e.message}")
        } catch (e: Throwable) {
            fatal = e
            state = state.bump("error").copy(lastError = "${e.javaClass.simpleName}: ${e.message}".take(300), consecutiveFailures = state.consecutiveFailures + 1)
            nextWake = startedAt + env.backoffMs(state.consecutiveFailures)
            log(PetRunnerEnv.TAG, "uin=$uin 巡检异常: ${e.javaClass.simpleName}: ${e.message}")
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
