package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TaskSchedulerWindowTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 11, 30)

    @Test
    fun outsideWindowDisconnectsAndSkipsTasks() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "tester", enabled = true, tasksEnabled = true))
        var online = true
        val disconnected = mutableListOf<String>()
        val runs = mutableListOf<String>()
        val scheduler = scheduler(ledger, { online }, { online = true }, { u, _ -> disconnected += u; online = false }, { runs += it })
        val plan = planner(ledger).planFor("10001", day, 360, 1439)

        scheduler.safeTick(plan.startAtMs - 60_000)

        assertEquals(listOf("10001"), disconnected)
        assertTrue(runs.isEmpty())
    }

    @Test
    fun insideWindowConnectsAndWaitsForRunAt() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "tester", enabled = true, tasksEnabled = true))
        var online = false
        val connected = mutableListOf<String>()
        val runs = mutableListOf<String>()
        val scheduler = scheduler(ledger, { online }, { online = true }, { _, _ -> online = false }, { runs += it }, connected)
        val plan = planner(ledger).planFor("10001", day, 360, 1439)

        scheduler.safeTick(plan.startAtMs + 60_000)

        assertEquals(listOf("10001"), connected)
        assertTrue("未到 runAt 不应执行任务", runs.isEmpty())
    }

    @Test
    fun runsOnceAtRunAtAndMarksDay() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "tester", enabled = true, tasksEnabled = true))
        var online = true
        val runs = mutableListOf<String>()
        val scheduler = scheduler(ledger, { online }, { online = true }, { _, _ -> online = false }, { runs += it })
        val plan = planner(ledger).planFor("10001", day, 360, 1439)

        scheduler.safeTick(plan.runAtMs)
        assertEquals(1, runs.size)
        assertEquals("1", ledger.getState("window.ran.${plan.day}.10001"))

        scheduler.safeTick(plan.runAtMs + 60_000)
        assertEquals("同一天不能重复执行", 1, runs.size)
    }

    @Test
    fun crossMidnightWindowStaysActiveAfterMidnight() {
        val ledger = SqliteAccountLedger(":memory:")
        val planner = planner(ledger)
        val nextDayStart = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        // 找一个窗口跨午夜的 uin（确定性哈希，固定循环即可复现）
        var uin = ""
        var plan: DailyWindowPlan? = null
        for (i in 10000..11000) {
            val u = i.toString()
            val p = planner.planFor(u, day, 360, 1439)
            if (p.endAtMs > nextDayStart) {
                uin = u
                plan = p
                break
            }
        }
        requireNotNull(plan) { "没有找到跨午夜窗口" }
        ledger.upsertAccount(AccountInfo(uin, "x", enabled = true, tasksEnabled = true))

        var online = false
        val connected = mutableListOf<String>()
        val disconnected = mutableListOf<String>()
        val runs = mutableListOf<String>()
        val scheduler = scheduler(
            ledger,
            { online },
            { online = true },
            { u, _ -> disconnected += u; online = false },
            { runs += it },
            connected,
        )

        val afterMidnight = plan.endAtMs - 60_000
        assertTrue("测试时间应在次日", afterMidnight > nextDayStart)
        scheduler.safeTick(afterMidnight)

        assertEquals(listOf(uin), connected)
        assertEquals(1, runs.size)
        assertEquals("1", ledger.getState("window.ran.${plan.day}.$uin"))
        assertEquals("ONLINE_ACTIVE", scheduler.windowStatus(uin, afterMidnight).stage)

        // 跨天闭环：次日出窗后喂一次 tick，应断开且不再执行
        scheduler.safeTick(plan.endAtMs + 1_000)
        assertEquals(listOf(uin), disconnected)
        assertFalse(online)
        assertEquals("出窗后不应重复执行", 1, runs.size)
        assertEquals("OFFLINE_WINDOW", scheduler.windowStatus(uin, plan.endAtMs + 1_000).stage)
    }

    private fun planner(ledger: SqliteAccountLedger) = DailyWindowPlanner(ledger, zone)

    private fun scheduler(
        ledger: SqliteAccountLedger,
        isOnline: () -> Boolean,
        connect: (String) -> Unit,
        disconnect: (String, String) -> Unit,
        run: (String) -> Unit,
        connected: MutableList<String> = mutableListOf(),
    ): TaskScheduler {
        val engine = TaskEngine(ledger, StubProtoTransport(), ledger, gapRangeMs = 0L..0L)
        return TaskScheduler(
            ledger = ledger,
            engine = engine,
            planner = DailyWindowPlanner(ledger, zone),
            windowStart = "06:00",
            windowEnd = "23:59",
            enabled = false,
            zone = zone,
            connectUin = { uin -> connected += uin; connect(uin); true },
            disconnectUin = { uin, reason -> disconnect(uin, reason) },
            isOnlineUin = { isOnline() },
            runTasks = { uin -> run(uin); emptyList() },
            reconcile = { emptyList() },
        )
    }
}
