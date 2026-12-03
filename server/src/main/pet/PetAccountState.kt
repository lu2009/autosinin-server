package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetParsers
import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

/** 最近一次读到的可选条目（排班编辑用；不参与执行）。 */
@Serializable
data class PetCatalogEntry(
    val name: String,
    val sub: Long = 0,
    val career: Long = 0,
    val careerName: String = "",
    val attr: String = "",
    val durationMin: Int = 0,
    val durationSec: Long = 0,
    val fee: Int = 0,
    val canDo: Boolean = true,
)

@Serializable
data class PetCareerRef(
    val career: Long = 0,
    val name: String = "",
)

@Serializable
data class PetCatalogSnapshot(
    val atMs: Long = 0,
    val careers: List<PetCareerRef> = emptyList(),
    val courses: List<PetCatalogEntry> = emptyList(),
    val jobs: List<PetCatalogEntry> = emptyList(),
    val adventures: List<PetCatalogEntry> = emptyList(),
)

/** 决策目标（对应原项目 `AutoGoal`）。 */
@Serializable
enum class PetGoal {
    GOLD,
    POINTS,
    ATTR,
}

/**
 * 单账号宠物托管策略（迁移自 `RunnerConfig` / `SettingKeys` / `FriendPolicy` / `HirePolicy` / `SparkPolicy`
 * 中与协议执行相关的部分，剥离全部 UI/进程内设置同步逻辑）。
 *
 * 所有扣费/点券分支在服务端**默认硬锁**：`allowPaidActions=false` 时不允许任何非金币直购行为；
 * 金币直购（饼干/香皂）受 [reserveGold] 与 [dailySpendCapGold] 双重约束。
 */
