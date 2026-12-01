package io.github.luna.autosinin.server.pet

/**
 * 金币基线校正（迁移自 `pet/GoldBaseline.kt`，纯逻辑）：
 * 用户手动消费会把余额拉低，若不校正，求解器会把用户消费当成当日亏损并偏离去赚钱。
 * 口径：先用“模块自己的支出”解释跌幅，解释不了的差额视为非模块支出，等额下调起始基线。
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
