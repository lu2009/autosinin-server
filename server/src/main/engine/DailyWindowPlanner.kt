package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.AccountLedger
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * 每账号每天一段随机在线窗口（默认 360~420 分钟，起点落在 06:00~23:59）。
 *
 * 同一 uin + day 用稳定哈希派生，重启不漂移；计划落盘到
 * `kv_state window.plan.<uin>.<day>`，跨天自动生成新窗口。
 */
data class DailyWindowPlan(
    val uin: String,
    val day: String,
    val startAtMs: Long,
    val endAtMs: Long,
    val runAtMs: Long,
    val durationMinutes: Int,
) {
    fun isOnlineWindow(nowMs: Long): Boolean = nowMs >= startAtMs && nowMs < endAtMs

    fun shouldRunTasks(nowMs: Long): Boolean = isOnlineWindow(nowMs) && nowMs >= runAtMs
}

class DailyWindowPlanner(
    private val ledger: AccountLedger,
    private val zoneId: ZoneId = ZoneId.of("Asia/Shanghai"),
) {
    private data class CachedPlan(
        val from: Int,
        val to: Int,
        val plan: DailyWindowPlan,
    )

    private val cache = ConcurrentHashMap<String, CachedPlan>()

    fun planFor(
        uin: String,
        date: LocalDate = LocalDate.now(zoneId),
        startRangeMinute: Int = DEFAULT_START_MINUTE,
        endRangeMinute: Int = DEFAULT_END_MINUTE,
    ): DailyWindowPlan {
        val dayStr = date.toString()
        val key = stateKey(uin, dayStr)
        val from = startRangeMinute.coerceIn(0, 1439)
        val to = endRangeMinute.coerceIn(from + 1, 1440)

        cache[key]?.let { hit ->
            if (hit.from == from && hit.to == to) return hit.plan
        }

        // 只有「同一天 + 同一个候选起始范围」的计划才复用；改范围后当天自动重算
        ledger.getState(key)?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()?.let { j ->
                if (j.has("startAtMs") && j.has("endAtMs") && j.has("runAtMs") &&
                    j.optInt("startRangeMinute", -1) == from &&
                    j.optInt("endRangeMinute", -1) == to
                ) {
                    val restored = DailyWindowPlan(
                        uin = uin,
                        day = dayStr,
                        startAtMs = j.getLong("startAtMs"),
                        endAtMs = j.getLong("endAtMs"),
                        runAtMs = j.getLong("runAtMs"),
                        durationMinutes = j.optInt("durationMinutes", DEFAULT_DURATION_MIN),
                    )
                    putCache(key, CachedPlan(from, to, restored))
                    return restored
                }
            }
        }

        val rng = Random(seedFor("$uin:$dayStr"))
        val durationMin = rng.nextInt(DURATION_MIN, DURATION_MAX + 1)
        val startMin = from + rng.nextInt((to - from).coerceAtLeast(1))
        val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val startAtMs = dayStartMs + startMin * 60_000L
        val endAtMs = startAtMs + durationMin * 60_000L

        val maxOffsetMin = minOf(60, (durationMin / 3).coerceAtLeast(10))
        val runOffsetMin = rng.nextInt(5, maxOffsetMin + 1)
        val runAtMs = startAtMs + runOffsetMin * 60_000L

        val plan = DailyWindowPlan(
            uin = uin,
            day = dayStr,
            startAtMs = startAtMs,
            endAtMs = endAtMs,
            runAtMs = runAtMs,
            durationMinutes = durationMin,
        )
        ledger.setState(
            key,
            JSONObject()
                .put("startAtMs", startAtMs)
                .put("endAtMs", endAtMs)
                .put("runAtMs", runAtMs)
                .put("durationMinutes", durationMin)
                .put("startRangeMinute", from)
                .put("endRangeMinute", to)
                .toString(),
        )
        putCache(key, CachedPlan(from, to, plan))
        return plan
    }

    private fun putCache(key: String, entry: CachedPlan) {
        if (cache.size >= MAX_CACHE_ENTRIES && !cache.containsKey(key)) {
            cache.clear()
        }
        cache[key] = entry
    }

    fun formatWindow(plan: DailyWindowPlan): String = "${formatMs(plan.startAtMs)} ~ ${formatMs(plan.endAtMs)} (${plan.durationMinutes}m)"

    fun formatMs(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(zoneId).toLocalDateTime().toString().replace('T', ' ').take(16)

    fun stateKey(uin: String, day: String): String = "window.plan.$uin.$day"

    /** 清掉某天的计划，让下次 planFor 按新范围重算（改调度范围时用）。 */
    fun clearPlan(uin: String, date: LocalDate = LocalDate.now(zoneId)) {
        val key = stateKey(uin, date.toString())
        cache.remove(key)
        ledger.setState(key, "")
    }

    /** 账号删除时清理该账号的窗口计划内存缓存。 */
    fun evict(uin: String) {
        val prefix = "window.plan.$uin."
        cache.keys.removeIf { it.startsWith(prefix) }
    }

    internal fun seedFor(input: String): Long {
        val d = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (d[i].toLong() and 0xFFL)
        return v
    }

    companion object {
        const val DURATION_MIN = 360
        const val DURATION_MAX = 420
        const val DEFAULT_DURATION_MIN = 360
        const val DEFAULT_START = "00:00"
        const val DEFAULT_END = "06:00"
        const val DEFAULT_START_MINUTE = 0
        const val DEFAULT_END_MINUTE = 6 * 60
        private const val MAX_CACHE_ENTRIES = 1024
    }
}
