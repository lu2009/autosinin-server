package io.github.luna.autosinin.server.pet

/**
 * 疲劳/实收监控（原 `optimizer/PayMonitor.kt` 的纯逻辑子集）。
 *
 * 目录报酬本身已经是服务器按疲劳下调后的读数，所以不做“比峰值剔档”，只保留：
 *  - 结算实收相对开工预期的降幅判定（展示/提醒用）；
 *  - 学工累计满 8 小时判整体疲劳（触发提醒，排班则交给用户自己的 PAY_TIRED 规则）。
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
