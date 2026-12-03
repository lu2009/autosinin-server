package io.github.luna.autosinin.server

import io.github.luna.autosinin.qqclient.AndroidAppInfo
import io.github.luna.autosinin.server.engine.TaskEngine
import io.github.luna.autosinin.server.pet.PetAlert
import io.github.luna.autosinin.server.pet.PetCatalogSnapshot
import io.github.luna.autosinin.server.pet.PetDayReport
import io.github.luna.autosinin.server.pet.PetGoldPoint
import io.github.luna.autosinin.server.pet.PetOverview
import io.github.luna.autosinin.server.pet.PetDryRunResult
import io.github.luna.autosinin.server.pet.PetLedgerRow
import io.github.luna.autosinin.server.pet.PetPendingStory
import io.github.luna.autosinin.server.pet.PetPkRecord
import io.github.luna.autosinin.server.pet.PetPolicyConfig
import io.github.luna.autosinin.server.pet.PetRewardPoint
import io.github.luna.autosinin.server.pet.PetRewardSample
import io.github.luna.autosinin.server.pet.PetSchedulerStatus
import io.github.luna.autosinin.server.pet.PetSparkDay
import io.github.luna.autosinin.server.pet.PetSparkFriendHistory
import io.github.luna.autosinin.server.pet.PetSparkSnapshot
import kotlinx.serialization.Serializable

@Serializable
data class AccountUpsertRequest(
    val uin: String,
    val nickname: String = "",
    val enabled: Boolean = true,
    val qqVersion: String = AndroidAppInfo.DEFAULT_QQ_VERSION,
)

@Serializable
data class AccountDto(
    val uin: String,
    val nickname: String,
    val enabled: Boolean,
    val tasksEnabled: Boolean,
    val qqVersion: String,
    val updatedAt: Long,
    val online: Boolean = false,
    val doneCount: Int = 0,
    val pendingCount: Int = 0,
    val failedCount: Int = 0,
    val totalCount: Int = TaskEngine.DEFAULT_TASKS.size,
    val riskRestricted: Boolean = false,
    /** 非空表示该账号已熔断自动恢复，需要人工重新登录，内容是具体原因。 */
    val verifyReason: String = "",
    /** 当天随机在线窗口阶段：OFFLINE_WINDOW / ONLINE_WAITING_RUN / ONLINE_ACTIVE */
    val windowStage: String = "",
    val dailyWindow: String = "",
    /** AUTO / MANUAL_ONLINE / MANUAL_OFFLINE */
    val presenceMode: String = "AUTO",
    val windowStartAt: Long = 0,
    val windowEndAt: Long = 0,
    val windowRunAt: Long = 0,
)

@Serializable
data class TaskMetaDto(
    val key: String,
    val title: String,
    val category: String,
    val remoteTaskId: Int? = null,
)

@Serializable
data class TicketUpsertRequest(
    val domain: String,
    val pskey: String,
    val skey: String? = null,
)

@Serializable
data class TicketDto(
    val uin: String,
    val domain: String,
    val pskeyPreview: String,
    val hasSkey: Boolean,
    val updatedAt: Long,
)

@Serializable
data class ToggleTasksRequest(val enabled: Boolean)

@Serializable
data class ToggleTasksResponse(val ok: Boolean, val uin: String, val tasksEnabled: Boolean)

@Serializable
data class ProfileRefreshResponse(
    val ok: Boolean,
    val uin: String,
    val nickname: String = "",
    val detail: String = "",
)

@Serializable
data class SchedulerConfigRequest(val windowStart: String? = null, val windowEnd: String? = null)

@Serializable
data class QrStartRequest(val uin: String? = null)

@Serializable
data class RunTasksRequest(val tasks: List<String> = emptyList(), val force: Boolean = false)

@Serializable
data class PetPendingDto(
    val storyId: String,
    val kind: String,
    val kindCn: String,
    val name: String,
    val dispatchedAtMs: Long,
    val expectedEndAtMs: Long,
    val durationSec: Long,
    val external: Boolean,
    val narrative: String,
    /** 本趟是否带好友雇佣（工钱按雇佣账学习）。 */
    val hired: Boolean,
    val encouraged: Boolean,
    val employerSide: Boolean = false,
    val expectedGain: Int = 0,
    val stepId: String = "",
    val weatherCheckDone: Boolean = false,
)

