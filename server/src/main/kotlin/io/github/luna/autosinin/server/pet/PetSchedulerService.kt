package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ServerLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class PetSchedulerStatus(
    val enabled: Boolean,
    val running: Boolean,
    val lastTickAtMs: Long,
    val lastCycleUin: String,
    val lastCycleAtMs: Long,
    val lastCycleDetail: String,
    val accountsInFlight: Int,
)

/**
 * 宠物独立节拍器（对应原项目 `AlarmScheduler + TickDriver + AutoRunner.tick` 的服务端版本）。
 *
 * 双轨模式：
 *  - **严格服从每日在线窗口**：窗外不发包、不拉起连接（建连由 TaskScheduler 负责）；
 *  - 窗口内且长连接就绪（[isOnline]）时，按 [PetAccountState.nextWakeAtMs] 到点跑一轮；
 *  - 出窗前 [PetPolicyConfig.windowWrapUpMinutes] 分钟做一次收尾（照顾/召回），避免离线期间饿病。
 *
 * 每账号串行：同一 uin 同时最多一轮（[inFlight]），不同账号可并发。
 */
class PetSchedulerService(
    private val ledger: AccountLedger,
    private val store: PetLedgerStore,
    private val executor: PetCycleExecutor,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val enabled: Boolean = true,
    private val tickMs: Long = 30_000L,
    private val windowActive: (String, Long) -> Boolean = { _, _ -> true },
    private val windowEndAt: (String, Long) -> Long = { _, _ -> 0L },
    private val isOnline: (String) -> Boolean = { true },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = { ServerLog.i(TAG, it) },
) {
    private val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val lastCycleAt = AtomicLong(0)
    private val lastTickAt = AtomicLong(0)
    @Volatile private var lastCycleUin: String = ""
    @Volatile private var lastCycleDetail: String = "idle"
    @Volatile private var running = false
    private var loopJob: Job? = null

    fun start() {
        if (!enabled) {
            log("宠物调度器未启用")
            return
        }
        loopJob?.cancel()
        running = true
        loopJob = scope.launch {
            log("宠物调度器启动 tick=${tickMs}ms")
            while (isActive) {
                runCatching { tick() }.onFailure { log("tick 失败：${it.javaClass.simpleName}: ${it.message}") }
                delay(tickMs)
            }
        }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
        running = false
    }

    fun isRunning(): Boolean = running

    fun inFlightCount(): Int = inFlight.size

    /**
     * 一轮调度检查。[async]=false 时同步跑完（测试/手动用）；生产循环用 async=true。
     */
    fun tick(async: Boolean = true, nowMs: Long = clock()) {
        lastTickAt.set(nowMs)
        if (!enabled) return
        for (account in ledger.listAccounts(onlyEnabled = true)) {
            val uin = account.uin
            val cfg = store.loadConfig(uin)
            if (!cfg.enabled) continue
            if (!windowActive(uin, nowMs)) continue
            if (!isOnline(uin)) continue

            val state = store.loadState(uin)
            val endAt = windowEndAt(uin, nowMs)
            val today = AccountLedger.todayKey()

            // 出窗收尾：每天一次。
            if (endAt > nowMs && cfg.windowWrapUpMinutes > 0 &&
                nowMs >= endAt - cfg.windowWrapUpMinutes * 60_000L &&
                state.windowWrappedDay != today
            ) {
                store.saveState(uin, state.copy(windowWrappedDay = today))
                execute(uin, "window_wrap_up", async)
                continue
            }

            val due = state.nextWakeAtMs <= nowMs || state.lastCycleAtMs <= 0L
            if (due) execute(uin, "schedule", async)
        }
    }

    /** 手动触发（控制台 / API）；返回 false 表示该账号已有一轮在跑。 */
    fun trigger(uin: String, trigger: String = "manual", async: Boolean = true): Boolean =
        execute(uin, trigger, async)

    fun shouldRunNow(uin: String, nowMs: Long = clock()): Boolean {
        if (!enabled) return false
        val cfg = store.loadConfig(uin)
        if (!cfg.enabled) return false
        if (!windowActive(uin, nowMs)) return false
        if (!isOnline(uin)) return false
        val state = store.loadState(uin)
        return state.nextWakeAtMs <= nowMs || state.lastCycleAtMs <= 0L
    }

    private fun execute(uin: String, trigger: String, async: Boolean): Boolean {
        if (!inFlight.add(uin)) {
            log("uin=$uin 已有一轮宠物巡检在跑，跳过 $trigger")
            return false
        }
        val block = {
            try {
                val result = executor.runOnce(uin, trigger)
                lastCycleAt.set(clock())
                lastCycleUin = uin
                lastCycleDetail = "[$trigger] ok=${result.ok} ${result.detail}".take(300)
                if (result.actions.isNotEmpty()) {
                    log("uin=$uin $trigger → ${result.actions.joinToString(" → ").take(500)}")
                }
            } catch (e: Throwable) {
                lastCycleAt.set(clock())
                lastCycleUin = uin
                lastCycleDetail = "[$trigger] exception ${e.javaClass.simpleName}: ${e.message}"
                log("uin=$uin $trigger 异常：${e.javaClass.simpleName}: ${e.message}")
            } finally {
                inFlight.remove(uin)
            }
        }
        if (async) {
            scope.launch { block() }
        } else {
            block()
        }
        return true
    }

    fun status(): PetSchedulerStatus = PetSchedulerStatus(
        enabled = enabled,
        running = running,
        lastTickAtMs = lastTickAt.get(),
        lastCycleUin = lastCycleUin,
        lastCycleAtMs = lastCycleAt.get(),
        lastCycleDetail = lastCycleDetail,
        accountsInFlight = inFlight.size,
    )

    companion object {
        private const val TAG = "PET_SCHED"
    }
}
