package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class TaskSchedulerTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun newScheduler(ledger: SqliteAccountLedger = SqliteAccountLedger(":memory:")): TaskScheduler {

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

    @Test
    fun restoresLastRunAtFromLedger() {
        val ledger = SqliteAccountLedger(":memory:")
        val stored = Instant.parse("2026-11-29T02:30:00Z").toEpochMilli()
        ledger.setState(TaskScheduler.STATE_LAST_RUN_AT, stored.toString())

        val scheduler = newScheduler(ledger)

        assertEquals(stored, scheduler.status().lastRunAt)
    }

    @Test
    fun triggerNowPersistsLastRunAt() {
        val ledger = SqliteAccountLedger(":memory:")
        val scheduler = newScheduler(ledger)
        assertEquals(0L, scheduler.status().lastRunAt)

        scheduler.triggerNow()

        val saved = ledger.getState(TaskScheduler.STATE_LAST_RUN_AT)
        assertNotNull(saved)
        assertEquals(scheduler.status().lastRunAt, saved!!.toLong())
    }
}
