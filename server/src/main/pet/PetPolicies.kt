package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.Attr
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** 好友互动/PK/代照顾名单过滤（原 FriendPolicy 的白/黑名单口径）。 */
object FriendLists {
    fun allows(uin: String, list: Collection<String>, mode: String): Boolean =
        if (list.isEmpty()) true else if (mode == "wl") uin in list else uin !in list
}

/**
 * 学习/打工鼓励节奏（原 `EncouragePlan`）：
 * 第 1 次开工后立刻发，其余按 20 秒间隔在任务进行中补发；服务器拒绝就停。
 */
object EncouragePlan {
    const val GAP_MS = 20_000L

    fun left(target: Int, done: Int): Int = (target - done).coerceAtLeast(0)

    fun due(target: Int, done: Int, lastAtMs: Long, nowMs: Long): Boolean =
        left(target, done) > 0 && (lastAtMs <= 0L || nowMs - lastAtMs >= GAP_MS)

    fun nextAt(target: Int, done: Int, lastAtMs: Long): Long =
        if (left(target, done) <= 0) Long.MAX_VALUE else maxOf(lastAtMs + GAP_MS, 0L)
}

/**
 * 冒险金币池深估计（原 `AutoRunner.solverInput` 的 `poolLeft`）：
 * 最近一次到顶观测优先，没观测过用 2026-10-16 实测 5375 作先验；
 * 未判到顶前至少留一批（ADV_BATCH 趟）期望金币作试探余量，不能因为估算减到 0 就停派。
 */
object PetAdventurePool {
    const val DEFAULT_CAP = 5375

    fun left(capObserved: Int, advGold: Int, capped: Boolean, maxEvGold: Double): Double {
        if (capped) return 0.0
        val cap = capObserved.takeIf { it > 0 } ?: DEFAULT_CAP
        val probeFloor = maxEvGold.coerceAtLeast(0.0) * PetOptimalPlanner.ADV_BATCH
        return maxOf((cap - advGold).toDouble(), probeFloor)
    }
}

/** 均衡学习轮转（原 `optimizer/StudyRotation.kt`）：力量→智力→魅力，指针跨天保留。 */
object StudyRotation {
    val ORDER: List<Attr> = listOf(Attr.STRENGTH, Attr.INTEL, Attr.CHARM)

    fun attrAt(index: Int): Attr = ORDER[((index % ORDER.size) + ORDER.size) % ORDER.size]

    fun orderFrom(index: Int): List<Attr> = ORDER.indices.map { attrAt(index + it) }

    fun resolve(index: Int, available: Set<Attr>): Attr =
        orderFrom(index).firstOrNull { it in available } ?: attrAt(index)

    fun indexAfter(index: Int, used: Attr): Int =
        if (used in ORDER) (ORDER.indexOf(used) + 1) % ORDER.size else index
}

/**
 * 金币基线校正（迁移自 `pet/GoldBaseline.kt`，纯逻辑）：
 * 用户手动消费会把余额拉低，若不校正，求解器会把用户消费当成当日亏损并偏离去赚钱。
 */
object PetGoldBaseline {
    data class Result(val newStart: Long, val unexplained: Long)

    fun adjusted(start: Long, last: Long, selfSpend: Long, observed: Long): Result {
        val drop = last - observed
        if (drop <= 0) return Result(start, 0)
        val unexplained = drop - minOf(selfSpend.coerceAtLeast(0), drop)
        if (unexplained <= 0) return Result(start, 0)
        return Result((start - unexplained).coerceAtLeast(0), unexplained)
    }
}

/**
 * 疲劳/实收监控（原 `optimizer/PayMonitor.kt` 的纯逻辑子集）。
 */
object PetPayMonitor {
    const val DROP_PCT = 5
    const val FATIGUE_CAP_MIN = 480

    /** @return 人读说明；null=没降或不可比。 */
    fun settlementDrop(kind: String, expected: Int, actual: Int): String? {
        if (expected <= 0 || actual <= 0) return null
        val drop = (expected - actual) * 100 / expected
        return if (drop >= DROP_PCT && expected - actual >= 1) {
            "实收 $actual < 预期 $expected（降 $drop%）"
        } else {
            null
        }
    }

    fun overallTired(fatigueMinutes: Int, cap: Int = FATIGUE_CAP_MIN): Boolean = fatigueMinutes >= cap
}

/**
 * 短冒险节奏（原 `optimizer/ShortAdventurePace.kt`）：
 * 两次短冒险之间至少隔 [gapMs]；连续失败/未确认按 1→2→4→8→16→30 分钟退避，成功清零。
 */
object ShortAdventurePace {
    const val SHORT_ADV_SEC = 300L

