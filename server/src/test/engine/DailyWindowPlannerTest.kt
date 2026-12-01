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

    private fun dayStartMs(): Long = day.atStartOfDay(zone).toInstant().toEpochMilli()

    @Test
    fun planIsDeterministicAndInRange() {
        val ledger = SqliteAccountLedger(":memory:")
        val planner = DailyWindowPlanner(ledger, zone)

        val a = planner.planFor("10001", day)
        val b = planner.planFor("10001", day)
        assertEquals(a, b)
        assertTrue("时长应在 360..420：${a.durationMinutes}", a.durationMinutes in 360..420)
        assertTrue("runAt 必须落在窗口内", a.runAtMs > a.startAtMs && a.runAtMs < a.endAtMs)
        assertTrue("起点应在 00:00~06:00", a.startAtMs >= dayStartMs() && a.startAtMs < dayStartMs() + 6 * 3_600_000L)
        assertTrue("最晚 13:00 结束，不跨夜", a.endAtMs <= dayStartMs() + 13 * 3_600_000L)
        assertNotNull(ledger.getState(planner.stateKey("10001", day.toString())))
    }

    @Test
    fun planSurvivesRestartFromLedger() {
        val ledger = SqliteAccountLedger(":memory:")
        val first = DailyWindowPlanner(ledger, zone).planFor("10001", day)
        val reopened = DailyWindowPlanner(ledger, zone).planFor("10001", day)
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
        val tomorrowStart = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertTrue("次日起点不得早于 00:00", tomorrow.startAtMs >= tomorrowStart)
    }

    @Test
    fun rangeChangeReplansWithinNewRange() {
        val ledger = SqliteAccountLedger(":memory:")
        val planner = DailyWindowPlanner(ledger, zone)
        // 旧范围（06:00~23:59）落盘的计划，换成 00:00~06:00 后应当重算
        val old = planner.planFor("10001", day, 360, 1439)
        val fresh = planner.planFor("10001", day, 0, 360)
        assertNotEquals(old.startAtMs, fresh.startAtMs)
        assertTrue(fresh.startAtMs >= dayStartMs() && fresh.startAtMs < dayStartMs() + 6 * 3_600_000L)
        assertTrue(fresh.endAtMs <= dayStartMs() + 13 * 3_600_000L)
    }
}
