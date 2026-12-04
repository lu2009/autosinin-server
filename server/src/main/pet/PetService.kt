package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ServerLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** 控制台/API 用的宠物快照。 */
data class PetOverview(
    val uin: String,
    val nickname: String,
    val config: PetPolicyConfig,
    val state: PetAccountState,
    val todayWork: Int,
    val todayStudy: Int,
    val todayAdventure: Int,
    val todayRewards: Map<String, Long>,
    val online: Boolean,
    val windowStage: String,
    val dailyWindow: String,
    val windowEndAtMs: Long,
    val scheduler: PetSchedulerStatus,
    val netStaleAtMs: Long = 0L,
    val todayMinutes: Map<String, Int> = state.minutesByKind,
    val nowMs: Long = System.currentTimeMillis(),
)

data class PetRunAccepted(val accepted: Boolean, val message: String)

/**
 * 宠物托管控制面：给 REST 路由与调度器共用。
 *  - [overview]：读状态/配置（不触发任何协议包）；
 *  - [runNowAsync]：手动触发一轮；若账号当前离线且提供了建连钩子，会临时建连、跑完再断开；
 *  - [updateConfig]：保存策略。
 */
class PetService(
    private val ledger: AccountLedger,
    private val store: PetLedgerStore,
    private val runner: PetCycleRunner,
    private val scheduler: PetSchedulerService,
    private val connectUin: (String) -> Boolean = { false },
    private val disconnectUin: (String, String) -> Unit = { _, _ -> },
    private val isOnline: (String) -> Boolean = { true },
    private val windowStage: (String) -> Pair<String, String> = { "" to "" },
    private val windowEndAt: (String) -> Long = { 0L },
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = { ServerLog.i(TAG, it) },
) {
    private val manualInFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val adSweepRunning: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val adSweepJobs = ConcurrentHashMap<String, Job>()
    private val adSweepCancel = ConcurrentHashMap<String, AtomicBoolean>()
    private val adSweepProgress = ConcurrentHashMap<String, PetAdSweepProgress>()

    /**
     * 计算轻量级 Overview ETag（不序列化 PetAccountState），用于 GET /api/accounts/{uin}/pet 条件缓存（304）。
     * 刻意排除每 3 秒跳动的 scheduler.lastTickAtMs，确保状态未变时 ETag 稳定。
     */
    fun overviewEtag(uin: String): String? {
        val account = ledger.getAccount(uin) ?: return null
        val (stage, window) = windowStage(uin)
        val sched = scheduler.status()
        val sv = store.stateVersion(uin)
        val cv = store.configVersion(uin)
        val on = if (isOnline(uin)) 1 else 0
        val winEnd = windowEndAt(uin)
        val stale = runner.netStaleAt(uin)
        val nickHash = account.nickname.hashCode()
        val winHash = (stage.hashCode() * 31 + window.hashCode())
        val schedHash = listOf(sched.enabled, sched.running, sched.lastCycleUin, sched.lastCycleAtMs, sched.accountsInFlight).hashCode()
        return "W/\"pet-$uin-s$sv-c$cv-o$on-w$winHash-e$winEnd-n$stale-k$nickHash-d$schedHash\""
    }

    fun overview(uin: String): PetOverview? {
        val account = ledger.getAccount(uin) ?: return null
        val cfg = store.loadConfig(uin)
        val state = store.loadState(uin)
        val (stage, window) = windowStage(uin)
        val nowMs = clock()
        val tally = state.todayTally(nowMs)
        return PetOverview(
            uin = uin,
            nickname = account.nickname,
            config = cfg,
            state = state,
            todayWork = tally.work,
            todayStudy = tally.study,
            todayAdventure = tally.adventure,
            todayRewards = state.normalizedRewards(),
            online = isOnline(uin),
            windowStage = stage,
            dailyWindow = window,
            windowEndAtMs = windowEndAt(uin),
            scheduler = scheduler.status(),
            netStaleAtMs = runner.netStaleAt(uin),
            todayMinutes = tally.minutesByKind(),
            nowMs = nowMs,
        )
    }

    fun updateConfig(uin: String, config: PetPolicyConfig): PetPolicyConfig {
        val sanitized = config.sanitized()
        store.saveConfig(uin, sanitized)
        log("uin=$uin 宠物配置已更新 enabled=${sanitized.enabled} goal=${sanitized.goal} rankMode=${sanitized.rankMode}")
        return sanitized
    }

    /**
     * 部分更新：把请求 JSON 合并到现有配置上再反序列化。前端的开关面板只送变化的字段也不会把别的策略冲掉。
     */
    fun updateConfigJson(uin: String, body: String): PetPolicyConfig {
        val existing = store.loadConfig(uin)
        val base = json.encodeToJsonElement(PetPolicyConfig.serializer(), existing).jsonObject
        val patch = runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse {
            throw IllegalArgumentException("配置 JSON 不合法：${it.message}")
        }
        // schedule 是嵌套对象：只传 {enabled:false} 时不能把 steps 冲掉。
        val mergedMap = base.toMutableMap()
        patch.forEach { (key, value) ->
            val old = mergedMap[key]
            mergedMap[key] = if (key == "schedule" && old is JsonObject && value is JsonObject) {
                JsonObject(old + value)
            } else {
                value
            }
        }
        val decoded = json.decodeFromString(PetPolicyConfig.serializer(), JsonObject(mergedMap).toString())
        return updateConfig(uin, decoded)
    }

    fun schedulerStatus(): PetSchedulerStatus = scheduler.status()

    fun cacheStats(): PetLedgerStore.CacheStats = store.cacheStats()

    fun adSweepActiveCount(): Int = adSweepRunning.size

    /** 手动刷新目录快照；离线/账号不存在返回 null。 */
    fun refreshCatalog(uin: String): PetCatalogSnapshot? {
        if (ledger.getAccount(uin) == null) return null
        if (!isOnline(uin)) return null
        return runner.refreshCatalogNow(uin)
    }

    /** 手动/远程暂停到若干分钟后；minutes<=0 表示恢复。 */
    fun pause(uin: String, minutes: Int, reason: String = ""): Boolean {
        if (ledger.getAccount(uin) == null) return false
        val until = if (minutes <= 0) 0L else clock() + minutes.coerceIn(1, 24 * 60) * 60_000L
        val cleanReason = if (until == 0L) "" else reason.take(60)
        runner.mutateState(uin) { state ->
            state.copy(pausedUntilMs = until, pauseReason = cleanReason)
        }
        return true
    }

    /** 批量保存好友备注/分组。 */
    fun updateFriendMeta(uin: String, items: List<PetFriendRef>): Boolean {
        if (ledger.getAccount(uin) == null) return false
        val now = clock()
        runner.mutateState(uin) { initial ->
            var state = initial
            for (item in items) {
                state = state.withFriendMeta(item.uin, item.remark, item.group, now)
                if (item.nick.isNotBlank() || item.petId.isNotBlank()) {
                    state = state.copy(
                        friendRoster = (state.friendRoster.filterNot { it.uin == item.uin } + item).take(2000),
                        friendRosterAtMs = now,
                    )
                }
            }
            state
        }
        return true
    }

    /** 完整好友池（昵称导入用）；只读。 */
    fun friendRoster(uin: String, forceRefresh: Boolean = false): List<PetFriendRef>? {
        if (ledger.getAccount(uin) == null) return null
        return runner.friendRosterNow(uin, forceRefresh)
    }

    /** 火花按组补踩；返回成功数。 */
    fun pokeSparkBatch(uin: String, targets: List<String>): Int? {
        if (ledger.getAccount(uin) == null) return null
        return runner.pokeSparkBatchNow(uin, targets)
    }

    /** 火花补踩一个人。 */
    fun pokeSpark(uin: String, target: String): Boolean {
        if (ledger.getAccount(uin) == null || target.isBlank()) return false
        return runner.pokeSparkNow(uin, target)
    }

    /** 手动立即召回当前进行中任务。 */
    fun recallNow(uin: String): Boolean {
        if (ledger.getAccount(uin) == null || !isOnline(uin)) return false
        return runner.recallNow(uin)
    }

    /** 手动打一场 PK。 */
    fun pkNow(uin: String): Pair<Boolean, String> {
        if (ledger.getAccount(uin) == null) return false to "账号不存在"
        if (!isOnline(uin)) return false to "账号离线"
        return runner.pkNow(uin)
    }

    /** 只读决策预演（dry-run，不发写包）。 */
    fun dryRunPlan(uin: String): PetDryRunResult? {
        if (ledger.getAccount(uin) == null || !isOnline(uin)) return null
        return runner.dryRunPlan(uin)
    }

    /** 手动照料一次。 */
    fun careNow(uin: String): Pair<Boolean, String> {
        if (ledger.getAccount(uin) == null) return false to "账号不存在"
        if (!isOnline(uin)) return false to "账号离线"
        return runner.careNow(uin)
    }

    /** 清除照料连拒计数与 Ban 冷却。 */
    fun resetCareBlock(uin: String): Boolean {
        if (ledger.getAccount(uin) == null) return false
        return runner.resetCareBlock(uin)
    }

    /** 重置排班游标与轮次归零。 */
    fun resetSchedule(uin: String): Boolean {
        if (ledger.getAccount(uin) == null) return false
        return runner.resetSchedule(uin)
    }

    /** 取消当前雇佣好友。 */
    fun cancelHireNow(uin: String, friendPetId: String = ""): Pair<Boolean, String> {
        if (ledger.getAccount(uin) == null) return false to "账号不存在"
        if (!isOnline(uin)) return false to "账号离线"
        return runner.cancelHireNow(uin, friendPetId)
    }

    /** 手动结算当前任务。 */
    fun settleNow(uin: String, force: Boolean = false): Pair<Boolean, String> {
        if (ledger.getAccount(uin) == null) return false to "账号不存在"
        if (!isOnline(uin)) return false to "账号离线"
        return runner.settleNow(uin, force)
    }

    /** 立即刷新火花列表。 */
    fun refreshSparksNow(uin: String): List<PetSparkSnapshot>? {
        if (ledger.getAccount(uin) == null || !isOnline(uin)) return null
        return runner.refreshSparksNow(uin)
    }

    /** 手动领取一轮福袋。 */
    fun claimCoinBagsNow(uin: String): Pair<Boolean, String> {
        if (ledger.getAccount(uin) == null) return false to "账号不存在"
        if (!isOnline(uin)) return false to "账号离线"
        return runner.claimCoinBagsNow(uin)
    }

    /** 手动触发信箱一键领取。 */
    fun claimAdGiftNow(uin: String): Pair<Boolean, String> {
        if (ledger.getAccount(uin) == null) return false to "账号不存在"
        if (!isOnline(uin)) return false to "账号当前离线"
        return runner.claimAdGiftNow(uin)
    }

    fun adSweepStatus(uin: String): PetAdSweepProgress =
        adSweepProgress[uin] ?: PetAdSweepProgress()

    fun startAdSweep(uin: String, maxScan: Int? = null, workOnly: Boolean = true): Pair<Boolean, String> {
        if (ledger.getAccount(uin) == null) return false to "账号不存在"
        if (!isOnline(uin)) return false to "账号当前离线"
        if (!adSweepRunning.add(uin)) {
            return false to "该账号已有历史广告补领正在运行"
        }
        val cfg = store.loadConfig(uin)
        val rawLimit = (maxScan ?: cfg.adSweepMax).coerceIn(0, 2000)
        val scanLimit = if (rawLimit == 0) 0 else rawLimit.coerceAtLeast(10)
        val cancelFlag = AtomicBoolean(false)
        adSweepCancel[uin] = cancelFlag
        adSweepProgress[uin] = PetAdSweepProgress(running = true, current = "准备扫描《出门记录》", startedAt = clock())
        val job = scope.launch {
            try {
                val sweeper = PetAdHistorySweeper(
                    store = store,
                    clock = clock,
                    log = { msg -> log(msg) },
                    onProgress = { prog -> adSweepProgress[uin] = prog },
                )
                val out = sweeper.sweep(
                    uin = uin,
                    apis = runner.runtimeApis(uin),
                    maxScan = scanLimit,
                    workOnly = workOnly,
                    cancelled = { cancelFlag.get() },
                )
                log("uin=$uin 历史广告补领结束：${out.describe()}")
            } catch (e: Throwable) {
                val cur = adSweepProgress[uin] ?: PetAdSweepProgress()
                adSweepProgress[uin] = cur.copy(
                    running = false,
                    stop = "异常中止：${e.message ?: e.javaClass.simpleName}",
                    endedAt = clock(),
                )
                log("uin=$uin 历史广告补领异常：${e.javaClass.simpleName}: ${e.message}")
            } finally {
                adSweepJobs.remove(uin)
                adSweepCancel.remove(uin, cancelFlag)
                adSweepRunning.remove(uin)
            }
        }
        adSweepJobs[uin] = job
        return true to "已启动历史广告补领（扫描上限 ${if (scanLimit == 0) "不限" else "$scanLimit 条"}）"
    }

    fun stopAdSweep(uin: String): Pair<Boolean, String> {
        val flag = adSweepCancel[uin]
        val job = adSweepJobs[uin]
        if (flag == null || job == null || !job.isActive) {
            return false to "当前没有正在运行的历史广告补领"
        }
        flag.set(true)
        return true to "已请求停止，当前这条广告处理完就停"
    }

    fun claimMailNow(uin: String): Pair<Boolean, String> {
        if (ledger.getAccount(uin) == null) return false to "账号不存在"
        if (!isOnline(uin)) return false to "账号离线"
        return runner.claimMailNow(uin)
    }

    /** 划掉一条提醒（同一 incident 不再挂）。 */
    fun dismissAlert(uin: String, id: String): Boolean {
        if (ledger.getAccount(uin) == null) return false
        runner.mutateState(uin) { state -> state.dismissAlert(id) }
        return true
    }

    /** 解除 PK 拉黑：target 为空=全部解除。返回是否找到账号。 */
    fun unblockPk(uin: String, target: String?): Boolean {
        if (ledger.getAccount(uin) == null) return false
        runner.mutateState(uin) { state ->
            if (target.isNullOrBlank()) {
                state.copy(pkExcludedUins = emptyList())
            } else {
                state.copy(pkExcludedUins = state.pkExcludedUins.filterNot { it == target })
            }
        }
        return true
    }

    /** 账号删除时停止后台补领并清理内存缓存。 */
    fun evict(uin: String) {
        adSweepCancel.remove(uin)?.set(true)
        adSweepJobs.remove(uin)?.cancel()
        adSweepRunning.remove(uin)
        adSweepProgress.remove(uin)
        manualInFlight.remove(uin)
        runner.evict(uin)
        store.evict(uin)
    }

    fun shutdown() {
        adSweepCancel.values.forEach { it.set(true) }
        adSweepJobs.values.forEach { it.cancel() }
        adSweepJobs.clear()
        adSweepCancel.clear()
        adSweepRunning.clear()
        scope.cancel()
    }

    fun runNowAsync(uin: String, trigger: String = "manual"): PetRunAccepted {
        if (ledger.getAccount(uin) == null) return PetRunAccepted(false, "账号不存在")
        if (!manualInFlight.add(uin)) return PetRunAccepted(false, "该账号已有一轮宠物巡检在跑")
        val manualOnline = io.github.luna.autosinin.server.core.PresenceStore(ledger).modeOf(uin) ==
            io.github.luna.autosinin.server.core.PresenceMode.MANUAL_ONLINE
        scope.launch {
            var connected = false
            try {
                if (!isOnline(uin)) {
                    log("uin=$uin 手动巡检：当前离线，尝试临时建连")
                    connected = runCatching { connectUin(uin) }.getOrDefault(false)
                    if (connected) awaitOnline(uin, MANUAL_CONNECT_TIMEOUT_MS)
                }
                if (!isOnline(uin)) {
                    store.recordRun(
                        uin = uin,
                        taskKey = PetLedgerStore.TASK_KEY_CYCLE,
                        ok = false,
                        pending = false,
                        detail = "[$trigger] 长连接未就绪，宠物巡检未执行（请先登录或等账号进入在线窗口）",
                        durationMs = 0,
                    )
                    log("uin=$uin 手动巡检：长连接未就绪，任务未执行")
                    return@launch
                }
                val outcome = runner.runOnce(uin, trigger)
                log("uin=$uin 手动巡检完成 ok=${outcome.ok} ${outcome.detail.take(300)}")
            } catch (e: Throwable) {
                log("uin=$uin 手动巡检异常：${e.javaClass.simpleName}: ${e.message}")
            } finally {
                if (connected && !manualOnline) {
                    runCatching { disconnectUin(uin, "pet_manual_done") }
                }
                manualInFlight.remove(uin)
            }
        }
        return PetRunAccepted(true, "已接受，宠物巡检在后台执行")
    }

    fun isManualRunning(uin: String): Boolean = uin in manualInFlight

    private suspend fun awaitOnline(uin: String, timeoutMs: Long) {
        val deadline = clock() + timeoutMs
        while (clock() < deadline) {
            if (isOnline(uin)) return
            kotlinx.coroutines.delay(500L)
        }
    }

    companion object {
        private const val TAG = "PET_CTL"
        private const val MANUAL_CONNECT_TIMEOUT_MS = 45_000L
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
