package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.SqliteAccountLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DailyWindowPlannerTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 11, 30)

    @Test
    fun planIsDeterministicAndInRange() {
        val ledger = SqliteAccountLedger(":memory:")
        val planner = DailyWindowPlanner(ledger, zone)

        val a = planner.planFor("10001", day)
        val b = planner.planFor("10001", day)
        assertEquals(a, b)
        assertTrue("时长应在 360..420：${a.durationMinutes}", a.durationMinutes in 360..420)
        assertTrue("runAt 必须落在窗口内", a.runAtMs > a.startAtMs && a.runAtMs < a.endAtMs)
        assertTrue("窗口起点不得早于 06:00", a.startAtMs >= day.atStartOfDay(zone).toInstant().toEpochMilli() + 6 * 60 * 60_000L)
        assertNotNull(ledger.getState(planner.stateKey("10001", day.toString())))
    }

    @Test
    fun planSurvivesRestartFromLedger() {
        val ledger = SqliteAccountLedger(":memory:")
        val first = DailyWindowPlanner(ledger, zone).planFor("10001", day, 360, 1439)
        val reopened = DailyWindowPlanner(ledger, zone).planFor("10001", day, 360, 1439)
        assertEquals(first, reopened)
    }

    @Test
    fun nextDayGetsNewWindow() {
        val ledger = SqliteAccountLedger(":memory:")
        val planner = DailyWindowPlanner(ledger, zone)
        val today = planner.planFor("10001", day)
        val tomorrow = planner.planFor("10001", day.plusDays(1))
        assertEquals(day.plusDays(1).toString(), tomorrow.day)
        assertNotEquals(today.startAtMs, tomorrow.startAtMs)
        assertTrue(tomorrow.startAtMs >= day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 6 * 60 * 60_000L)
    }
}