@Serializable
data class PetPolicyConfig(
    /** 账号级总开关；关闭后调度器绝不发任何宠物包。 */
    val enabled: Boolean = false,

    // —— 照顾 ——
    val careEnabled: Boolean = true,
    /** 饱食不足马上喂：不等低于体力阈值，没满就喂。 */
    val feedFull: Boolean = false,
    val autoBuyFood: Boolean = true,
    val autoBuyBath: Boolean = true,
    /** 低于该体力/清洁值开始照顾。 */
    val feedThreshold: Int = 30,
    val cleanThreshold: Int = 30,
    /** 照顾目标值（喂/洗到不低于它）。 */
    val careTarget: Int = 30,
    val foodRestock: Int = 10,
    val bathRestock: Int = 10,
    val soapPrice: Int = 2,
    val biscuitPrice: Int = 5,
    /** 单轮最多连续喂/洗次数，防风控。 */
    val maxCareActionsPerCycle: Int = 30,

    // —— 学工/冒险 ——
    /** auto / mix / work / only / custom（原 ADV_MODE）。 */
    val advMode: String = "auto",
    val workEnabled: Boolean = true,
    val studyEnabled: Boolean = true,
    val adventureEnabled: Boolean = true,
    val goal: PetGoal = PetGoal.ATTR,
    /** 学习偏好属性：力量/智力/魅力/随机/空=任意。 */
    val studyAttr: String = "力量",
    /** 均衡学习：在力量/智力/魅力之间轮转（忽略 studyAttr）。 */
    val balancedStudy: Boolean = false,
    /** 打工偏好职业 type，0=自动。 */
    val preferCareerType: Long = 0,
    /** 只冒险时固定刷的冒险名；空=自动选最划算的一条。 */
    val preferAdventureName: String = "",
    /** 打工时自动雇佣好友（雇人不收费）。 */
    val autoHireFriend: Boolean = false,
    /** 每日雇佣开工上限，-1=不限。 */
    val hireMaxPerDay: Int = -1,
    /** 雇佣候选最多探几个好友。 */
    val hireProbeLimit: Int = 3,
    /** 自动选职业时最多探测几个职业目录（每个一次读包）。 */
    val careerProbeLimit: Int = 3,
    /** 每日次数上限，-1=不限。 */
    val maxWorkPerDay: Int = -1,
    val maxStudyPerDay: Int = -1,
    val maxAdventurePerDay: Int = -1,
    /** 是否用求解器在学工/冒险之间择优；关掉则按 goal 的固定优先级。 */
    val usePlanner: Boolean = true,
    /** 开任务前是否走 0x96a4 页面规则 + 0x96a6 行为上报合规链。 */
    val pageRulesGate: Boolean = true,
    /** 使用任务道具（兼容旧字段；新配置用下面两个独立开关）。 */
    val useTaskItems: Boolean = false,
    val workItemEnabled: Boolean = false,
    val studyItemEnabled: Boolean = false,
    /** 读任务叙事。 */
    val progressOn: Boolean = true,
    /** 读结算明细。 */
    val settleViewOn: Boolean = true,
    /** 用实收校准收益。 */
    val learnRewardsOn: Boolean = true,
    /** 每小时读属性/每日经验。 */
    val attrReadOn: Boolean = true,
    val expReadOn: Boolean = true,
    /** 每天生成日报。 */
    val dailyReportOn: Boolean = true,
    /** 到点鼓励（学工）；兼容旧开关。 */
    val encourageEnabled: Boolean = true,
    /** 每趟学习/打工鼓励次数：0=不鼓励，1=开局一次，最多 10 次。 */
    val encourageTimes: Int = 1,
    /** 学习停课线：none / full / no10（属性优先时生效）。 */
    val studyBrake: String = "no10",

    // —— 结算/召回 ——
    /** 到期后延迟多少秒再结算（给服务端状态落库留时间）。 */
    val settleGraceSeconds: Int = 5,
    /** 外部（被好友雇佣）任务在进度达到该比例时召回；0=关闭。 */
    val recallAtProgress: Double = 0.71,
    /** 自定义排班（原 schedule_json/schedule_mode 的服务端简化版）。 */
    val schedule: PetSchedule = PetSchedule(),
    /** 召回总开关（原 recall_on）。 */
    val recallEnabled: Boolean = true,
    /** 不是本模块开的打工也召回（含用户亲手开的）；默认 false = 必须 0x994a 确认被雇。 */
    val recallExternalOn: Boolean = false,
    /** 召回策略：best_split（到 71%）/ immediate。 */
    val recallMode: String = "best_split",
    /** 旧字段：仅用于兼容旧配置，运行时不使用。 */
    /** 到期是否发 action=1000 的结算包（原 settle_claim_on）；不发也会自然到账。 */
    val settleClaimOn: Boolean = true,
    /** 出窗前 N 分钟若还有任务在跑，提前召回/收尾。 */
    val windowWrapUpMinutes: Int = 10,
    /** 天气异常（叙事里“天色不对”）提前召回，避免整趟零金币。 */
    val weatherGuard: Boolean = true,

    // —— 金币约束 ——
    val reserveGold: Int = 300,
    val dailySpendCapGold: Int = 4000,
    /** 属性优先今日可亏金币（原 attr_loss_budget）。 */
    val attrLossBudget: Int = 0,
    /** 冒险收益未知时的估算提示（金币/趟）；0 = 未知，求解器不主动排冒险。 */
    val adventureEvGoldHint: Int = 0,
    /** 是否允许任何付费/点券动作（服务端硬锁，默认 false）。 */
    val allowPaidActions: Boolean = false,

    // —— 社交（默认关闭：多人服务端不宜默认替账号向好友发写包）——
    val friendEnabled: Boolean = false,
    /** 好友互动名单模式：bl=黑名单，wl=白名单。 */
    val friendListMode: String = "bl",
    val friendList: List<String> = emptyList(),
    /** 雇佣名单模式/名单（原 hire_list_mode / hire_list）。 */
    val hireListMode: String = "wl",
    val hireList: List<String> = emptyList(),
    /** 好友代照顾（低于 floor 代喂/代洗）。 */
    val friendCareEnabled: Boolean = false,
    val friendCareMaxPerDay: Int = 10,
    val friendCareFloor: Int = 60,
    /** 一键照顾（优先于逐项代喂/代洗）。 */
    val friendOneClickEnabled: Boolean = false,
    val friendOneClickMaxPerDay: Int = 3,
    val feedPushEnabled: Boolean = false,
    /** 火花互踩（实验：0x9b87 的 sub 靠试）。 */
    val sparkEnabled: Boolean = false,
    val sparkPerRound: Int = 6,
    val sparkMaxPerDay: Int = -1,
    /** 每 10 分钟拉一次 0x994a 看“雇佣了”通知。 */
    val hiredPollEnabled: Boolean = true,
    /** 被雇佣时提醒。 */
    val hireAlertOn: Boolean = false,
    /** 好友池缓存刷新间隔（分钟）；0=不自动刷新，仍可由界面手动刷新。 */
    val friendRosterRefreshMinutes: Int = 360,
    /** 回踩今天来踩过我的非好友（原 SparkPolicy.returnTargets）。 */
    val sparkReturnEnabled: Boolean = false,
    /** 火花独立黑名单（不踩/不回踩/不提醒；与 PK 拉黑分开）。 */
    val sparkBlacklist: List<String> = emptyList(),
    /** 火花名单模式：bl=黑名单，wl=白名单。 */
    val sparkListMode: String = "bl",
    /** 今晚断火提醒开始分钟（默认 21:00）。 */
    val sparkTonightAtMin: Int = 21 * 60,
    /** 火花快清零提醒 / 今晚熄灭提醒。 */
    val sparkRemindOn: Boolean = false,
    val sparkTonightOn: Boolean = false,
    /** 只摸有火花的好友。 */
    val patSparkOnly: Boolean = false,
    /** 夜间暂停（原 PauseGate；服务端没有息屏状态，只实现夜间时段）。 */
    val nightPauseEnabled: Boolean = false,
    val nightStartMin: Int = 1 * 60 + 30,
    val nightEndMin: Int = 6 * 60 + 30,
    /** 学工累计满多少分钟判整体疲劳（原 PayMonitor 8 小时）。 */
    val payTiredMinutes: Int = 480,
    /** 两次短冒险（≤300 秒）之间的最小间隔。 */
    val shortAdvGapSeconds: Int = 10,
    /** 全局任务间隔：上一件结算/召回后至少歇这么久再开下一件（原 taskGapSec）。 */
    val taskGapSeconds: Int = 10,
    /** 关页通知：把新提醒 POST 到用户 webhook（Bark/ntfy/自建转发均可）。 */
    val notifyWebhookEnabled: Boolean = false,
    val notifyWebhookUrl: String = "",
    /** PK：空闲时打一场（原始行为是 1/3 概率）。 */
    val pkEnabled: Boolean = true,
    val pkMaxPerDay: Int = 10,
    val pkMarginPct: Int = 83,
    val pkChancePercent: Int = 33,
    /** PK 输了把对方移出互动/PK/火花范围（原 FriendPolicy.excludeForPkLoss）。 */
    val pkBlacklistOnLoss: Boolean = true,
    /** 每隔多少分钟做一轮好友互动（0=每个在线窗口一次）。 */
    val friendIntervalMinutes: Int = 120,
    val friendMaxPerCycle: Int = 5,
    val friendVisit: Boolean = true,
    val friendPoke: Boolean = true,
    val friendPat: Boolean = true,
    val coinBagEnabled: Boolean = true,
    /** 福袋每日上限，-1=不限。 */
    val coinBagMaxPerDay: Int = -1,
    /** 福袋扫描间隔（分钟）。 */
    val coinBagEveryMin: Int = 5,
    val likeBackEnabled: Boolean = false,

    // —— 每日领取 ——
    val mailEnabled: Boolean = true,
    val checkinEnabled: Boolean = true,
    val dailyItemEnabled: Boolean = false,
    val vipGiftEnabled: Boolean = false,
    /** 日记点赞：每天给最近几天的新日记点一次。 */
    val diaryLikeEnabled: Boolean = false,
    val diaryLikeTailDays: Int = 3,

    // —— 节奏 ——
    val minActionDelayMs: Long = 1_500,
    val maxActionDelayMs: Long = 5_000,
    /** 空闲时多久巡一次（秒）。 */
    val idleRecheckSeconds: Int = 5 * 60,
) {
    fun sanitized(): PetPolicyConfig = copy(
        feedThreshold = feedThreshold.coerceIn(0, 100),
        cleanThreshold = cleanThreshold.coerceIn(0, 100),
        careTarget = careTarget.coerceIn(1, 100),
        foodRestock = foodRestock.coerceIn(1, 99),
        bathRestock = bathRestock.coerceIn(1, 99),
        maxCareActionsPerCycle = maxCareActionsPerCycle.coerceIn(1, 30),
        careerProbeLimit = careerProbeLimit.coerceIn(1, 12),
        settleGraceSeconds = settleGraceSeconds.coerceIn(0, 300),
        recallAtProgress = recallAtProgress.coerceIn(0.0, 1.0),
        windowWrapUpMinutes = windowWrapUpMinutes.coerceIn(0, 120),
        reserveGold = reserveGold.coerceAtLeast(0),
        dailySpendCapGold = dailySpendCapGold.coerceAtLeast(1),
        friendIntervalMinutes = friendIntervalMinutes.coerceAtLeast(0),
        friendRosterRefreshMinutes = friendRosterRefreshMinutes.coerceIn(0, 24 * 60),
        friendMaxPerCycle = friendMaxPerCycle.coerceIn(0, 50),
        minActionDelayMs = minActionDelayMs.coerceAtLeast(0),
        maxActionDelayMs = maxActionDelayMs.coerceAtLeast(minActionDelayMs.coerceAtLeast(0)),
        idleRecheckSeconds = idleRecheckSeconds.coerceIn(60, 24 * 3600),
        pkMaxPerDay = pkMaxPerDay.coerceAtLeast(-1),
        coinBagMaxPerDay = coinBagMaxPerDay.coerceAtLeast(-1),
        coinBagEveryMin = coinBagEveryMin.coerceIn(1, 60),
        pkMarginPct = pkMarginPct.coerceIn(1, 200),
        pkChancePercent = pkChancePercent.coerceIn(0, 100),
        nightStartMin = nightStartMin.coerceIn(0, 1439),
        nightEndMin = nightEndMin.coerceIn(0, 1439),
        payTiredMinutes = payTiredMinutes.coerceIn(60, 1440),
        shortAdvGapSeconds = shortAdvGapSeconds.coerceIn(0, 600),
        taskGapSeconds = taskGapSeconds.coerceIn(0, 600),
        friendListMode = if (friendListMode == "wl") "wl" else "bl",
        friendList = friendList.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(500),
        hireListMode = if (hireListMode == "bl") "bl" else "wl",
        hireList = hireList.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(500),
        sparkListMode = if (sparkListMode == "wl") "wl" else "bl",
        sparkBlacklist = sparkBlacklist.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(500),
        notifyWebhookUrl = notifyWebhookUrl.trim().take(500),
        schedule = schedule.sanitizedSchedule(),
    )
}

/** 状态里的三维数值快照（Double 与协议 float 对齐）。 */
@Serializable
data class PetValuesSnapshot(
    val feel: Double = 0.0,
    val hunger: Double = 0.0,
    val clean: Double = 0.0,
    val total: Double = 0.0,
    val gold: Double = 0.0,
)

