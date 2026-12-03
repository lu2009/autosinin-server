package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.TaskRunRecord
import io.github.luna.autosinin.server.core.TaskState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 宠物状态/配置持久化（替代原项目 SharedPreferences + PrefsXml + 文件锁）。
 *
 * 键位（全部落在 AccountLedger 的 kv_state，天然按 uin 分片）：
 *  - `pet.config.<uin>`：策略 JSON（[PetPolicyConfig]）；
 *  - `pet.state.<uin>`：当日状态 + 长期身份（[PetAccountState]，跨天由 `day` 字段滚动）；
 *  - 任务流水仍走 `task_runs`，taskKey 形如 `pet_cycle` / `pet_claim` / `pet_friend`。
 *
 * 性能优化：
 *  - 写入去重：新值与已持久化快照一致时跳过 JSON 序列化与 SQLite 写入；
 *  - 周期合批：[withStateBatch] 内多次 [saveState] 仅更新内存缓存，退出时统一落盘 1 次；
 *  - 版本号：[stateVersion]/[configVersion] 仅在实质变更时递增，供前端/接口做条件缓存。
 */
/**
 * 历史结算广告断点状态（独立于 [PetAccountState]，落在 `pet.adsweep.<uin>`）：
 *  - 避免后台长耗时扫描/补领与周期巡检 [PetCycleRunner] 发生写丢失竞态；
 *  - 避免 1500+2000 条 storyId 拖慢每次日常巡检的 JSON 序列化与 SQLite 落盘。
 */
@Serializable
data class PetAdSweepState(
    val doneIds: List<String> = emptyList(),
    val pendingIds: List<String> = emptyList(),
    val cursorMs: Long = 0L,
    val scanDone: Boolean = false,
) {
    fun compacted(): PetAdSweepState {
        if (doneIds.size <= PetAccountState.MAX_AD_SWEEP_DONE &&
            pendingIds.size <= PetAccountState.MAX_AD_SWEEP_PENDING
        ) return this
        return copy(
            doneIds = doneIds.takeLast(PetAccountState.MAX_AD_SWEEP_DONE),
            pendingIds = pendingIds.take(PetAccountState.MAX_AD_SWEEP_PENDING),
        )
    }
}

