package io.github.luna.autosinin.server.pet

import kotlinx.serialization.Serializable

/** 决策目标（对应原项目 `AutoGoal`）。 */
@Serializable
enum class PetGoal {
    GOLD,
    POINTS,
    ATTR,
}

/** 冲榜模式：关闭 / 冲工分榜 / 冲学分榜（开启后不受疲劳刹车限制）。 */
@Serializable
enum class PetRankMode {
    OFF,
    WORK_POINTS,
    STUDY_CREDITS,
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
    /** 冲榜模式：OFF=关闭，WORK_POINTS=工分榜最大化，STUDY_CREDITS=学分榜最大化（均不受疲劳限制）。 */
    val rankMode: PetRankMode = PetRankMode.OFF,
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
    /** 每日白捡：看广告领「每日广告免费福利」（rewardType 61）。默认关，由用户按需开启。 */
    val adGiftOn: Boolean = false,
    /** 打工结算后自动领取结算页广告金币（rewardType 60）。默认关，由用户按需开启。 */
    val adCoinOn: Boolean = false,
    /** 历史广告补领每次扫描《出门记录》条数（0 = 不限，默认 500，范围 0..2000）。 */
    val adSweepMax: Int = 500,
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
        soapPrice = soapPrice.coerceIn(1, 999),
        biscuitPrice = biscuitPrice.coerceIn(1, 999),
        maxCareActionsPerCycle = maxCareActionsPerCycle.coerceIn(1, 30),
        advMode = if (advMode in setOf("auto", "mix", "work", "only", "custom")) advMode else "auto",
        preferCareerType = preferCareerType.coerceAtLeast(0L),
        hireMaxPerDay = hireMaxPerDay.coerceAtLeast(-1),
        hireProbeLimit = hireProbeLimit.coerceIn(1, 20),
        careerProbeLimit = careerProbeLimit.coerceIn(1, 12),
        maxWorkPerDay = maxWorkPerDay.coerceAtLeast(-1),
        maxStudyPerDay = maxStudyPerDay.coerceAtLeast(-1),
        maxAdventurePerDay = maxAdventurePerDay.coerceAtLeast(-1),
        encourageTimes = encourageTimes.coerceIn(0, 10),
        studyBrake = if (studyBrake in setOf("none", "full", "no10")) studyBrake else "no10",
        settleGraceSeconds = settleGraceSeconds.coerceIn(0, 300),
        recallAtProgress = recallAtProgress.coerceIn(0.0, 1.0),
        recallMode = if (recallMode == "immediate") "immediate" else "best_split",
        windowWrapUpMinutes = windowWrapUpMinutes.coerceIn(0, 120),
        reserveGold = reserveGold.coerceAtLeast(0),
        dailySpendCapGold = dailySpendCapGold.coerceAtLeast(1),
        attrLossBudget = attrLossBudget.coerceAtLeast(0),
        adventureEvGoldHint = adventureEvGoldHint.coerceAtLeast(0),
        friendCareMaxPerDay = friendCareMaxPerDay.coerceAtLeast(-1),
        friendCareFloor = friendCareFloor.coerceIn(0, 100),
        friendOneClickMaxPerDay = friendOneClickMaxPerDay.coerceAtLeast(-1),
        sparkPerRound = sparkPerRound.coerceIn(1, 50),
        sparkMaxPerDay = sparkMaxPerDay.coerceAtLeast(-1),
        sparkTonightAtMin = sparkTonightAtMin.coerceIn(0, 1439),
        diaryLikeTailDays = diaryLikeTailDays.coerceIn(1, 7),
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
        adSweepMax = adSweepMax.coerceIn(0, 2000),
        schedule = schedule.sanitizedSchedule(),
    )
}