/** 进行中的故事（我们发起的，或从状态里认领的外部任务）。 */
@Serializable
data class PetPendingStory(
    val storyId: String,
    val kind: String,
    val name: String = "",
    val dispatchedAtMs: Long = 0,
    val expectedEndAtMs: Long = 0,
    val durationSec: Long = 0,
    val subEvent: Long = 0,
    val careerType: Long = 0,
    /** true = 外部任务已确认被好友雇佣（与 [employerSide] 语义分离）。 */
    val hired: Boolean = false,
    /** true = 本趟由我方主动雇佣好友开工（工钱按 h/hc 雇佣账学习）。 */
    val employerSide: Boolean = false,
    /** 开工时目录标称收益（学习属性/打工工分），供结算降效对比。 */
    val expectedGain: Int = 0,
    /** 关联的排班步骤 id（空 = 非排班或规则改做任务）。 */
    val stepId: String = "",
    /** true = 不是我们发起的（推测为被好友雇佣），用于召回策略。 */
    val external: Boolean = false,
    val encouraged: Boolean = false,
    /** 本趟鼓励目标/已发次数/上次发送时刻。 */
    val encourageTarget: Int = 0,
    val encourageDone: Int = 0,
    val lastEncourageAtMs: Long = 0,
    /** 是否已做过天气检查（兼容旧字段；新重试逻辑用下方 weather* 字段）。 */
    val weatherChecked: Boolean = false,
    val weatherCheckNextAtMs: Long = 0,
    val weatherReadTries: Int = 0,
    val weatherRecallTries: Int = 0,
    val weatherCheckDone: Boolean = false,
    /** 最近读取的任务叙事与读取时刻。 */
    val narrative: String = "",
    val lastProgressAtMs: Long = 0,
) {
    val kindCn: String
        get() = when (kind) {
            "study" -> "学习"
            "work" -> "打工"
            "adventure" -> "冒险"
            "pk" -> "PK"
            else -> kind
        }
}

/** 时间线一条：原界面「时间线」卡片的数据源。 */
@Serializable
data class PetTimelineEvent(
    val atMs: Long,
    val kind: String,
    val name: String = "",
    val seconds: Long = 0,
    val note: String = "",
)

/** 需要用户知道/动手的一条提醒（原 Alerts；划掉后同一 incident 不再出现）。 */
@Serializable
data class PetAlert(
    val id: String,
    val level: String = "action",
    val text: String,
    val atMs: Long = 0,
    val incident: String = "",
)

private const val ADV_NOGOLD_STREAK = 30

/** 冒险真实耗时样本（按名字）。 */
@Serializable
data class PetTripSample(
    val dispatches: Int = 0,
    val completions: Int = 0,
    val elapsedMs: Long = 0,
)

/** 学习曲线上的一个点（每记一次样本追加）。 */
@Serializable
data class PetRewardPoint(
    val key: String,
    val count: Int,
    val goldAvg: Long,
    val pointsAvg: Long,
    val atMs: Long,
)

/** 一个目录项的实收学习样本（count/金币合计/工分合计/属性合计）。 */
@Serializable
data class PetRewardSample(
    val count: Int = 0,
    val gold: Long = 0,
    val points: Long = 0,
    val attr: Long = 0,
)

/** 火花每日历史（跨天滚动）。 */
@Serializable
data class PetSparkDay(
    val day: String,
    val roster: Int = 0,
    val poked: Int = 0,
    val atRisk: Int = 0,
    val misses: Int = 0,
)

/** 好友池一条（昵称导入/名册展示用）。 */
@Serializable
data class PetFriendRef(
    val uin: String,
    val nick: String = "",
    val petId: String = "",
    /** 服务端本地备注（协议不提供）。 */
    val remark: String = "",
    /** 服务端本地分组（协议不提供）。 */
    val group: String = "",
)

/** 好友本地备注/分组（与好友池缓存分开存，读池不覆盖）。 */
@Serializable
data class PetFriendMeta(
    val remark: String = "",
    val group: String = "",
    val updatedAtMs: Long = 0,
)

/** 火花好友每日快照（断火历史用）。 */
@Serializable
data class PetSparkFriendHistory(
    val day: String,
    val uin: String,
    val nick: String = "",
    val stage: String = "",
    val days: Int = 0,
    val gapDays: Int = -1,
    val pokedToday: Boolean = false,
    val atRisk: Boolean = false,
)

/** 火花名册一条（缓存 0x9b87 的原样读数）。 */
@Serializable
data class PetSparkSnapshot(
    val uin: String,
    val nick: String = "",
    val stage: String = "",
    val days: Int = 0,
    val gapDays: Int = -1,
    val pokedToday: Boolean = false,
    val text: String = "",
    val atMs: Long = 0,
)

/** 金币曲线采样点（对齐 Autoqqpet `gold_curve`）。 */
@Serializable
data class PetGoldPoint(
    val atMs: Long,
    val gold: Long,
)

/** 一场 PK 的本地记录（界面胜率/最近对手用）。 */
@Serializable
data class PetPkRecord(
    val uin: String,
    val name: String,
    val won: Boolean? = null,
    val power: Long = 0,
    val atMs: Long = 0,
    val title: String = "",
    val rewards: Map<String, Long> = emptyMap(),
)

/** 当日日报（跨天时留一份给「昨日」/诊断）。 */
@Serializable
data class PetDayReport(
    val day: String,
    val study: Int = 0,
    val work: Int = 0,
    val adventure: Int = 0,
    val pk: Int = 0,
    val pkWin: Int = 0,
    val pkLoss: Int = 0,
    /** 胜率 0..100，无场次为 0。 */
    val pkWinRate: Int = 0,
    val studyMinutes: Int = 0,
    val workMinutes: Int = 0,
    val adventureMinutes: Int = 0,
    val fatigueMinutes: Int = 0,
    val goldStart: Long = 0,
    val goldEnd: Long = 0,
    val goldDelta: Long = 0,
    val rewards: Map<String, Long> = emptyMap(),
    val hires: Int = 0,
    val friendCare: Int = 0,
    val oneClick: Int = 0,
    val coinBags: Int = 0,
    val sparks: Int = 0,
    val recalls: Int = 0,
    val errors: Int = 0,
    val summary: String = "",
)

/** 当前已建立的雇佣对象（当天复用）。 */
@Serializable
data class PetHireRef(
    val uin: String,
    val petId: String,
    val name: String = "",
    /** 挑人时从目标职业目录读出的雇佣加成上限（时长分钟 -> 加成上限），供求解器定价。 */
    val bonusCaps: Map<Int, Int> = emptyMap(),
)

/** 开工认领：写命令已发出但还没拿到 storyId 时，记下种类/目录名/时刻，等状态读回来认领。 */
@Serializable
data class PetStartClaim(
    val kind: String,
    val name: String,
    val atMs: Long,
    val durationSec: Long = 0,
) {
    fun expired(nowMs: Long): Boolean = atMs <= 0 || nowMs - atMs > WINDOW_MS
    fun matches(kind: String, name: String, nowMs: Long): Boolean {
        if (expired(nowMs) || kind.isBlank() || this.kind != kind) return false
        if (this.name.isNotEmpty() && name.isNotEmpty() && this.name != name) return false
        return true
    }

    companion object {
        const val WINDOW_MS = 10 * 60_000L
    }
}

/** 统一台账一行（对齐 Autoqqpet DailyStore.ledger）：今日计数、疲劳、排班进度同源。 */
@Serializable
data class PetLedgerRow(
    val storyId: String,
    val kind: String,
    val startMs: Long = 0,
    val durationSec: Long = 0,
    val stepId: String = "",
    val stepRound: Int = 0,
    val rejected: Boolean = false,
    val reconciled: Boolean = false,
    val rewards: Map<String, Long> = emptyMap(),
)

/** 未确认开工时的排班步意图（结算补记时按时间窗归属回原步）。 */
@Serializable
data class PetUnconfirmedIntent(
    val stepId: String,
    val kind: String,
    val durMin: Int = 1,
    val sentAtMs: Long = 0,
)

/** 好友战力缓存（0x9b62 三属性求和，6 小时 TTL）。 */
@Serializable
data class PetCachedPower(
    val power: Long = 0,
    val atMs: Long = 0,
)

/** 持久化目录缓存条目（按 5:00 游戏日刷新）。 */
@Serializable
data class PetCatalogCacheEntry(
    val name: String,
    val subEventType: Long,
    val canDo: Boolean = true,
    val cost: String = "",
    val duration: String = "",
    val reward: String = "",
    val unavailableReason: String = "",
    val extra: String = "",
    val description: String = "",
    val wageRange: String = "",
)

