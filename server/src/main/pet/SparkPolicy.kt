package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.LikeVisitor
import io.github.luna.autosinin.protocol.pet.SparkEntry
import io.github.luna.autosinin.protocol.pet.SparkStage

/** 火花名册排序/提醒（原 `pet/SparkPolicy.kt` 的纯函数子集）。 */
object SparkPolicy {
    const val CLEAR_DAYS = 7
    const val REMIND_GAP = 5

    /** 名单模式：空名单两种模式都不限；wl 只允许名单内，bl 排除名单内。 */
    fun allows(uin: String, list: Set<String>, mode: String): Boolean =
        if (list.isEmpty()) true else if (mode == "wl") uin in list else uin !in list

    fun dailyTargets(
        roster: Collection<String>,
        blacklist: Set<String>,
        pokedToday: Set<String>,
        selfUin: String,
        sparks: List<SparkEntry> = emptyList(),
        skipToday: Set<String> = emptySet(),
        lastPokedDay: Map<String, Int> = emptyMap(),
        mode: String = "bl",
    ): List<String> {
        val byUin = sparks.associateBy { it.uin }
        val base = roster.asSequence().map { it.trim() }
            .filter { it.isNotEmpty() && it.all(Char::isDigit) }.distinct()
            .filter {
                it != selfUin && allows(it, blacklist, mode) && it !in pokedToday &&
                    it !in skipToday && byUin[it]?.pokedToday != true
            }
            .toList()
        val order = base.withIndex().associate { it.value to it.index }
        return base.sortedWith(
            compareBy<String> {
                when (byUin[it]?.stage) {
                    SparkStage.REKINDLE -> 0
                    SparkStage.LIT -> 1
                    else -> 2
                }
            }
                .thenByDescending { u ->
                    byUin[u]?.let { if (it.stage == SparkStage.REKINDLE) it.gapDays else it.days } ?: -1
                }
                .thenByDescending { lastPokedDay[it] ?: Int.MIN_VALUE }
                .thenBy { order[it] ?: 0 },
        )
    }

    fun returnTargets(
        enabled: Boolean,
        visitors: List<LikeVisitor>,
        roster: Set<String>,
        blacklist: Set<String>,
        pokedToday: Set<String>,
        selfUin: String,
        dailyOn: Boolean = true,
        mode: String = "bl",
    ): List<String> = if (!enabled) emptyList() else
        visitors.filter { it.today }.map { it.uin }.distinct()
            .filter {
                it.isNotEmpty() && it != selfUin && (!dailyOn || it !in roster) &&
                    allows(it, blacklist, mode) && it !in pokedToday
            }

    fun atRisk(sparks: List<SparkEntry>, blacklist: Set<String>, mode: String = "bl"): List<SparkEntry> =
        sparks.filter {
            allows(it.uin, blacklist, mode) && it.stage == SparkStage.REKINDLE &&
                (it.gapDays < 0 || it.gapDays >= REMIND_GAP)
        }

    fun daysLeft(e: SparkEntry): Int = if (e.gapDays < 0) -1 else (CLEAR_DAYS - e.gapDays).coerceAtLeast(0)

    fun progress(
        roster: Collection<String>,
        blacklist: Set<String>,
        pokedToday: Set<String>,
        selfUin: String,
        mode: String = "bl",
    ): Pair<Int, Int> {
        val target = roster.filter { it.isNotEmpty() && it != selfUin && allows(it, blacklist, mode) }.toSet()
        return target.count { it in pokedToday } to target.size
    }

    fun names(nicks: List<String>, max: Int = 3): String =
        nicks.take(max).joinToString("、") + if (nicks.size > max) " 等 ${nicks.size} 人" else ""
}
