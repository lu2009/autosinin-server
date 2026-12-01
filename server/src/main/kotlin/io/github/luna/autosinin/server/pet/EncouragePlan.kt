package io.github.luna.autosinin.server.pet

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