@Serializable
data class PetCareerJobsCache(
    val name: String = "",
    val jobs: List<PetCatalogCacheEntry> = emptyList(),
)

@Serializable
data class PetCatalogCache(
    val gameDay: Long = -1L,
    val stage: Long = -1L,
    val careers: List<PetCareerRef> = emptyList(),
    val jobsByCareer: Map<Long, PetCareerJobsCache> = emptyMap(),
    val lastRejectCode: Int = 0,
    val lastRejectAtMs: Long = 0L,
)

/**
 * 单账号当日宠物状态（替代原项目 `DailyStore` / `Store` 中协议执行所需的那部分）。
 * 按 uin 存进 AccountLedger 的 kv_state：`pet.state.<uin>`。
 */
@Serializable
data class PetAccountState(
    val version: Int = 1,
    val petId: String = "",
    val petName: String = "",
    val day: String = "",

    val values: PetValuesSnapshot = PetValuesSnapshot(),
    val valuesAtMs: Long = 0,
    val strength: Long = 0,
    val intel: Long = 0,
    val charm: Long = 0,
    /** 三属性最近一次读数时刻（每 6 小时刷一次，0=从未读）。 */
    val attributesAtMs: Long = 0,
    val dailyExpToday: Long = 0,
    val dailyExpCap: Long = 0,
    val dailyExpAtMs: Long = 0,

    /** 当日基线：用于求解器“不亏损”约束与手动消费校正（-1 表示今日尚未读到过）。 */
    val dayStartGold: Long = -1L,
    val lastObservedGold: Long = 0,
    /** 今日金币曲线采样点（≥10 分钟或变动≥50 记一点，最多 160 点）。 */
    val goldCurve: List<PetGoldPoint> = emptyList(),
    /** 当日累计模块支出（预算/日上限用）。 */
    val moduleSpendGold: Long = 0,
    /** 上次观测金币以来的模块支出（基线校正用，观测后清零）。 */
    val selfSpendSinceObserved: Long = 0,

    /** 当日计数器：feed / bath / work / study / adventure / mail_claim / checkin / daily_item / vip / friend_visit... */
    val counters: Map<String, Int> = emptyMap(),
    /** 当日奖励累计（名称 → 数量）。 */
    val rewardsToday: Map<String, Long> = emptyMap(),
    /** 已结算的 storyId（有上限，避免无限增长）。 */
    val settledStoryIds: List<String> = emptyList(),
    /** 今日本模块开出的 storyId 台账（判断“是不是自家任务”的唯一依据）。 */
    val startedStoryIds: List<String> = emptyList(),
    /** 今日已计入次数/时长的 storyId（防重复计数）。 */
    val countedStoryIds: List<String> = emptyList(),
    /** 已认领过的金币袋 id。 */
    val claimedCoinBags: List<String> = emptyList(),

    val pending: PetPendingStory? = null,
    /** 开工已发出但还没拿到 storyId 时的认领（10 分钟窗口，状态读回来时领回自家任务）。 */
    val startClaim: PetStartClaim? = null,
    /** 0x994a 通知绑定：noticeKey -> storyId；一条通知一生只认一份工。 */
    val hiredNoticeBinds: Map<String, String> = emptyMap(),
    val lastHiredPollAtMs: Long = 0,
    val recallNotifiedStoryId: String = "",
    val feedBanUntilMs: Long = 0,
    val bathBanUntilMs: Long = 0,
    val feedFailCount: Int = 0,
    val bathFailCount: Int = 0,

    val fatigueMinutes: Int = 0,
    val hiresToday: Int = 0,
    val activeHire: PetHireRef? = null,
    /** PK 拉黑名单（原互动名单的 PK 口径；这里只存 PK 排除）。 */
    val pkExcludedUins: List<String> = emptyList(),
    /** 最近 PK 记录，最多 50 条。 */
    val pkHistory: List<PetPkRecord> = emptyList(),
    /** 当前提醒（可划掉；按 id+incident 去重）。 */
    val alerts: List<PetAlert> = emptyList(),
    /** 已划掉的 id|incident。 */
    val dismissedAlerts: List<String> = emptyList(),
    /** 收益学习：key→样本（原 DailyStore.reward_avg；最多 128 项）。 */
    val rewardSamples: Map<String, PetRewardSample> = emptyMap(),
    /** 完整好友池缓存（昵称导入/离线回退）；成功读池时替换。 */
    val friendRoster: List<PetFriendRef> = emptyList(),
    val friendRosterAtMs: Long = 0,
    /** 好友本地备注/分组（读池不覆盖）。 */
    val friendMeta: Map<String, PetFriendMeta> = emptyMap(),
    /** 最近一次冒险到顶观测的当日金币累计；跨天保留，用于估池深。0=未观测。 */
    val advCapObserved: Int = 0,
    /** 昨日“活池”每趟实收种子（跨天结算，a* 样本当日重开时开局用）。0=没样本。 */
    val advEvLive: Double = 0.0,
    /** 收益学习曲线：最近 200 个学习点。 */
    val rewardHistory: List<PetRewardPoint> = emptyList(),
    /** 冒险按名字的真实耗时样本（原 AdvPace：派发→结案；未结算趟只摊时间不计完成）。 */
    val advTripSamples: Map<String, PetTripSample> = emptyMap(),
    /** 短冒险节奏（原 ShortAdventurePace）：上次开工时刻/连续失败/退避到。 */
    val shortAdvLastSentAtMs: Long = 0,
    val shortAdvFails: Int = 0,
    val shortAdvBackoffUntilMs: Long = 0,
    /** 上一件任务结束（结算/召回）时刻，用于全局任务间隔。 */
    val lastTaskEndAtMs: Long = 0,
    /** 远程/手动暂停到（0=未暂停）；服务端没有 Android 息屏状态，用这个替代手动暂停。 */
    val pausedUntilMs: Long = 0,
    val pauseReason: String = "",
    /** 均衡学习轮转指针（跨天保留）。 */
    val studyRotationNext: Int = 0,
    /** 火花名册缓存（原 SparkPolicy roster）。 */
    val sparkRoster: List<PetSparkSnapshot> = emptyList(),
    val sparkRosterAtMs: Long = 0,
    val sparkPokedToday: List<String> = emptyList(),
    val sparkSkipToday: List<String> = emptyList(),
    val sparkLastPokedDay: Map<String, Int> = emptyMap(),
    /** 火花每日历史（最近 30 天）。 */
    val sparkHistory: List<PetSparkDay> = emptyList(),
    /** 火花好友断火历史（按天快照，最多 1000 行）。 */
    val sparkFriendHistory: List<PetSparkFriendHistory> = emptyList(),
    /** 今日各类任务累计分钟（学习/打工/冒险），供「今天」的时长构成条使用。 */
    val minutesByKind: Map<String, Int> = emptyMap(),
    /** 今日时间线（最近 60 条）。 */
    val timeline: List<PetTimelineEvent> = emptyList(),

    // —— 自定义排班 ——
    val scheduleCursor: Int = 0,
    val scheduleRound: Int = 0,
    val scheduleStepCount: Map<String, Int> = emptyMap(),
    val scheduleStepMinutes: Map<String, Int> = emptyMap(),
    val scheduleFinished: Boolean = false,
    /** 昨日日报（跨天时由旧状态生成）。 */
    val yesterdayReport: PetDayReport? = null,
    /** 最近 30 天日报（跨天追加；诊断页画多日趋势）。 */
    val reportHistory: List<PetDayReport> = emptyList(),

    val nextWakeAtMs: Long = 0,
    val lastCycleAtMs: Long = 0,
    val lastFriendCycleAtMs: Long = 0,
    val lastFriendCareAtMs: Long = 0,
    val lastSparkAtMs: Long = 0,
    val lastNoticePollAtMs: Long = 0,
    val lastNoticeAtMs: Long = 0,
    val lastMailCheckAtMs: Long = 0,
    val lastCoinBagScanAtMs: Long = 0,
    val windowWrappedDay: String = "",
    val lastAction: String = "",
    val lastOutcome: String = "",
    val lastError: String = "",
    val consecutiveFailures: Int = 0,

    // —— 1:1 还原原项目所需扩展状态（均有默认值，向后兼容旧存档） ——
    val ledger: List<PetLedgerRow> = emptyList(),
    val unconfirmedIntent: PetUnconfirmedIntent? = null,
    /** 今日所选好友在某职业各时长的雇佣加成上限："careerType:durationMin" -> cap。 */
    val hireBonusCaps: Map<String, Int> = emptyMap(),
    /** 今日首读每小时收益×100（PayMonitor 降效展示用）。 */
    val payFirstRateX100: Map<String, Int> = emptyMap(),
    /** 当日命中服务器疲劳文案的档位（subEventType -> 原文）。 */
    val fatigueTextSubs: Map<Long, String> = emptyMap(),
    /** 开工被服务器拒绝的同码连续计数（30s→60s→120s→300s→600s 退避）。 */
    val startRejectCode: Int = 0,
    val startRejectStreak: Int = 0,
    /** 好友战力缓存（petId -> 战力+时间戳，6 小时 TTL）。 */
    val friendPowerCache: Map<String, PetCachedPower> = emptyMap(),
    /** 火花独立失败退避（5→10→20→40→60 分钟）。 */
    val sparkBackoffUntilMs: Long = 0,
    val sparkBackoffFails: Int = 0,
    val lastSparkListAtMs: Long = 0,
    val lastSparkTonightAtMs: Long = 0,
    val sparkTonightKey: String = "",
    val sparkTonightSent: Boolean = false,
    val sparkTonightChecked: Boolean = false,
    val sparkTonightNoDataLogged: Boolean = false,
    /** 今日已摸好友去重集与上次摸好友时刻。 */
    val patToday: List<String> = emptyList(),
    val lastPatAtMs: Long = 0,
    /** 出门记录对账与长任务中途降效复查节流。 */
    val lastHistorySyncAtMs: Long = 0,
    val lastPayRecheckAtMs: Long = 0,
    /** 5:00 游戏日目录结构持久化缓存。 */
    val catalogCache: PetCatalogCache? = null,

    /** 最近一次目录读数快照，只给排班编辑器选条目用。 */
    val catalog: PetCatalogSnapshot = PetCatalogSnapshot(),
) {
    fun count(key: String): Int = counters[key] ?: 0

    /**
     * 旧版本状态迁移：v1 没有 startedStoryIds/countedStoryIds，但开工时已经计过数。
     * 升级时把“正在跑的自家任务”补进台账并视为已计数，避免结算时重复 +1。
     */
    fun migrated(): PetAccountState {
        if (version >= 2) return this
        var next = copy(version = 2)
        val active = pending
        if (active != null && active.storyId.isNotEmpty() && !active.external) {
            next = next.markMine(active.storyId)
            if (active.storyId !in next.countedStoryIds) {
                next = next.copy(countedStoryIds = (next.countedStoryIds + active.storyId).takeLast(MAX_COUNTED_IDS))
            }
        }
        return next
    }

    fun bump(key: String, delta: Int = 1): PetAccountState =
        copy(counters = counters + (key to (count(key) + delta).coerceAtLeast(0)))

    fun addRewards(rewards: Map<String, Long>): PetAccountState {
        if (rewards.isEmpty()) return this
        val merged = normalizedRewards().toMutableMap()
        rewards.forEach { (k, v) ->
            if (v == 0L) return@forEach
            val clean = PetParsers.cleanRewardName(k) ?: return@forEach
            merged[clean] = (merged[clean] ?: 0L) + v
        }
        return copy(rewardsToday = merged)
    }

    /** 归一口径后的今日实收（存量脏名/变体名折回本体并滤掉不合规条目）。 */
    fun normalizedRewards(): Map<String, Long> {
        if (rewardsToday.isEmpty()) return emptyMap()
        val folded = LinkedHashMap<String, Long>()
        rewardsToday.forEach { (k, v) ->
            if (v == 0L) return@forEach
            val clean = PetParsers.cleanRewardName(k) ?: return@forEach
            folded[clean] = (folded[clean] ?: 0L) + v
        }
        return folded
    }

    /** 是否已有今日起始金币基线（兼容旧存档 dayStartGold==0 且未观测过的情况）。 */
    fun hasGoldBaseline(): Boolean =
        dayStartGold > 0L || (dayStartGold == 0L && (valuesAtMs > 0L || lastObservedGold > 0L))

    /** 对外暴露的今日起始金币；-1 表示今天尚未读到过（对齐 Autoqqpet）。 */
    fun effectiveGoldStart(): Long = if (hasGoldBaseline()) dayStartGold else -1L

    /** 今日金币净变化；尚未建立基线或未观测到余额时为 0（对齐 Autoqqpet）。 */
    fun goldDelta(endGold: Long = values.gold.roundToLong()): Long {
        val start = effectiveGoldStart()
        val hasObservedNow = valuesAtMs > 0L || lastObservedGold > 0L || endGold > 0L
        return if (start >= 0L && endGold >= 0L && hasObservedNow) endGold - start else 0L
    }

    fun addEvent(event: PetTimelineEvent): PetAccountState =
        copy(timeline = (timeline + event).takeLast(MAX_TIMELINE))

    /** 按 storyId 只计一次：返回 (新状态, 是否真的计入)。 */
    fun countTaskOnce(storyId: String, kind: String, minutes: Int): Pair<PetAccountState, Boolean> {
        if (storyId.isEmpty() || storyId in countedStoryIds) return this to false
        var next = bump(kind).copy(countedStoryIds = (countedStoryIds + storyId).takeLast(MAX_COUNTED_IDS))
        if (minutes > 0) {
            next = next.copy(minutesByKind = next.minutesByKind + (kind to ((next.minutesByKind[kind] ?: 0) + minutes)))
            if (kind == "study" || kind == "work") next = next.copy(fatigueMinutes = next.fatigueMinutes + minutes)
        }
        return next to true
    }

    fun inLedger(storyId: String): Boolean = storyId.isNotEmpty() && ledger.any { it.storyId == storyId }

    /** 写入统一台账（按 storyId 去重），并同步计数/分钟/疲劳，保持与现有展示接口兼容。 */
    fun upsertLedgerRow(
        storyId: String,
        kind: String,
        startMs: Long,
        durationSec: Long,
        stepId: String = "",
        stepRound: Int = scheduleRound,
        reconciled: Boolean = false,
    ): PetAccountState {
        if (storyId.isEmpty() || inLedger(storyId)) return this
        val row = PetLedgerRow(
            storyId = storyId,
            kind = kind,
            startMs = startMs,
            durationSec = durationSec.coerceAtLeast(0L),
            stepId = stepId,
            stepRound = stepRound,
            reconciled = reconciled,
        )
        val minutes = if (kind == "adventure") {
            ((durationSec + 30L) / 60L).toInt().coerceAtLeast(0)
        } else {
            ((durationSec + 59L) / 60L).toInt().coerceAtLeast(0)
        }
        val (counted, _) = countTaskOnce(storyId, kind, minutes)
        return counted.copy(ledger = (counted.ledger + row).takeLast(MAX_LEDGER_ROWS))
    }

    /** 结算被拒时标记台账行为 rejected，并回滚今日计数、分钟、疲劳及当前轮排班步进度。 */
    fun markLedgerRejected(storyId: String): PetAccountState {
        if (storyId.isEmpty()) return this
        val idx = ledger.indexOfFirst { it.storyId == storyId && !it.rejected }
        if (idx < 0) return this
        val row = ledger[idx]
        val updatedLedger = ledger.toMutableList().apply { this[idx] = row.copy(rejected = true) }
        val minutes = if (row.kind == "adventure") {
            ((row.durationSec + 30L) / 60L).toInt().coerceAtLeast(0)
        } else {
            ((row.durationSec + 59L) / 60L).toInt().coerceAtLeast(0)
        }
        var next = copy(
            ledger = updatedLedger,
            counters = counters + (row.kind to (count(row.kind) - 1).coerceAtLeast(0)),
            minutesByKind = minutesByKind + (row.kind to ((minutesByKind[row.kind] ?: 0) - minutes).coerceAtLeast(0)),
            fatigueMinutes = if (row.kind == "study" || row.kind == "work") {
                (fatigueMinutes - minutes).coerceAtLeast(0)
            } else fatigueMinutes,
        )
        if (row.stepId.isNotEmpty() && row.stepRound == scheduleRound) {
            next = next.copy(
                scheduleStepCount = next.scheduleStepCount + (row.stepId to ((next.scheduleStepCount[row.stepId] ?: 0) - 1).coerceAtLeast(0)),
                scheduleStepMinutes = next.scheduleStepMinutes + (row.stepId to ((next.scheduleStepMinutes[row.stepId] ?: 0) - minutes).coerceAtLeast(0)),
            )
        }
        return next
    }

    /** 结算补记：把未确认开工对应的台账行归属回原排班步。 */
    fun retagLedgerStep(storyId: String, stepId: String, round: Int = scheduleRound): PetAccountState {
        if (storyId.isEmpty() || stepId.isEmpty()) return this
        val idx = ledger.indexOfFirst { it.storyId == storyId && it.stepId.isEmpty() }
        if (idx < 0) return this
        val updated = ledger.toMutableList().apply {
            this[idx] = this[idx].copy(stepId = stepId, stepRound = round)
        }
        return copy(ledger = updated)
    }

    /** 排班换轮时把未完成步骤的台账行迁移到新一轮（对齐 DailyStore.retagStepRound）。 */
    fun retagStepRound(stepIds: Set<String>, nextRound: Int): PetAccountState {
        if (stepIds.isEmpty()) return this
        val updated = ledger.map { row ->
            if (!row.rejected && row.stepId in stepIds && row.stepRound == scheduleRound) {
                row.copy(stepRound = nextRound)
            } else row
        }
        return copy(ledger = updated)
    }

    fun attachLedgerRewards(storyId: String, rewards: Map<String, Long>): PetAccountState {
        if (storyId.isEmpty() || rewards.isEmpty()) return this
        val idx = ledger.indexOfFirst { it.storyId == storyId }
        if (idx < 0) return this
        val updated = ledger.toMutableList().apply { this[idx] = this[idx].copy(rewards = rewards) }
        return copy(ledger = updated)
    }

    /** 统一台账聚合某排班步在当前轮的完成次数与分钟（无台账行时回退旧计数器）。 */
    fun ledgerStepProgress(stepId: String, round: Int = scheduleRound): Pair<Int, Int>? {
        val rows = ledger.filter { !it.rejected && it.stepId == stepId && it.stepRound == round }
        if (rows.isEmpty()) return null
        val cnt = rows.size
        val mins = rows.sumOf { r ->
            if (r.kind == "adventure") ((r.durationSec + 30L) / 60L).toInt().coerceAtLeast(0)
            else ((r.durationSec + 59L) / 60L).toInt().coerceAtLeast(0)
        }
        return cnt to mins
    }

    fun isMine(storyId: String): Boolean = storyId.isNotEmpty() && storyId in startedStoryIds

    fun markMine(storyId: String): PetAccountState =
        if (storyId.isEmpty() || storyId in startedStoryIds) this
        else copy(startedStoryIds = (startedStoryIds + storyId).takeLast(MAX_STARTED_IDS))

    fun markSettled(storyId: String): PetAccountState {
        if (storyId.isEmpty() || storyId in settledStoryIds) return this
        val next = (settledStoryIds + storyId).takeLast(MAX_SETTLED_IDS)
        return copy(settledStoryIds = next)
    }

    /**
     * 冒险实收 + 到顶判定：正金币累计 adv_gold、连段清零；0 金币累计连段并喂 0 样本；
     * 有正收益后连续 30 趟 0 金币判到顶，回滚这批 0 样本并停止继续学习。
     * @return 新状态 + 本次是否刚判到顶
     */
    fun noteAdventureResult(minutes: Int, gold: Long, points: Long, nowMs: Long = 0L): Pair<PetAccountState, Boolean> {
        val dur = minutes.coerceAtLeast(1)
        val key = "a$dur"
        var next = this
        val total = if (gold > 0) count("adv_gold") + gold.toInt() else count("adv_gold")
        val streak = if (gold > 0) 0 else count("adv_nogold_streak") + 1
        next = next.copy(
            counters = next.counters + mapOf(
                "adv_gold" to total,
                "adv_nogold_streak" to streak,
            ),
        )
        var justCapped = false
        if (next.count("adv-capped") == 0 && total > 0 && streak >= ADV_NOGOLD_STREAK) {
            next = next.copy(
                counters = next.counters + ("adv-capped" to 1),
                advCapObserved = total,
            )
            next = next.rollbackAdventureZeros(dur, streak - 1)
            justCapped = true
        }
        // 未判到顶前（含 0 金币坏天气趟）照常喂样本；刚判到顶后不再喂（对齐 AutoRunner.noteAdventureGold）
        if (next.count("adv-capped") == 0) {
            next = next.learnReward(key, gold, points, 0, nowMs)
        }
        return next to justCapped
    }

    /** 到顶时把这批 0 金币样本从 a<时长> 均值里扣掉；只剩正收益样本时至少留 1 个。 */
    private fun rollbackAdventureZeros(minutes: Int, zeros: Int): PetAccountState {
        if (zeros <= 0) return this
        val key = "a${minutes.coerceAtLeast(1)}"
        val s = rewardSamples[key] ?: return this
        val n = (s.count - zeros).coerceAtLeast(if (s.gold > 0 || s.points > 0) 1 else 0)
        val newMap = when {
            n <= 0 && s.gold == 0L && s.points == 0L -> rewardSamples - key
            else -> rewardSamples + (key to s.copy(count = n))
        }
        return copy(rewardSamples = newMap)
    }

    private fun epochDay(): Long = runCatching {
        java.time.LocalDate.parse(day).toEpochDay()
    }.getOrDefault(0L)

    fun noteAdventureTrip(
        name: String,
        elapsedMs: Long,
        completed: Boolean,
        dayNumber: Long = epochDay(),
    ): PetAccountState {
        if (name.isBlank() || elapsedMs <= 0) return this
        val key = "$name|$dayNumber"
        val cur = advTripSamples[key] ?: PetTripSample()
        val merged = (advTripSamples + (key to cur.copy(
            dispatches = cur.dispatches + 1,
            completions = cur.completions + if (completed) 1 else 0,
            elapsedMs = cur.elapsedMs + elapsedMs,
        ))).entries.toList()
            .sortedBy { it.key.substringAfterLast('|').toLongOrNull() ?: 0L }
            .takeLast(96)
            .associate { it.key to it.value }
        return copy(advTripSamples = merged)
    }

    /** 7 天窗口内按名字的“每完成一趟真实耗时（分钟）”；完成样本 <3 返回 null。 */
    fun advTripMinutes(name: String, today: Long = epochDay()): Double? =
        advTripMinutesByName(today)[name]

    fun advTripMinutesByName(today: Long = epochDay()): Map<String, Double> {
        val floor = today - 6
        val sums = LinkedHashMap<String, LongArray>()
        for ((key, s) in advTripSamples) {
            val bar = key.lastIndexOf('|')
            if (bar <= 0) continue
            val dayNo = key.substring(bar + 1).toLongOrNull() ?: continue
            if (dayNo < floor || dayNo > today) continue
            val name = key.substring(0, bar)
            val a = sums.getOrPut(name) { longArrayOf(0, 0) }
            a[0] += s.completions
            a[1] += s.elapsedMs
        }
        return sums.mapNotNull { (name, a) ->
            if (a[0] >= 3) name to (a[1].toDouble() / a[0] / 60_000.0) else null
        }.toMap()
    }

    /** 记一次实收（允许 0 金币样本入账，供冒险真实 EV 计算与到顶回滚）；key 形如 w2<sub>/w2c<职业>t<时长>/h<sub>/a<时长>/s<sub>。 */
    fun learnReward(key: String, gold: Long, points: Long, attr: Long, nowMs: Long = 0L): PetAccountState {
        if (key.isBlank()) return this
        val cur = rewardSamples[key] ?: PetRewardSample()
        val updated = cur.copy(count = cur.count + 1, gold = cur.gold + gold, points = cur.points + points, attr = cur.attr + attr)
        val merged = (rewardSamples + (key to updated)).entries
            .sortedByDescending { it.value.count }
            .take(128)
            .associate { it.key to it.value }
        val history = if (nowMs > 0) {
            (rewardHistory + PetRewardPoint(
                key = key,
                count = updated.count,
                goldAvg = if (updated.count > 0) updated.gold / updated.count else 0,
                pointsAvg = if (updated.count > 0) updated.points / updated.count else 0,
                atMs = nowMs,
            )).takeLast(200)
        } else {
            rewardHistory
        }
        return copy(rewardSamples = merged, rewardHistory = history)
    }

    fun learnedGold(key: String, minSamples: Int = 2): Long? {
        val s = rewardSamples[key] ?: return null
        return if (s.count >= minSamples && s.gold > 0) s.gold / s.count else null
    }

    fun learnedGoldDouble(key: String, minSamples: Int = 2): Double? {
        val s = rewardSamples[key] ?: return null
        return if (s.count >= minSamples) s.gold.toDouble() / s.count else null
    }

    fun learnedPointsDouble(key: String, minSamples: Int = 2): Double? {
        val s = rewardSamples[key] ?: return null
        return if (s.count >= minSamples) s.points.toDouble() / s.count else null
    }

    /** 冒险在求解器里的定价期望（对齐 DailyStore.adventureEvGold）：今日 a<dur> 均值为正优先，否则回退昨日活池种子。 */
    fun adventureEvGold(durMin: Int): Double? =
        learnedGoldDouble("a${durMin.coerceAtLeast(1)}", minSamples = 2)?.takeIf { it > 0.0 }
            ?: advEvLive.takeIf { it > 0.0 }

    /** 挂一条提醒；同一 id+incident 被划掉过就不再挂。 */
    fun withAlert(id: String, text: String, nowMs: Long, level: String = "action", incident: String = ""): PetAccountState {
        val inc = incident.ifBlank { "d$day" }
        if ("$id|$inc" in dismissedAlerts) return this
        if (alerts.any { it.id == id && it.incident == inc && it.text == text }) return this
        val alert = PetAlert(id, level, text, nowMs, inc)
        return copy(alerts = (alerts.filterNot { it.id == id } + alert).takeLast(20))
    }

    /** 成功读到好友池后整体替换缓存（上限 2000）。 */
    fun withFriendMeta(uin: String, remark: String, group: String, nowMs: Long): PetAccountState {
        if (uin.isBlank()) return this
        val next = (friendMeta + (uin to PetFriendMeta(remark.trim().take(40), group.trim().take(40), nowMs)))
            .entries.toList().takeLast(2000).associate { it.key to it.value }
        return copy(friendMeta = next)
    }

    fun withFriendRoster(items: List<PetFriendRef>, nowMs: Long): PetAccountState {
        if (items.isEmpty()) return this
        val merged = items.filter { it.uin.isNotBlank() }
            .distinctBy { it.uin }
            .take(2000)
        return copy(friendRoster = merged, friendRosterAtMs = nowMs)
    }

    /** 用今天的好友火花快照替换旧快照；只保留最近 1000 行。 */
    fun withSparkFriendHistory(day: String, rows: List<PetSparkFriendHistory>): PetAccountState =
        copy(sparkFriendHistory = (sparkFriendHistory.filterNot { it.day == day } + rows).takeLast(1000))

    fun clearAlert(id: String): PetAccountState = copy(alerts = alerts.filterNot { it.id == id })

    fun dismissAlert(id: String): PetAccountState {
        val current = alerts.firstOrNull { it.id == id } ?: return this
        return copy(
            alerts = alerts.filterNot { it.id == id },
            dismissedAlerts = (dismissedAlerts + "${id}|${current.incident}").takeLast(200),
        )
    }

    /** 生成当日日报（控制台「诊断/昨日」使用）。 */
    fun report(endGold: Long = lastObservedGold): PetDayReport {
        val study = count("study")
        val work = count("work")
        val adventure = count("adventure")
        val start = effectiveGoldStart()
        val goldDelta = if (start >= 0L && endGold >= 0L) endGold - start else 0L
        val cleanRewards = normalizedRewards()
        val parts = ArrayList<String>()
        if (study > 0) parts += "学习${study}次/${minutesByKind["study"] ?: 0}分"
        if (work > 0) parts += "打工${work}次/${minutesByKind["work"] ?: 0}分"
        if (adventure > 0) parts += "冒险${adventure}次/${minutesByKind["adventure"] ?: 0}分"
        if (count("pk") > 0) parts += "PK${count("pk")}场(${count("pk_win")}胜${count("pk_loss")}负)"
        parts += "金币${if (goldDelta >= 0) "+" else ""}$goldDelta"
        return PetDayReport(
            day = day,
            study = study,
            work = work,
            adventure = adventure,
            pk = count("pk"),
            pkWin = count("pk_win"),
            pkLoss = count("pk_loss"),
            pkWinRate = run {
                val total = count("pk_win") + count("pk_loss")
                if (total == 0) 0 else (count("pk_win") * 100 / total)
            },
            studyMinutes = minutesByKind["study"] ?: 0,
            workMinutes = minutesByKind["work"] ?: 0,
            adventureMinutes = minutesByKind["adventure"] ?: 0,
            fatigueMinutes = fatigueMinutes,
            goldStart = start,
            goldEnd = endGold,
            goldDelta = goldDelta,
            rewards = cleanRewards,
            hires = count("hire"),
            friendCare = count("friend_care"),
            oneClick = count("friend_oneclick"),
            coinBags = count("coin_bag"),
            sparks = count("spark"),
            recalls = count("recall"),
            errors = count("error"),
            summary = parts.joinToString(" · "),
        )
    }

    /**
     * 跨天滚动：保留身份、进行中的任务与当日已结算集合，清零计数器/当日奖励/失败冷却/疲劳。
     * [currentGold] 是滚动时刻的余额，作为新一天的起始基线。
     */
    fun rolledTo(day: String, nowMs: Long, currentGold: Long = lastObservedGold, buildReport: Boolean = true): PetAccountState {
        if (this.day == day) return this
        val previousReport = if (buildReport) report(currentGold) else null
        val oldCapped = count("adv-capped") > 0
        val advTrips = count("adventure")
        val liveTrips = if (oldCapped) (advTrips - count("adv_nogold_streak")).coerceAtLeast(0) else advTrips
        val advSeed = if (count("adv_gold") > 0 && liveTrips >= 10) {
            count("adv_gold").toDouble() / liveTrips
        } else {
            advEvLive
        }
        val hasStartGold = valuesAtMs > 0L || currentGold > 0L
        val nextStartGold = if (hasStartGold) currentGold.coerceAtLeast(0L) else -1L
        val nextCurve = if (hasStartGold) listOf(PetGoldPoint(nowMs, currentGold.coerceAtLeast(0L))) else emptyList()
        return copy(
            day = day,
            valuesAtMs = 0,
            dayStartGold = nextStartGold,
            lastObservedGold = currentGold.coerceAtLeast(0),
            goldCurve = nextCurve,
            moduleSpendGold = 0,
            selfSpendSinceObserved = 0,
            startedStoryIds = emptyList(),
            countedStoryIds = emptyList(),
            startClaim = null,
            hiredNoticeBinds = emptyMap(),
            lastHiredPollAtMs = 0,
            recallNotifiedStoryId = "",
            counters = emptyMap(),
            rewardsToday = emptyMap(),
            claimedCoinBags = emptyList(),
            feedBanUntilMs = 0,
            bathBanUntilMs = 0,
            feedFailCount = 0,
            bathFailCount = 0,
            fatigueMinutes = 0,
            hiresToday = 0,
            activeHire = null,
            alerts = emptyList(),
            dismissedAlerts = emptyList(),
            sparkRoster = emptyList(),
            sparkPokedToday = emptyList(),
            sparkSkipToday = emptyList(),
            patToday = emptyList(),
            lastPatAtMs = 0,
            ledger = emptyList(),
            unconfirmedIntent = null,
            hireBonusCaps = emptyMap(),
            payFirstRateX100 = emptyMap(),
            fatigueTextSubs = emptyMap(),
            sparkTonightKey = "",
            sparkTonightSent = false,
            sparkTonightChecked = false,
            sparkTonightNoDataLogged = false,
            lastSparkTonightAtMs = 0,
            lastHistorySyncAtMs = 0,
            lastPayRecheckAtMs = 0,
            rewardHistory = emptyList(),
            shortAdvLastSentAtMs = 0,
            shortAdvFails = 0,
            shortAdvBackoffUntilMs = 0,
            lastTaskEndAtMs = 0,
            advEvLive = advSeed,
            rewardSamples = rewardSamples.filterKeys { !it.matches(Regex("a\\d+")) },
            sparkRosterAtMs = 0,
            minutesByKind = emptyMap(),
            timeline = emptyList(),
            scheduleCursor = 0,
            scheduleRound = 0,
            scheduleStepCount = emptyMap(),
            scheduleStepMinutes = emptyMap(),
            scheduleFinished = false,
            yesterdayReport = previousReport ?: yesterdayReport,
            reportHistory = if (previousReport == null) reportHistory else {
                (reportHistory.filterNot { it.day == previousReport.day } + previousReport)
                    .sortedBy { it.day }
                    .takeLast(30)
            },
            nextWakeAtMs = 0,
            lastFriendCycleAtMs = 0,
            lastFriendCareAtMs = 0,
            lastSparkAtMs = 0,
            lastNoticePollAtMs = 0,
            lastNoticeAtMs = 0,
            lastMailCheckAtMs = 0,
            windowWrappedDay = "",
            consecutiveFailures = 0,
            lastAction = "跨天重置 ${this.day}→$day @$nowMs",
        ).compacted()
    }

    /**
     * 长期运行容量兜底裁剪：将所有集合字段收敛到安全硬上限，防止单账号 JSON 体积无限膨胀。
     * 若全部字段已在上限内则直接返回 this（零分配）。
     */
    fun compacted(): PetAccountState {
        val withinBounds =
            settledStoryIds.size <= MAX_SETTLED_IDS &&
                startedStoryIds.size <= MAX_STARTED_IDS &&
                countedStoryIds.size <= MAX_COUNTED_IDS &&
                claimedCoinBags.size <= MAX_CLAIMED_BAGS &&
                timeline.size <= MAX_TIMELINE &&
                goldCurve.size <= MAX_GOLD_CURVE_POINTS &&
                ledger.size <= MAX_LEDGER_ROWS &&
                pkHistory.size <= MAX_PK_HISTORY &&
                pkExcludedUins.size <= MAX_PK_EXCLUDED &&
                alerts.size <= MAX_ALERTS &&
                dismissedAlerts.size <= MAX_DISMISSED_ALERTS &&
                rewardSamples.size <= MAX_REWARD_SAMPLES &&
                rewardHistory.size <= MAX_REWARD_HISTORY &&
                advTripSamples.size <= MAX_ADV_TRIP_SAMPLES &&
                friendRoster.size <= MAX_FRIEND_ROSTER &&
                friendMeta.size <= MAX_FRIEND_META &&
                sparkRoster.size <= MAX_SPARK_ROSTER &&
                sparkLastPokedDay.size <= MAX_SPARK_LAST_POKED &&
                sparkHistory.size <= MAX_SPARK_HISTORY &&
                sparkFriendHistory.size <= MAX_SPARK_FRIEND_HISTORY &&
                reportHistory.size <= MAX_REPORT_HISTORY
        if (withinBounds) return this
        return copy(
            settledStoryIds = settledStoryIds.takeLast(MAX_SETTLED_IDS),
            startedStoryIds = startedStoryIds.takeLast(MAX_STARTED_IDS),
            countedStoryIds = countedStoryIds.takeLast(MAX_COUNTED_IDS),
            claimedCoinBags = claimedCoinBags.takeLast(MAX_CLAIMED_BAGS),
            timeline = timeline.takeLast(MAX_TIMELINE),
            goldCurve = goldCurve.takeLast(MAX_GOLD_CURVE_POINTS),
            ledger = ledger.takeLast(MAX_LEDGER_ROWS),
            pkHistory = pkHistory.takeLast(MAX_PK_HISTORY),
            pkExcludedUins = pkExcludedUins.takeLast(MAX_PK_EXCLUDED),
            alerts = alerts.takeLast(MAX_ALERTS),
            dismissedAlerts = dismissedAlerts.takeLast(MAX_DISMISSED_ALERTS),
            rewardSamples = if (rewardSamples.size <= MAX_REWARD_SAMPLES) rewardSamples else rewardSamples.entries.toList().takeLast(MAX_REWARD_SAMPLES).associate { it.key to it.value },
            rewardHistory = rewardHistory.takeLast(MAX_REWARD_HISTORY),
            advTripSamples = if (advTripSamples.size <= MAX_ADV_TRIP_SAMPLES) advTripSamples else advTripSamples.entries.toList().takeLast(MAX_ADV_TRIP_SAMPLES).associate { it.key to it.value },
            friendRoster = friendRoster.take(MAX_FRIEND_ROSTER),
            friendMeta = if (friendMeta.size <= MAX_FRIEND_META) friendMeta else friendMeta.entries.toList().takeLast(MAX_FRIEND_META).associate { it.key to it.value },
            sparkRoster = sparkRoster.take(MAX_SPARK_ROSTER),
            sparkLastPokedDay = if (sparkLastPokedDay.size <= MAX_SPARK_LAST_POKED) sparkLastPokedDay else sparkLastPokedDay.entries.toList().takeLast(MAX_SPARK_LAST_POKED).associate { it.key to it.value },
            sparkHistory = sparkHistory.takeLast(MAX_SPARK_HISTORY),
            sparkFriendHistory = sparkFriendHistory.takeLast(MAX_SPARK_FRIEND_HISTORY),
            reportHistory = reportHistory.takeLast(MAX_REPORT_HISTORY),
        )
    }

    companion object {
        const val MAX_SETTLED_IDS = 200
        const val MAX_CLAIMED_BAGS = 100
        const val MAX_TIMELINE = 60
        const val MAX_STARTED_IDS = 100
        const val MAX_COUNTED_IDS = 100
        const val MAX_GOLD_CURVE_POINTS = 160
        const val MAX_LEDGER_ROWS = 300
        const val MAX_PK_HISTORY = 50
        const val MAX_PK_EXCLUDED = 500
        const val MAX_ALERTS = 20
        const val MAX_DISMISSED_ALERTS = 200
        const val MAX_REWARD_SAMPLES = 128
        const val MAX_REWARD_HISTORY = 200
        const val MAX_ADV_TRIP_SAMPLES = 96
        const val MAX_FRIEND_ROSTER = 2000
        const val MAX_FRIEND_META = 2000
        const val MAX_SPARK_ROSTER = 1000
        const val MAX_SPARK_LAST_POKED = 1000
        const val MAX_SPARK_HISTORY = 60
        const val MAX_SPARK_FRIEND_HISTORY = 500
        const val MAX_REPORT_HISTORY = 30
    }
}
