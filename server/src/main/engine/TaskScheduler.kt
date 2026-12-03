package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.PresenceMode
import io.github.luna.autosinin.server.core.PresenceStore
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
data class SchedulerStatus(
    val enabled: Boolean,
    val running: Boolean,
    val windowStart: String,
    val windowEnd: String,
    val lastRunAt: Long,
    val nextRunAt: Long,
    val lastSummary: String,
)

@Serializable
data class WindowStatus(
    val day: String,
    val stage: String,
    val window: String,
    val startAtMs: Long,
    val endAtMs: Long,
    val runAtMs: Long,
    val online: Boolean,
)

/**
 * 每账号每天一段随机在线窗口的调度器：
 *  - 每 30s tick 一次；
 *  - 进窗建连、到 runAt 跑当天任务（每天一次）、在线期间定期 reconcilePending；
 *  - 出窗彻底断开长连接。
 */
class TaskScheduler(
    private val ledger: AccountLedger,
    private val engine: TaskEngine,
    private val planner: DailyWindowPlanner = DailyWindowPlanner(ledger),
    windowStart: String = DEFAULT_START,
    windowEnd: String = DEFAULT_END,
    private val enabled: Boolean = true,
    /** 关掉「每天只在线 6 小时」的窗口生命周期（建连/断开）；任务仍按计划每天跑一次。 */
    private val windowEnabled: Boolean = true,
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai"),
    private val connectUin: (String) -> Boolean = { true },
    private val disconnectUin: (String, String) -> Unit = { _, _ -> },
    private val isOnlineUin: (String) -> Boolean = { true },
    private val runTasks: (String) -> List<TaskExecutionResult> = { engine.runAccount(it) },
    private val reconcile: (String) -> List<TaskExecutionResult> = { engine.reconcilePending(it) },
    private val maxConcurrentAccounts: Int = DEFAULT_MAX_CONCURRENT_ACCOUNTS,
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val running = AtomicBoolean(false)
    private val inFlightAccounts: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val lastReconcileAt = ConcurrentHashMap<String, Long>()
    private val lastConnectAttemptAt = ConcurrentHashMap<String, Long>()
    private val presence = PresenceStore(ledger)
    private var loopJob: Job? = null

    @Volatile
    private var lastPruneDay: String = ""

    @Volatile
    private var startText: String = windowStart

    @Volatile
    private var endText: String = windowEnd

    @Volatile
    private var startMinute: Int = parseMinute(windowStart, DEFAULT_START_MINUTE)

    @Volatile
    private var endMinute: Int = parseMinute(windowEnd, DEFAULT_END_MINUTE)

    @Volatile
    private var lastRunAt: Long = ledger.getState(STATE_LAST_RUN_AT)?.toLongOrNull() ?: 0L

    @Volatile
    private var nextRunAt: Long = 0L

    @Volatile
    private var lastSummary: String = "idle"

    fun start() {
        if (!enabled) return
        loopJob?.cancel()
        loopJob = scope.launch {
            ServerLog.i(TAG, "scheduler started window=$startText-$endText tick=30s")
            while (isActive) {
                runCatching { safeTick(async = true) }.onFailure {
                    ServerLog.w(TAG, "tick failed: ${it.javaClass.simpleName}: ${it.message}")
                }
                delay(TICK_MS)
            }
        }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
    }

    fun isRunning(): Boolean = running.get() || inFlightAccounts.isNotEmpty()

    fun evictAccount(uin: String) {
        lastReconcileAt.remove(uin)
        lastConnectAttemptAt.remove(uin)
        inFlightAccounts.remove(uin)
        planner.evict(uin)
    }

    fun setSchedule(windowStart: String?, windowEnd: String?): SchedulerStatus {
        windowStart?.takeIf { it.isNotBlank() }?.let {
            startText = it
            startMinute = parseMinute(it, startMinute)
        }
        windowEnd?.takeIf { it.isNotBlank() }?.let {
            endText = it
            endMinute = parseMinute(it, endMinute)
        }
        if (endMinute <= startMinute) endMinute = (startMinute + 60).coerceAtMost(1440)
        // 改范围后当天计划作废，下次 tick 按新范围重算
        ledger.listAccounts().forEach { planner.clearPlan(it.uin) }
        if (enabled) start()
        ServerLog.i(TAG, "scheduler reconfigured candidate start range=$startText-$endText")
        return status()
    }

    fun triggerNow(force: Boolean = false): List<TaskExecutionResult> {
        if (!running.compareAndSet(false, true)) return emptyList()
        return try {
            val results = engine.runAllEnabled(force = force)
            lastRunAt = System.currentTimeMillis()
            runCatching { ledger.setState(STATE_LAST_RUN_AT, lastRunAt.toString()) }
            val okCount = results.count { it.ok }
            lastSummary = "total=${results.size} ok=$okCount fail=${results.size - okCount}"
            ServerLog.i(TAG, "manual sweep $lastSummary")
            results
        } finally {
            running.set(false)
        }
    }

    /**
     * 当前生效的窗口：先看今天，若今天还没开始但昨天的窗口还没结束（跨午夜），继续用昨天的计划。
     */
    internal fun activePlan(uin: String, nowMs: Long = System.currentTimeMillis()): DailyWindowPlan {
        val today = LocalDate.ofInstant(Instant.ofEpochMilli(nowMs), zone)
        val todayPlan = planner.planFor(uin, today, startRangeMinute = startMinute, endRangeMinute = endMinute)
        if (nowMs < todayPlan.startAtMs) {
            val yesterdayPlan = planner.planFor(
                uin,
                today.minusDays(1),
                startRangeMinute = startMinute,
                endRangeMinute = endMinute,
            )
            if (nowMs >= yesterdayPlan.startAtMs && nowMs < yesterdayPlan.endAtMs) return yesterdayPlan
        }
        return todayPlan
    }

    /** 一轮窗口/任务检查；测试可直接传时间（默认同步），生产循环以 async=true 按账号异步派发。 */
    fun safeTick(nowMs: Long = System.currentTimeMillis(), async: Boolean = false) {
        maybePruneHistory(nowMs)
        for (acc in ledger.listAccounts(onlyEnabled = true)) {
            val plan = activePlan(acc.uin, nowMs)
            val inWindow = plan.isOnlineWindow(nowMs)
            val online = isOnlineUin(acc.uin)
            val mode = presence.modeOf(acc.uin)

            // 手动下线：不自动建连；若仍在线则主动断开
            if (mode == PresenceMode.MANUAL_OFFLINE) {
                if (online) {
                    ServerLog.i(TAG, "uin=${acc.uin} 手动下线中，断开长连接")
                    runCatching { disconnectUin(acc.uin, "manual_offline") }
                    lastReconcileAt.remove(acc.uin)
                    lastConnectAttemptAt.remove(acc.uin)
                }
                continue
            }

            // 手动上线：窗外也保持在线；AUTO 时窗内才在线（窗口开关关闭则保持在线）
            val wantOnline = when (mode) {
                PresenceMode.MANUAL_ONLINE -> true
                else -> if (windowEnabled) inWindow else true
            }

            if (wantOnline && !online) {
                // 建连失败（例如 a1 失效）时不要每 30s 重试，退避到 5 分钟
                val lastAttempt = lastConnectAttemptAt[acc.uin] ?: 0L
                if (nowMs - lastAttempt >= CONNECT_RETRY_MS) {
                    lastConnectAttemptAt[acc.uin] = nowMs
                    dispatchAccountWork(acc.uin, async) {
                        ServerLog.i(TAG, "uin=${acc.uin} 进入在线窗口 ${planner.formatWindow(plan)}，拉起连接")
                        runCatching { connectUin(acc.uin) }
                    }
                }
                if (async) continue
            } else if (!wantOnline && online) {
                ServerLog.i(TAG, "uin=${acc.uin} 离开在线窗口，断开长连接")
                runCatching { disconnectUin(acc.uin, "outside_daily_window") }
                lastReconcileAt.remove(acc.uin)
                lastConnectAttemptAt.remove(acc.uin)
                continue
            }

            // 人工锁定在线只维持连接，不触发窗口自动任务；对账照常
            if (mode != PresenceMode.AUTO) {
                if (isOnlineUin(acc.uin) && nowMs - (lastReconcileAt[acc.uin] ?: 0L) >= RECONCILE_INTERVAL_MS) {
                    lastReconcileAt[acc.uin] = nowMs
                    dispatchAccountWork(acc.uin, async) {
                        runCatching { reconcile(acc.uin) }
                    }
                }
                continue
            }

            if (windowEnabled && !inWindow) continue
            if (!acc.tasksEnabled) continue

            val doneKey = "window.ran.${plan.day}.${acc.uin}"
            val due = if (windowEnabled) plan.shouldRunTasks(nowMs) else nowMs >= plan.runAtMs
            if (due && ledger.getState(doneKey) != "1") {
                if (async) {
                    if (running.get()) continue
                    dispatchAccountWork(acc.uin, async = true) {
                        if (ledger.getState(doneKey) == "1") return@dispatchAccountWork
                        ServerLog.i(TAG, "uin=${acc.uin} 到执行点，开始跑当天任务 window=${planner.formatWindow(plan)}")
                        runTasks(acc.uin)
                        runCatching { reconcile(acc.uin) }
                        ledger.setState(doneKey, "1")
                        lastRunAt = nowMs
                        runCatching { ledger.setState(STATE_LAST_RUN_AT, lastRunAt.toString()) }
                        lastSummary = "uin=${acc.uin} day=${plan.day} done"
                    }
                } else if (running.compareAndSet(false, true)) {
                    try {
                        ServerLog.i(TAG, "uin=${acc.uin} 到执行点，开始跑当天任务 window=${planner.formatWindow(plan)}")
                        runTasks(acc.uin)
                        runCatching { reconcile(acc.uin) }
                        ledger.setState(doneKey, "1")
                        lastRunAt = nowMs
                        runCatching { ledger.setState(STATE_LAST_RUN_AT, lastRunAt.toString()) }
                        lastSummary = "uin=${acc.uin} day=${plan.day} done"
                    } finally {
                        running.set(false)
                    }
                }
            } else if (isOnlineUin(acc.uin) && nowMs - (lastReconcileAt[acc.uin] ?: 0L) >= RECONCILE_INTERVAL_MS) {
                lastReconcileAt[acc.uin] = nowMs
                dispatchAccountWork(acc.uin, async) {
                    runCatching { reconcile(acc.uin) }
                }
            }
        }
    }

    private fun dispatchAccountWork(uin: String, async: Boolean, block: () -> Unit) {
        if (!async) {
            block()
            return
        }
        if (maxConcurrentAccounts > 0 && inFlightAccounts.size >= maxConcurrentAccounts) return
        if (!inFlightAccounts.add(uin)) return
        scope.launch {
            try {
                block()
            } catch (t: Throwable) {
                ServerLog.w(TAG, "uin=$uin 异步调度执行异常: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                inFlightAccounts.remove(uin)
            }
        }
    }

    private fun maybePruneHistory(nowMs: Long) {
        val sqlite = ledger as? SqliteAccountLedger ?: return
        val today = LocalDate.ofInstant(Instant.ofEpochMilli(nowMs), zone)
        val dayStr = today.toString()
        if (lastPruneDay == dayStr) return
        lastPruneDay = dayStr
        runCatching {
            val report = sqlite.pruneOldData(today = today)
            if (report.deletedRuns > 0 || report.deletedLedgerEntries > 0 || report.deletedKvKeys > 0) {
                ServerLog.i(
                    TAG,
                    "SQLite 历史清理完成 runs=${report.deletedRuns} ledger=${report.deletedLedgerEntries} kv=${report.deletedKvKeys}",
                )
            }
        }.onFailure {
            ServerLog.w(TAG, "SQLite 历史清理失败: ${it.message}")
        }
    }

    fun windowStatus(uin: String, nowMs: Long = System.currentTimeMillis()): WindowStatus {
        val windowStatusPlan = activePlan(uin, nowMs)
        val stage = when (presence.modeOf(uin)) {
            PresenceMode.MANUAL_ONLINE -> "MANUAL_ONLINE"
            PresenceMode.MANUAL_OFFLINE -> "MANUAL_OFFLINE"
            PresenceMode.AUTO -> when {
                !windowEnabled -> "WINDOW_OFF"
                !windowStatusPlan.isOnlineWindow(nowMs) -> "OFFLINE_WINDOW"
                nowMs < windowStatusPlan.runAtMs -> "ONLINE_WAITING_RUN"
                else -> "ONLINE_ACTIVE"
            }
        }
        return WindowStatus(
            day = windowStatusPlan.day,
            stage = stage,
            window = planner.formatWindow(windowStatusPlan),
            startAtMs = windowStatusPlan.startAtMs,
            endAtMs = windowStatusPlan.endAtMs,
            runAtMs = windowStatusPlan.runAtMs,
            online = isOnlineUin(uin),
        )
    }

    fun isInsideWindow(uin: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        activePlan(uin, nowMs).isOnlineWindow(nowMs)

    fun status(): SchedulerStatus {
        val now = System.currentTimeMillis()
        val upcoming = ledger.listAccounts(onlyEnabled = true)
            .map { planner.planFor(it.uin, startRangeMinute = startMinute, endRangeMinute = endMinute).runAtMs }
            .filter { it > now }
            .minOrNull() ?: 0L
        nextRunAt = upcoming
        return SchedulerStatus(
            enabled = enabled,
            running = isRunning(),
            windowStart = startText,
            windowEnd = endText,
            lastRunAt = lastRunAt,
            nextRunAt = nextRunAt,
            lastSummary = lastSummary,
        )
    }

    companion object {
        private const val TAG = "SCHEDULER"
        private const val TICK_MS = 30_000L
        private const val RECONCILE_INTERVAL_MS = 10 * 60 * 1000L
        private const val CONNECT_RETRY_MS = 5 * 60 * 1000L
        private const val DEFAULT_MAX_CONCURRENT_ACCOUNTS = 4
        const val STATE_LAST_RUN_AT = "scheduler.last_run_at"
        const val DEFAULT_START = "00:00"
        const val DEFAULT_END = "06:00"
        const val DEFAULT_START_MINUTE = 0
        const val DEFAULT_END_MINUTE = 6 * 60

        private fun parseMinute(text: String, fallback: Int): Int =
            runCatching {
                val t = LocalTime.parse(text.trim())
                t.hour * 60 + t.minute
            }.getOrDefault(fallback)
    }
}