    fun waitMs(state: PetAccountState, nowMs: Long, gapMs: Long): Long {
        val byGap = if (state.shortAdvLastSentAtMs > 0 && gapMs > 0) {
            state.shortAdvLastSentAtMs + gapMs - nowMs
        } else {
            0L
        }
        val byBackoff = if (state.shortAdvBackoffUntilMs > nowMs) state.shortAdvBackoffUntilMs - nowMs else 0L
        return maxOf(byGap, byBackoff, 0L)
    }

    fun noteSent(state: PetAccountState, nowMs: Long): PetAccountState =
        state.copy(shortAdvLastSentAtMs = nowMs)

    fun noteOk(state: PetAccountState): PetAccountState =
        state.copy(shortAdvFails = 0, shortAdvBackoffUntilMs = 0L)

    fun noteFail(state: PetAccountState, nowMs: Long): PetAccountState {
        val fails = state.shortAdvFails + 1
        return state.copy(
            shortAdvFails = fails,
            shortAdvBackoffUntilMs = nowMs + backoffMs(fails),
        )
    }

    fun backoffMs(fails: Int): Long =
        if (fails <= 0) 0L else (60_000L shl (fails - 1).coerceIn(0, 5)).coerceAtMost(30 * 60_000L)
}

/**
 * 暂停闸（原 `optimizer/PauseGate.kt` 的服务端版）：夜间时段暂停。
 */
object PetPauseGate {
    fun inWindow(t: LocalTime, startMin: Int, endMin: Int): Boolean {
        val m = t.hour * 60 + t.minute
        val start = startMin.coerceIn(0, 1439)
        val end = endMin.coerceIn(0, 1439)
        return when {
            start < end -> m >= start && m < end
            start > end -> m >= start || m < end
            else -> false
        }
    }

    /** 命中返回需要休眠的毫秒数；未命中 null。 */
    fun armMs(nowMs: Long, zone: ZoneId, startMin: Int, endMin: Int): Long? {
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        if (!inWindow(now.toLocalTime(), startMin, endMin)) return null
        val end = endMin.coerceIn(0, 1439)
        var endAt = now.toLocalDate().atTime(end / 60, end % 60)
        if (!endAt.isAfter(now.toLocalDateTime())) endAt = endAt.plusDays(1)
        return Duration.between(now.toLocalDateTime(), endAt).toMillis().coerceAtLeast(1_000L)
    }
}

/**
 * 原 `optimizer/DayPlanner.kt` 的 rate 公式（纯函数）。
 */
object PetDayRate {
    const val GOLD_PER_ATTR = 40.0
    const val POINTS_VALUE = 0.2
    const val ADVENTURE_BASELINE = 0.5
    const val STAMINA_WEIGHT = 0.1
    const val CLEAN_WEIGHT = 0.04

    fun costOf(stamina: Int, clean: Int): Double = stamina * STAMINA_WEIGHT + clean * CLEAN_WEIGHT

    fun courseRate(c: CourseInfo, factor: Double = 1.0): Double =
        if (c.durationMin <= 0) 0.0 else c.attrGain * factor * 60.0 / c.durationMin - costOf(c.staminaCost, c.cleanCost)

    fun jobValue(j: JobInfo): Double =
        (if (j.incomeKnown) j.income / GOLD_PER_ATTR else 0.0) + j.points * POINTS_VALUE

    fun jobRate(j: JobInfo, factor: Double = 1.0): Double =
        if (j.durationMin <= 0) 0.0 else jobValue(j) * factor * 60.0 / j.durationMin - costOf(j.staminaCost, j.cleanCost)

    fun adventureValue(a: AdventureInfo): Double {
        val known = (if (a.incomeKnown) a.income / GOLD_PER_ATTR else 0.0) + a.attrGain + a.points * POINTS_VALUE
        return maxOf(known, ADVENTURE_BASELINE)
    }

    const val FATIGUE_CAP_MIN = 480
    const val CROSS_PENALTY = 0.25

    /** 跨 8 小时疲劳线折算系数（对齐原版 DayPlanner.crossFactor）。 */
    fun crossFactor(durationMin: Int, fatigueMin: Int): Double {
        if (durationMin <= 0) return 1.0
        val remaining = (FATIGUE_CAP_MIN - fatigueMin).coerceAtLeast(0)
        val within = remaining.coerceAtMost(durationMin)
        if (within >= durationMin) return 1.0
        return (within + (durationMin - within) * CROSS_PENALTY) / durationMin
    }

    /** [learnedTripMinutes] = 该冒险名字实测“每完成一趟真实耗时”；没有则回退名义时长。 */
    fun adventureRate(a: AdventureInfo, learnedTripMinutes: Double? = null): Double {
        val nominal = if (a.durationSec > 0) a.durationSec / 60.0 else a.durationMin.toDouble()
        val minutes = learnedTripMinutes?.takeIf { it > 0 } ?: nominal
        return if (minutes <= 0.0) 0.0 else adventureValue(a) * 60.0 / minutes - costOf(a.staminaCost, a.cleanCost)
    }
}
