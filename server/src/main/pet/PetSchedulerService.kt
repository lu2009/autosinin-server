package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ServerLog
import kotlinx.serialization.Serializable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

@Serializable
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
 * 宠物独立节拍器。
 *
 * 双轨模式：
 *  - **严格服从每日在线窗口**：窗外不发包、不拉起连接（建连由 TaskScheduler 负责）；
 *  - 窗口内且长连接就绪（[isOnline]）时，按 [PetAccountState.nextWakeAtMs] 到点跑一轮；
 *  - 出窗前 [PetPolicyConfig.windowWrapUpMinutes] 分钟做一次收尾（照顾/召回），避免离线期间饿病。
 *
 * 每账号串行：同一 uin 同时最多一轮（[inFlight]），不同账号可受控并发（[maxConcurrentCycles]）并错峰拉起。
 */
class PetSchedulerService(
    private val ledger: AccountLedger,
    private val store: PetLedgerStore,
    private val executor: PetCycleExecutor,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val enabled: Boolean = true,
    private val tickMs: Long = 3_000L,
    private val windowActive: (String, Long) -> Boolean = { _, _ -> true },
    private val windowEndAt: (String, Long) -> Long = { _, _ -> 0L },
    private val isOnline: (String) -> Boolean = { true },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = { ServerLog.i(TAG, it) },
    /** 定时巡检最大并发账号数（<=0 表示不限）；手动触发与出窗收尾不受限制。 */
    private val maxConcurrentCycles: Int = 4,
    /** 启用账号列表短缓存时长（毫秒，<=0 禁用），避免每 3 秒 tick 都查一次 SQLite。 */
    private val accountsCacheTtlMs: Long = 10_000L,
    /** 同一拍多个账号同时到期时的错峰步进（毫秒，0 表示不错峰）。 */
    private val staggerStepMs: Long = 350L,
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai"),
) {
    private val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val lastCycleAt = AtomicLong(0)
    private val lastTickAt = AtomicLong(0)
    @Volatile private var lastCycleUin: String = ""
    @Volatile private var lastCycleDetail: String = "idle"
    @Volatile private var running = false
    private var loopJob: Job? = null

    private val accountsCacheLock = Any()
    @Volatile private var cachedAccounts: List<AccountInfo>? = null
    @Volatile private var cachedAccountsAtMs: Long = Long.MIN_VALUE

    fun start() {
        if (!enabled) {
            log("宠物调度器未启用")
            return
        }
        loopJob?.cancel()
        running = true
        loopJob = scope.launch {
            log("宠物调度器启动 tick=${tickMs}ms maxConcurrent=$maxConcurrentCycles")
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

    /** 账号列表变更（新增/删除/启停）时可主动失效短缓存。 */
    fun invalidateAccountsCache() {
        synchronized(accountsCacheLock) {
            cachedAccounts = null
            cachedAccountsAtMs = Long.MIN_VALUE
        }
    }

    private fun enabledAccounts(nowMs: Long): List<AccountInfo> {
        if (accountsCacheTtlMs <= 0L) return ledger.listAccounts(onlyEnabled = true)
        val cached = cachedAccounts
        val cachedAt = cachedAccountsAtMs
        if (cached != null && nowMs >= cachedAt && nowMs - cachedAt < accountsCacheTtlMs) {
            return cached
        }
        synchronized(accountsCacheLock) {
            val again = cachedAccounts
            val againAt = cachedAccountsAtMs
            if (again != null && nowMs >= againAt && nowMs - againAt < accountsCacheTtlMs) {
                return again
            }
            val fresh = ledger.listAccounts(onlyEnabled = true)
            cachedAccounts = fresh
            cachedAccountsAtMs = nowMs
            return fresh
        }
    }

    /**
     * 一轮调度检查。[async]=false 时同步跑完（测试/手动用）；生产循环用 async=true。
     */
    fun tick(async: Boolean = true, nowMs: Long = clock()) {
        lastTickAt.set(nowMs)
        if (!enabled) return
        var dispatchedScheduled = 0
        for (account in enabledAccounts(nowMs)) {
            val uin = account.uin
            val cfg = store.loadConfig(uin)
            if (!cfg.enabled) continue
            if (!windowActive(uin, nowMs)) continue
            if (!isOnline(uin)) continue

            val state = store.loadState(uin)
            val endAt = windowEndAt(uin, nowMs)
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)

            // 出窗收尾：每天一次，优先级高于常规并发上限。
            if (endAt > nowMs && cfg.windowWrapUpMinutes > 0 &&
                nowMs >= endAt - cfg.windowWrapUpMinutes * 60_000L &&
                state.windowWrappedDay != today
            ) {
                if (uin in inFlight) continue
                store.saveState(uin, state.copy(windowWrappedDay = today))
                if (!execute(uin, "window_wrap_up", async)) {
                    store.saveState(uin, state)
                }
                continue
            }

            val due = state.nextWakeAtMs <= nowMs || state.lastCycleAtMs <= 0L
            if (!due) continue

            if (async && maxConcurrentCycles > 0 && inFlight.size >= maxConcurrentCycles) {
                continue
            }
            val staggerMs = if (async && staggerStepMs > 0L) {
                (dispatchedScheduled * staggerStepMs).coerceAtMost(2_500L)
            } else {
                0L
            }
            if (execute(uin, "schedule", async, initialDelayMs = staggerMs)) {
                dispatchedScheduled++
            }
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

    private fun execute(
        uin: String,
        trigger: String,
        async: Boolean,
        initialDelayMs: Long = 0L,
    ): Boolean {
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
            scope.launch {
                if (initialDelayMs > 0L) delay(initialDelayMs)
                block()
            }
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
