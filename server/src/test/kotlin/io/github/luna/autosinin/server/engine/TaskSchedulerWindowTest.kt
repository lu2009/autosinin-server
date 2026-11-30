package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.PresenceMode
import io.github.luna.autosinin.server.core.PresenceStore
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TaskSchedulerWindowTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 11, 30)
    private val rangeStart = 0
    private val rangeEnd = 6 * 60

    @Test
    fun outsideWindowDisconnectsAndSkipsTasks() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "tester", enabled = true, tasksEnabled = true))
        var online = true
        val disconnected = mutableListOf<String>()
        val runs = mutableListOf<String>()
        val scheduler = scheduler(ledger, { online }, { online = true }, { u, _ -> disconnected += u; online = false }, { runs += it })
        val plan = planner(ledger).planFor("10001", day, rangeStart, rangeEnd)

        scheduler.safeTick(plan.endAtMs + 60_000)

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
        val plan = planner(ledger).planFor("10001", day, rangeStart, rangeEnd)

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
        val plan = planner(ledger).planFor("10001", day, rangeStart, rangeEnd)

        scheduler.safeTick(plan.runAtMs)
        assertEquals(1, runs.size)
        assertEquals("1", ledger.getState("window.ran.${plan.day}.10001"))

        scheduler.safeTick(plan.runAtMs + 60_000)
        assertEquals("同一天不能重复执行", 1, runs.size)
    }

    @Test
    fun windowDisabledKeepsOnlineAndStillRunsOnce() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "tester", enabled = true, tasksEnabled = true))
        var online = true
        val disconnected = mutableListOf<String>()
        val runs = mutableListOf<String>()
        val scheduler = scheduler(
            ledger,
            { online },
            { online = true },
            { u, _ -> disconnected += u; online = false },
            { runs += it },
            windowEnabled = false,
        )
        val plan = planner(ledger).planFor("10001", day, rangeStart, rangeEnd)

        scheduler.safeTick(plan.endAtMs + 3_600_000)

        assertTrue("窗口关闭后不应断开连接", disconnected.isEmpty())
        assertEquals(1, runs.size)
        assertEquals("1", ledger.getState("window.ran.${plan.day}.10001"))
        assertEquals("WINDOW_OFF", scheduler.windowStatus("10001", plan.endAtMs + 3_600_000).stage)
    }

    @Test
    fun manualOfflineSkipsAutoConnect() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "tester", enabled = true, tasksEnabled = true))
        PresenceStore(ledger).set("10001", PresenceMode.MANUAL_OFFLINE)
        var online = false
        val connected = mutableListOf<String>()
        val scheduler = scheduler(ledger, { online }, { online = true }, { _, _ -> online = false }, {}, connected)
        val plan = planner(ledger).planFor("10001", day, rangeStart, rangeEnd)

        scheduler.safeTick(plan.startAtMs + 60_000)

        assertTrue("手动下线时窗内也不能自动建连", connected.isEmpty())
        assertTrue(!online)
    }

    @Test
    fun manualOnlineConnectsOutsideWindow() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "tester", enabled = true, tasksEnabled = true))
        PresenceStore(ledger).set("10001", PresenceMode.MANUAL_ONLINE)
        var online = false
        val connected = mutableListOf<String>()
        val disconnected = mutableListOf<String>()
        val scheduler = scheduler(
            ledger,
            { online },
            { online = true },
            { u, _ -> disconnected += u; online = false },
            {},
            connected,
        )
        val plan = planner(ledger).planFor("10001", day, rangeStart, rangeEnd)

        scheduler.safeTick(plan.endAtMs + 60_000)
        assertEquals("窗外也要建连", listOf("10001"), connected)

        scheduler.safeTick(plan.endAtMs + 120_000)
        assertTrue("手动上线不自动断开", disconnected.isEmpty())
    }

    @Test
    fun manualOnlineDoesNotRunWindowTasks() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "tester", enabled = true, tasksEnabled = true))
        PresenceStore(ledger).set("10001", PresenceMode.MANUAL_ONLINE)
        var online = true
        val runs = mutableListOf<String>()
        val scheduler = scheduler(ledger, { online }, { online = true }, { _, _ -> online = false }, { runs += it })
        val plan = planner(ledger).planFor("10001", day, rangeStart, rangeEnd)

        scheduler.safeTick(plan.runAtMs)

        assertTrue("手动上线只保持连接，不触发窗口自动任务", runs.isEmpty())
    }

    private fun planner(ledger: SqliteAccountLedger) = DailyWindowPlanner(ledger, zone)

    private fun scheduler(
        ledger: SqliteAccountLedger,
        isOnline: () -> Boolean,
        connect: (String) -> Unit,
        disconnect: (String, String) -> Unit,
        run: (String) -> Unit,
        connected: MutableList<String> = mutableListOf(),
        windowEnabled: Boolean = true,
    ): TaskScheduler {
        val engine = TaskEngine(ledger, StubProtoTransport(), ledger, gapRangeMs = 0L..0L)
        return TaskScheduler(
            ledger = ledger,
            engine = engine,
            planner = DailyWindowPlanner(ledger, zone),
            windowStart = "00:00",
            windowEnd = "06:00",
            enabled = false,
            windowEnabled = windowEnabled,
            zone = zone,
            connectUin = { uin -> connected += uin; connect(uin); true },
            disconnectUin = { uin, reason -> disconnect(uin, reason) },
            isOnlineUin = { isOnline() },
            runTasks = { uin -> run(uin); emptyList() },
            reconcile = { emptyList() },
        )
    }
}