class PetLedgerStore(
    private val ledger: AccountLedger,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    },
) {

    fun configKey(uin: String): String = "pet.config.$uin"

    fun stateKey(uin: String): String = "pet.state.$uin"

    fun adSweepKey(uin: String): String = "pet.adsweep.$uin"

    private val configCache = ConcurrentHashMap<String, PetPolicyConfig>()
    private val persistedConfig = ConcurrentHashMap<String, PetPolicyConfig>()
    private val stateCache = ConcurrentHashMap<String, PetAccountState>()
    private val persistedState = ConcurrentHashMap<String, PetAccountState>()
    private val adSweepCache = ConcurrentHashMap<String, PetAdSweepState>()
    private val persistedAdSweep = ConcurrentHashMap<String, PetAdSweepState>()
    private val batchDepth = ConcurrentHashMap<String, AtomicInteger>()
    private val configVersions = ConcurrentHashMap<String, Long>()
    private val stateVersions = ConcurrentHashMap<String, Long>()

    data class CacheStats(
        val configCacheSize: Int,
        val stateCacheSize: Int,
        val adSweepCacheSize: Int,
    )

    fun cacheStats(): CacheStats = CacheStats(
        configCacheSize = configCache.size,
        stateCacheSize = stateCache.size,
        adSweepCacheSize = adSweepCache.size,
    )

    fun configVersion(uin: String): Long = configVersions[uin] ?: 0L

    fun stateVersion(uin: String): Long = stateVersions[uin] ?: 0L

    fun loadConfig(uin: String): PetPolicyConfig = configCache.computeIfAbsent(uin) {
        val raw = ledger.getState(configKey(uin)) ?: return@computeIfAbsent PetPolicyConfig()
        val decoded = runCatching { json.decodeFromString(PetPolicyConfig.serializer(), raw) }
            .onFailure { ServerLog.w(TAG, "uin=$uin 宠物配置解析失败，回退默认：${it.message}") }
            .getOrDefault(PetPolicyConfig())
            .sanitized()
        persistedConfig[uin] = decoded
        decoded
    }

    fun saveConfig(uin: String, config: PetPolicyConfig) {
        val clean = config.sanitized()
        val prev = configCache.put(uin, clean)
        if (prev != clean) {
            configVersions.compute(uin) { _, v -> (v ?: 0L) + 1L }
        }
        if (persistedConfig[uin] == clean) return
        ledger.setState(configKey(uin), json.encodeToString(PetPolicyConfig.serializer(), clean))
        persistedConfig[uin] = clean
    }

    fun loadState(uin: String): PetAccountState = stateCache.computeIfAbsent(uin) {
        val raw = ledger.getState(stateKey(uin)) ?: return@computeIfAbsent PetAccountState()
        val decoded = runCatching { json.decodeFromString(PetAccountState.serializer(), raw) }
            .onFailure { ServerLog.w(TAG, "uin=$uin 宠物状态解析失败，重置：${it.message}") }
            .getOrDefault(PetAccountState())
            .migrated()
            .compacted()
        persistedState[uin] = decoded
        decoded
    }

    fun saveState(uin: String, state: PetAccountState) {
        val clean = state.compacted()
        val prev = stateCache.put(uin, clean)
        if (prev != clean) {
            stateVersions.compute(uin) { _, v -> (v ?: 0L) + 1L }
        }
        if ((batchDepth[uin]?.get() ?: 0) > 0) return
        flushState(uin)
    }

    /**
     * 按 uin 合并本批次内的多次 [saveState]，仅在退出最外层批次时落盘一次 SQLite。
     * 期间 [loadState] 始终读取最新内存状态，且抛异常也会在 finally 中刷盘防丢状态。
     */
    fun <T> withStateBatch(uin: String, block: () -> T): T {
        val depth = batchDepth.computeIfAbsent(uin) { AtomicInteger(0) }
        depth.incrementAndGet()
        return try {
            block()
        } finally {
            if (depth.decrementAndGet() <= 0) {
                batchDepth.remove(uin, depth)
                flushState(uin)
            }
        }
    }

    /** 将 [uin] 当前内存态刷盘（若与上次落盘态一致则跳过）。 */
    fun flushState(uin: String) {
        val latest = stateCache[uin] ?: return
        if (persistedState[uin] == latest) return
        val t0 = System.nanoTime()
        ledger.setState(stateKey(uin), json.encodeToString(PetAccountState.serializer(), latest))
        persistedState[uin] = latest
        PetPerfStats.recordStateWrite((System.nanoTime() - t0) / 1_000_000L)
    }

    /**
     * 读取独立存储的历史广告断点；若新键尚不存在，自动从旧版 [PetAccountState] 迁移一次。
     */
    fun loadAdSweepState(uin: String): PetAdSweepState = adSweepCache.computeIfAbsent(uin) {
        val raw = ledger.getState(adSweepKey(uin))
        if (!raw.isNullOrBlank()) {
            val decoded = runCatching { json.decodeFromString(PetAdSweepState.serializer(), raw) }
                .onFailure { ServerLog.w(TAG, "uin=$uin 历史广告断点解析失败，重置：${it.message}") }
                .getOrDefault(PetAdSweepState())
                .compacted()
            persistedAdSweep[uin] = decoded
            return@computeIfAbsent decoded
        }
        val legacy = loadState(uin)
        if (legacy.adSweepDoneIds.isNotEmpty() ||
            legacy.adSweepPendingIds.isNotEmpty() ||
            legacy.adSweepCursorMs > 0L ||
            legacy.adSweepScanDone
        ) {
            val migrated = PetAdSweepState(
                doneIds = legacy.adSweepDoneIds,
                pendingIds = legacy.adSweepPendingIds,
                cursorMs = legacy.adSweepCursorMs,
                scanDone = legacy.adSweepScanDone,
            ).compacted()
            ledger.setState(adSweepKey(uin), json.encodeToString(PetAdSweepState.serializer(), migrated))
            persistedAdSweep[uin] = migrated
            return@computeIfAbsent migrated
        }
        PetAdSweepState()
    }

    fun saveAdSweepState(uin: String, state: PetAdSweepState) {
        val clean = state.compacted()
        adSweepCache[uin] = clean
        if (persistedAdSweep[uin] == clean) return
        ledger.setState(adSweepKey(uin), json.encodeToString(PetAdSweepState.serializer(), clean))
        persistedAdSweep[uin] = clean
    }

    /** 账号删除时清理该 uin 的全部内存缓存。 */
    fun evict(uin: String) {
        configCache.remove(uin)
        persistedConfig.remove(uin)
        stateCache.remove(uin)
        persistedState.remove(uin)
        adSweepCache.remove(uin)
        persistedAdSweep.remove(uin)
        batchDepth.remove(uin)
        configVersions.remove(uin)
        stateVersions.remove(uin)
    }

    /** 记一条宠物执行流水（控制台「活动与日志」直接可见）。 */
    fun recordRun(
        uin: String,
        taskKey: String,
        ok: Boolean,
        pending: Boolean,
        detail: String,
        durationMs: Long,
        day: String = AccountLedger.todayKey(),
    ) {
        ledger.appendRun(
            TaskRunRecord(
                uin = uin,
                day = day,
                taskKey = taskKey,
                ok = ok,
                pending = pending,
                detail = detail.take(600),
                durationMs = durationMs,
            ),
        )
    }

    /** 把宠物的当日进度写进每日账本（控制台任务列表可见；不进入 TaskEngine 默认任务）。 */
    fun recordDayState(
        uin: String,
        key: String,
        state: TaskState,
        detail: String,
        day: String = AccountLedger.todayKey(),
    ) {
        ledger.recordTaskState(uin, day, key, state, detail.take(400), incrementAttempt = false)
    }

    companion object {
        private const val TAG = "PET_LEDGER"
        const val TASK_KEY_CYCLE = "pet_cycle"
        const val TASK_KEY_DAILY = "qq_pet_daily"
    }
}
