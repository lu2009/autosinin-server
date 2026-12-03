package io.github.luna.autosinin.server.pet

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 宠物读写包统计与网络健康判定（移植自原项目 `IoStats.kt` + `NetHealth`）：
 *  - 读成功/失败与写空回包/超时分开计数；
 *  - 仅读请求全挂且连续 [threshold] 轮才判网络/会话断连（写空回包绝不计入断连）。
 */
object PetIoStats {
    data class Snap(
        val readOk: Int = 0,
        val readFail: Int = 0,
        val writeOk: Int = 0,
        val writeEmpty: Int = 0,
        val writeTimeout: Int = 0,
    ) {
        operator fun minus(o: Snap): Snap = Snap(
            readOk - o.readOk,
            readFail - o.readFail,
            writeOk - o.writeOk,
            writeEmpty - o.writeEmpty,
            writeTimeout - o.writeTimeout,
        )
    }

    private val readOk = AtomicInteger(0)
    private val readFail = AtomicInteger(0)
    private val writeOk = AtomicInteger(0)
    private val writeEmpty = AtomicInteger(0)
    private val writeTimeout = AtomicInteger(0)

    fun noteReadOk() { readOk.incrementAndGet() }
    fun noteReadFail() { readFail.incrementAndGet() }
    fun noteWriteOk() { writeOk.incrementAndGet() }
    fun noteWriteEmpty() { writeEmpty.incrementAndGet() }
    fun noteWriteTimeout() { writeTimeout.incrementAndGet() }

    fun snap(): Snap = Snap(readOk.get(), readFail.get(), writeOk.get(), writeEmpty.get(), writeTimeout.get())
}

class PetNetHealth(private val threshold: Int = 2) {
    private val failsByUin = ConcurrentHashMap<String, AtomicInteger>()
    private val staleAtByUin = ConcurrentHashMap<String, AtomicLong>()

    fun recordRound(uin: String, bad: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean {
        val f = failsByUin.computeIfAbsent(uin) { AtomicInteger(0) }
        val s = staleAtByUin.computeIfAbsent(uin) { AtomicLong(0L) }
        if (!bad) {
            f.set(0)
            s.set(0L)
            return false
        }
        val n = f.incrementAndGet()
        if (n >= threshold && s.get() == 0L) {
            s.set(nowMs)
            return true
        }
        return false
    }

    fun staleAt(uin: String): Long = staleAtByUin[uin]?.get() ?: 0L
}

/**
 * 宠物性能可观测计数器（DP 求解命中/耗时 + SQLite 状态写盘次数/耗时），
 * 支持在单轮巡检前后做快照差值，零侵入输出到任务流水日志。
 */
object PetPerfStats {
    data class Snap(
        val dpCacheHits: Long = 0L,
        val dpCacheMisses: Long = 0L,
        val dpSolveMs: Long = 0L,
        val stateWrites: Long = 0L,
        val stateWriteMs: Long = 0L,
    ) {
        operator fun minus(o: Snap): Snap = Snap(
            dpCacheHits = (dpCacheHits - o.dpCacheHits).coerceAtLeast(0L),
            dpCacheMisses = (dpCacheMisses - o.dpCacheMisses).coerceAtLeast(0L),
            dpSolveMs = (dpSolveMs - o.dpSolveMs).coerceAtLeast(0L),
            stateWrites = (stateWrites - o.stateWrites).coerceAtLeast(0L),
            stateWriteMs = (stateWriteMs - o.stateWriteMs).coerceAtLeast(0L),
        )
    }

    private val dpCacheHits = AtomicLong(0L)
    private val dpCacheMisses = AtomicLong(0L)
    private val dpSolveMs = AtomicLong(0L)
    private val stateWrites = AtomicLong(0L)
    private val stateWriteMs = AtomicLong(0L)

    fun recordDpHit() { dpCacheHits.incrementAndGet() }

    fun recordDpSolve(elapsedMs: Long) {
        dpCacheMisses.incrementAndGet()
        dpSolveMs.addAndGet(elapsedMs.coerceAtLeast(0L))
    }

    fun recordStateWrite(elapsedMs: Long) {
        stateWrites.incrementAndGet()
        stateWriteMs.addAndGet(elapsedMs.coerceAtLeast(0L))
    }

    fun snap(): Snap = Snap(
        dpCacheHits = dpCacheHits.get(),
        dpCacheMisses = dpCacheMisses.get(),
        dpSolveMs = dpSolveMs.get(),
        stateWrites = stateWrites.get(),
        stateWriteMs = stateWriteMs.get(),
    )
}
