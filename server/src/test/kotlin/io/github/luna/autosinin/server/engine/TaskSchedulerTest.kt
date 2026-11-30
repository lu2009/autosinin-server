package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class TaskSchedulerTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun newScheduler(ledger: SqliteAccountLedger = SqliteAccountLedger(":memory:")): TaskScheduler {
        val engine = TaskEngine(ledger, StubProtoTransport(), ledger, gapRangeMs = 0L..0L)
        return TaskScheduler(
            ledger,
            engine,
            windowStart = "06:00",
            windowEnd = "23:59",
            enabled = false,
            zone = zone,
        )
    }

    @Test
    fun restoresLastRunAtFromLedger() {
        val ledger = SqliteAccountLedger(":memory:")
        val stored = Instant.parse("2026-11-29T02:30:00Z").toEpochMilli()
        ledger.setState(TaskScheduler.STATE_LAST_RUN_AT, stored.toString())

        assertEquals(stored, newScheduler(ledger).status().lastRunAt)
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

    @Test
    fun statusExposesCandidateRange() {
        val status = newScheduler().status()
        assertEquals("06:00", status.windowStart)
        assertEquals("23:59", status.windowEnd)
    }
}
