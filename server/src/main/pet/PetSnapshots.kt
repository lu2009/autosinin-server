package io.github.luna.autosinin.server.pet

import kotlinx.serialization.Serializable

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

internal const val ADV_NOGOLD_STREAK = 30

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
    val courses: List<PetCatalogCacheEntry> = emptyList(),
    val careers: List<PetCareerRef> = emptyList(),
    val jobsByCareer: Map<Long, PetCareerJobsCache> = emptyMap(),
    val lastRejectCode: Int = 0,
    val lastRejectAtMs: Long = 0L,
)

/** 历史结算广告补领进度快照（1:1 对齐原项目 AdSweepState.Progress）。 */
@Serializable
data class PetAdSweepProgress(
    val running: Boolean = false,
    val scanned: Int = 0,
    val total: Int = 0,
    val done: Int = 0,
    val ok: Int = 0,
    val refused: Int = 0,
    val failed: Int = 0,
    val skippedDone: Int = 0,
    val pending: Int = 0,
    val scanAt: Long = 0L,
    val current: String = "",
    val stop: String = "",
    val startedAt: Long = 0L,
    val endedAt: Long = 0L,
)
