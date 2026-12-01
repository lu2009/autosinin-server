package io.github.luna.autosinin.server.pet

/**
 * 原 `optimizer/DayPlanner.kt` 的 rate 公式（纯函数）：
 * 学习/打工统一折算成“目标属性等效/小时”，再扣体力/清洁成本；
 * 打工金币按 [GOLD_PER_ATTR] 折算、工分按 [POINTS_VALUE]；冒险至少按 [ADVENTURE_BASELINE] 计价，
 * 实际耗时优先用按名字学到的“每完成一趟真实耗时”。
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

    /** [learnedTripMinutes] = 该冒险名字实测“每完成一趟真实耗时”；没有则回退名义时长。 */
    fun adventureRate(a: AdventureInfo, learnedTripMinutes: Double? = null): Double {
        val nominal = if (a.durationSec > 0) a.durationSec / 60.0 else a.durationMin.toDouble()
        val minutes = learnedTripMinutes?.takeIf { it > 0 } ?: nominal
        return if (minutes <= 0.0) 0.0 else adventureValue(a) * 60.0 / minutes - costOf(a.staminaCost, a.cleanCost)
    }
}
