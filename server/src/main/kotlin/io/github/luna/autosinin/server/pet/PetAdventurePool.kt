package io.github.luna.autosinin.server.pet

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