@Serializable
data class PetSchedulerDto(
    val enabled: Boolean,
    val running: Boolean,
    val accountsInFlight: Int,
    val lastCycleUin: String,
    val lastCycleAtMs: Long,
    val lastCycleDetail: String,
)

@Serializable
data class PetTimelineDto(
    val atMs: Long,
    val kind: String,
    val name: String,
    val seconds: Long,
    val note: String,
)

@Serializable
data class PetOverviewDto(
    val uin: String,
    val nickname: String,
    val enabled: Boolean,
    val petId: String,
    val petName: String,
    val day: String,
    val feel: Double,
    val hunger: Double,
    val clean: Double,
    val total: Double,
    val gold: Double,
    val strength: Long,
    val intel: Long,
    val charm: Long,
    val todayWork: Int,
    val todayStudy: Int,
    val todayAdventure: Int,
    val goldStart: Long,
    val goldDelta: Long = 0,
    val goldCurve: List<PetGoldPoint> = emptyList(),
    val expToday: Long,
    val expCap: Long,
    val fatigueMinutes: Int,
    val minutes: Map<String, Int>,
    val timeline: List<PetTimelineDto>,
    val report: PetDayReport,
    val yesterday: PetDayReport?,
    val reports: List<PetDayReport>,
    val scheduleCursor: Int,
    val scheduleRound: Int,
    val scheduleFinished: Boolean,
    val scheduleStepCount: Map<String, Int>,
    val scheduleStepMinutes: Map<String, Int>,
    val pkExcludedUins: List<String>,
    val pkHistory: List<PetPkRecord>,
    val alerts: List<PetAlert>,
    val sparkRoster: List<PetSparkSnapshot>,
    val sparkRosterAtMs: Long,
    val sparkPokedToday: List<String>,
    val sparkHistory: List<PetSparkDay>,
    val sparkFriendHistory: List<PetSparkFriendHistory>,
    val learned: Map<String, PetRewardSample>,
    val pausedUntilMs: Long,
    val pauseReason: String,
    val friendRosterCount: Int,
    val friendRosterAtMs: Long,
    val rewardHistory: List<PetRewardPoint>,
    val advCapObserved: Int,
    val advEvLive: Double,
    val counters: Map<String, Int>,
    val rewards: Map<String, Long>,
    val pending: PetPendingDto?,
    val nextWakeAtMs: Long,
    val lastCycleAtMs: Long,
    val lastAction: String,
    val lastOutcome: String,
    val lastError: String,
    val online: Boolean,
    val windowStage: String,
    val dailyWindow: String,
    val windowEndAtMs: Long,
    val config: PetPolicyConfig,
    val catalog: PetCatalogSnapshot,
    val scheduler: PetSchedulerDto,
    val ledger: List<PetLedgerRow> = emptyList(),
    val hireBonusCaps: Map<String, Int> = emptyMap(),
    val fatigueTextSubs: Map<Long, String> = emptyMap(),
    val sparkBackoffUntilMs: Long = 0,
    val patToday: List<String> = emptyList(),
    val feedBanUntilMs: Long = 0,
    val bathBanUntilMs: Long = 0,
    val catalogCacheDay: Long = -1L,
    val netStaleAtMs: Long = 0L,
)

@Serializable
data class PetDryRunDto(
    val kind: String,
    val reason: String,
    val optionName: String = "",
    val careerType: Long = 0,
    val costGold: Int = 0,
    val fatigueMinutes: Int = 0,
    val penalizedCount: Int = 0,
)

@Serializable
data class PetActionResponse(val ok: Boolean, val message: String)

@Serializable
data class LedgerEntryDto(
    val uin: String,
    val day: String,
    val taskKey: String,
    val state: String,
    val detail: String,
    val attempts: Int,
    val updatedAt: Long,
)

