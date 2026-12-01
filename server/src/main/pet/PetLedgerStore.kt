package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.TaskRunRecord
import io.github.luna.autosinin.server.core.TaskState
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * 宠物状态/配置持久化（替代原项目 SharedPreferences + PrefsXml + 文件锁）。
 *
 * 键位（全部落在 AccountLedger 的 kv_state，天然按 uin 分片）：
 *  - `pet.config.<uin>`：策略 JSON（[PetPolicyConfig]）；
 *  - `pet.state.<uin>`：当日状态 + 长期身份（[PetAccountState]，跨天由 `day` 字段滚动）；
 *  - 任务流水仍走 `task_runs`，taskKey 形如 `pet_cycle` / `pet_claim` / `pet_friend`。
 */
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

    private val configCache = ConcurrentHashMap<String, PetPolicyConfig>()
    private val stateCache = ConcurrentHashMap<String, PetAccountState>()

    fun loadConfig(uin: String): PetPolicyConfig = configCache.computeIfAbsent(uin) {
        val raw = ledger.getState(configKey(uin)) ?: return@computeIfAbsent PetPolicyConfig()
        runCatching { json.decodeFromString(PetPolicyConfig.serializer(), raw) }
            .onFailure { ServerLog.w(TAG, "uin=$uin 宠物配置解析失败，回退默认：${it.message}") }
            .getOrDefault(PetPolicyConfig())
            .sanitized()
    }

    fun saveConfig(uin: String, config: PetPolicyConfig) {
        val clean = config.sanitized()
        configCache[uin] = clean
        ledger.setState(configKey(uin), json.encodeToString(PetPolicyConfig.serializer(), clean))
    }

    fun loadState(uin: String): PetAccountState = stateCache.computeIfAbsent(uin) {
        val raw = ledger.getState(stateKey(uin)) ?: return@computeIfAbsent PetAccountState()
        runCatching { json.decodeFromString(PetAccountState.serializer(), raw) }
            .onFailure { ServerLog.w(TAG, "uin=$uin 宠物状态解析失败，重置：${it.message}") }
            .getOrDefault(PetAccountState())
            .migrated()
    }

    fun saveState(uin: String, state: PetAccountState) {
        stateCache[uin] = state
        ledger.setState(stateKey(uin), json.encodeToString(PetAccountState.serializer(), state))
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
