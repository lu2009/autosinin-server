package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TaskSchedulerTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun newScheduler(): TaskScheduler {
        val ledger = SqliteAccountLedger(":memory:")
        val engine = TaskEngine(ledger, StubProtoTransport(), ledger, gapRangeMs = 0L..0L)
        return TaskScheduler(
            ledger,
            engine,
            windowStart = "09:00",
            windowEnd = "11:00",
            enabled = false,
            zone = zone,
        )
    }

    @Test
    fun ranTodaySchedulesTomorrow() {
        val scheduler = newScheduler()
        val now = ZonedDateTime.of(2026, 11, 29, 10, 16, 0, 0, zone)
        val ranAt = now.minusMinutes(30).toInstant().toEpochMilli()
        val tomorrowStart = now.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        repeat(200) {
            val next = scheduler.nextRunMillis(now, ranAt)
            assertTrue("今天已跑过，不应再排到今天的窗口：$next", next >= tomorrowStart)
        }
    }

    @Test
    fun schedulesTodayWhenWindowIsStillAhead() {
        val scheduler = newScheduler()
        val now = ZonedDateTime.of(2026, 11, 29, 8, 0, 0, 0, zone)
        val todayStart = now.toLocalDate().atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val tomorrowStart = now.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        repeat(200) {
            val next = scheduler.nextRunMillis(now, 0L)
            assertTrue("08:00 还没跑过，应排到今天的窗口里：$next", next in todayStart until tomorrowStart)
        }
    }
}