@Serializable
data class TaskRunDto(
    val id: Long,
    val uin: String,
    val day: String,
    val taskKey: String,
    val ok: Boolean,
    val pending: Boolean,
    val detail: String,
    val durationMs: Long,
    val createdAt: Long,
)

@Serializable
data class RuntimeMetricsDto(
    val uptimeMs: Long,
    val heapUsedMb: Long,
    val heapMaxMb: Long,
    val nonHeapUsedMb: Long,
    val activeThreads: Int,
    val totalAccounts: Int,
    val onlineAccounts: Int,
    val dbSizeKb: Long,
    val walSizeKb: Long,
    val petConfigCacheSize: Int,
    val petStateCacheSize: Int,
    val petAdSweepCacheSize: Int,
    val petAdSweepRunningCount: Int,
)

@Serializable
data class HealthDto(val ok: Boolean, val day: String, val accounts: Int, val transportType: String)

@Serializable
data class StatusTaskDto(val id: Int, val title: String, val status: Int, val done: Boolean, val vipTask: Boolean)

@Serializable
data class SimpleOkResponse(val ok: Boolean = true, val uin: String = "", val domain: String = "")

@Serializable
data class DeleteAccountResponse(val deleted: Boolean, val uin: String)

@Serializable
data class ErrorResponse(val error: String)

@Serializable
data class AndroidLoginRequest(val uin: String, val password: String, val signUrl: String? = null)

@Serializable
data class AndroidVerifyRequest(val loginId: String, val code: String)

@Serializable
data class RunAcceptedResponse(val accepted: Boolean, val message: String)

@Serializable
data class TaskAllowlistDto(
    val uin: String,
    val allowed: List<String>,
    val customized: Boolean,
    val defaultAllowed: List<String>,
    val manualOnly: List<String>,
)

@Serializable
data class PresenceChangeDto(
    val uin: String,
    val presenceMode: String,
    val online: Boolean,
    val message: String,
)

@Serializable
data class SetTaskAllowlistRequest(val allowed: List<String> = emptyList())

internal val TASK_CATALOG: List<TaskMetaDto> = listOf(
    TaskMetaDto("vip_sign", "会员官网连续签到奖励", "每日签到与权益", 1048),
    TaskMetaDto("daily_cards", "去日签卡打一次卡", "每日签到与权益", 28),
    TaskMetaDto("welfare_claim", "去QQ会员福利社领福利券", "每日签到与权益", 1024),
    TaskMetaDto("drama", "看10秒漫剧", "社区与内容互动", 1043),
    TaskMetaDto("publish_mood", "发布一条空间说说", "社区与内容互动", 1010),
    TaskMetaDto("publish_blind_box", "参与盲盒签并成功发布至空间", "社区与内容互动", 1013),
    TaskMetaDto("feed_read", "浏览十条空间好友动态", "社区与内容互动", 1019),
    TaskMetaDto("novel_read", "去看免费小说", "社区与内容互动", 1029),
    TaskMetaDto("minigame_arena", "创建小游戏擂台并取得成绩", "小游戏与广告", 1045),
    TaskMetaDto("minigame_trial", "体验任一款小游戏15s", "小游戏与广告", 1036),
    TaskMetaDto("farm_login", "每日登录QQ经典农场", "小游戏与广告", 1037),
    TaskMetaDto("video_ad", "完成视频任务获得加速时长", "小游戏与广告", 1021),
    TaskMetaDto("add_friend", "加一位好友", "社交关系", 23),
    TaskMetaDto("song_exchange", "听歌领金币兑换加速", "小游戏与广告", 1020),
    TaskMetaDto("yuanbao_try", "去元宝体验技能", "小游戏与广告", 1052),
)

internal fun PetSchedulerStatus.toDto(): PetSchedulerDto = PetSchedulerDto(
    enabled = enabled,
    running = running,
    accountsInFlight = accountsInFlight,
    lastCycleUin = lastCycleUin,
    lastCycleAtMs = lastCycleAtMs,
    lastCycleDetail = lastCycleDetail,
)

