package io.github.luna.autosinin.server.pet

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 暂停闸（原 `optimizer/PauseGate.kt` 的服务端版）。
 *
 * 服务端拿不到 Android 的息屏状态，所以只迁移**夜间时段暂停**：命中期间不发任何包，
 * 醒来时间直接排到时段结束。开始 > 结束表示跨零点；开始 == 结束视为空时段。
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
        val start = startMin.coerceIn(0, 1439)
        val end = endMin.coerceIn(0, 1439)
        var endAt = now.toLocalDate().atTime(end / 60, end % 60)
        if (!endAt.isAfter(now.toLocalDateTime())) endAt = endAt.plusDays(1)
        return Duration.between(now.toLocalDateTime(), endAt).toMillis().coerceAtLeast(1_000L)
    }
}