internal fun PetPendingStory.toDto(): PetPendingDto = PetPendingDto(
    storyId = storyId,
    kind = kind,
    kindCn = kindCn,
    name = name,
    dispatchedAtMs = dispatchedAtMs,
    expectedEndAtMs = expectedEndAtMs,
    durationSec = durationSec,
    external = external,
    narrative = narrative,
    hired = hired,
    encouraged = encouraged,
    employerSide = employerSide,
    expectedGain = expectedGain,
    stepId = stepId,
    weatherCheckDone = weatherCheckDone,
)

internal fun PetOverview.toDto(): PetOverviewDto = PetOverviewDto(
    uin = uin,
    nickname = nickname,
    enabled = config.enabled,
    petId = state.petId,
    petName = state.petName,
    day = state.day,
    feel = state.values.feel,
    hunger = state.values.hunger,
    clean = state.values.clean,
    total = state.values.total,
    gold = state.values.gold,
    strength = state.strength,
    intel = state.intel,
    charm = state.charm,
    todayWork = todayWork,
    todayStudy = todayStudy,
    todayAdventure = todayAdventure,
    goldStart = state.effectiveGoldStart(),
    goldDelta = state.goldDelta(),
    goldCurve = state.goldCurve,
    expToday = state.dailyExpToday,
    expCap = state.dailyExpCap,
    fatigueMinutes = state.fatigueMinutes,
    minutes = state.minutesByKind,
    timeline = state.timeline.map {
        PetTimelineDto(it.atMs, it.kind, it.name, it.seconds, it.note)
    },
    report = state.report(),
    yesterday = state.yesterdayReport,
    reports = state.reportHistory,
    scheduleCursor = state.scheduleCursor,
    scheduleRound = state.scheduleRound,
    scheduleFinished = state.scheduleFinished,
    scheduleStepCount = state.scheduleStepCount,
    scheduleStepMinutes = state.scheduleStepMinutes,
    pkExcludedUins = state.pkExcludedUins,
    pkHistory = state.pkHistory,
    alerts = state.alerts,
    sparkRoster = state.sparkRoster,
    sparkRosterAtMs = state.sparkRosterAtMs,
    sparkPokedToday = state.sparkPokedToday,
    sparkHistory = state.sparkHistory,
    sparkFriendHistory = state.sparkFriendHistory,
    learned = state.rewardSamples,
    pausedUntilMs = state.pausedUntilMs,
    pauseReason = state.pauseReason,
    friendRosterCount = state.friendRoster.size,
    friendRosterAtMs = state.friendRosterAtMs,
    rewardHistory = state.rewardHistory,
    advCapObserved = state.advCapObserved,
    advEvLive = state.advEvLive,
    counters = state.counters,
    rewards = todayRewards,
    pending = state.pending?.toDto(),
    nextWakeAtMs = state.nextWakeAtMs,
    lastCycleAtMs = state.lastCycleAtMs,
    lastAction = state.lastAction,
    lastOutcome = state.lastOutcome,
    lastError = state.lastError,
    online = online,
    windowStage = windowStage,
    dailyWindow = dailyWindow,
    windowEndAtMs = windowEndAtMs,
    config = config,
    catalog = state.catalog,
    scheduler = scheduler.toDto(),
    ledger = state.ledger,
    hireBonusCaps = state.hireBonusCaps,
    fatigueTextSubs = state.fatigueTextSubs,
    sparkBackoffUntilMs = state.sparkBackoffUntilMs,
    patToday = state.patToday,
    feedBanUntilMs = state.feedBanUntilMs,
    bathBanUntilMs = state.bathBanUntilMs,
    catalogCacheDay = state.catalogCache?.gameDay ?: -1L,
    netStaleAtMs = netStaleAtMs,
)

internal fun PetDryRunResult.toDto(): PetDryRunDto = PetDryRunDto(
    kind = kind,
    reason = reason,
    optionName = optionName,
    careerType = careerType,
    costGold = costGold,
    fatigueMinutes = fatigueMinutes,
    penalizedCount = penalizedCount,
)
