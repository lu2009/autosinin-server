package io.github.luna.autosinin.server.core

import io.github.luna.autosinin.server.engine.DailyWindowPlanner
import io.github.luna.autosinin.server.engine.TaskEngine
import io.github.luna.autosinin.server.engine.TaskExecutionResult
import io.github.luna.autosinin.server.engine.TaskScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Phase2ScalabilityTest {

    @Test
    fun presenceStoreSharesCoherentCacheAcrossInstances() {
        SqliteAccountLedger(":memory:").use { ledger ->
            val s1 = PresenceStore(ledger)
            val s2 = PresenceStore(ledger)
            assertEquals(PresenceMode.AUTO, s1.modeOf("10001"))
            s2.set("10001", PresenceMode.MANUAL_ONLINE)
            assertEquals(PresenceMode.MANUAL_ONLINE, s1.modeOf("10001"))
            s1.evict("10001")
            assertEquals(PresenceMode.MANUAL_ONLINE, s1.modeOf("10001"))
            s1.set("10001", PresenceMode.AUTO)
            assertEquals(PresenceMode.AUTO, s2.modeOf("10001"))
        }
    }

    @Test
    fun sqliteBatchDayEntriesDeleteTransactionAndPruneOldData() {
        SqliteAccountLedger(":memory:").use { ledger ->
            val today = LocalDate.of(2026, 12, 3)
            val oldDay = today.minusDays(40).toString()
            val oldWindowDay = today.minusDays(10).toString()
            val recentDay = today.toString()

            ledger.upsertAccount(AccountInfo("10001", "a"))
            ledger.upsertAccount(AccountInfo("10002", "b"))
            ledger.recordTaskState("10001", recentDay, "vip_sign", TaskState.DONE, "ok")
            ledger.recordTaskState("10002", recentDay, "vip_sign", TaskState.FAILED, "err")
            ledger.recordTaskState("10001", oldDay, "vip_sign", TaskState.DONE, "old")
            ledger.appendRun(TaskRunRecord(uin = "10001", day = oldDay, taskKey = "vip_sign", ok = true, pending = false, detail = "old", durationMs = 10))
            ledger.appendRun(TaskRunRecord(uin = "10001", day = recentDay, taskKey = "vip_sign", ok = true, pending = false, detail = "new", durationMs = 10))
            ledger.setState("window.plan.10001.$oldWindowDay", "{}")
            ledger.setState("window.ran.$oldWindowDay.10001", "1")
            ledger.setState("window.plan.10001.$recentDay", "{}")
            ledger.setState("pet.state.10002", "{}")
            ledger.setState("presence.10002", "MANUAL_ONLINE")

            // Batch query returns both accounts in one call
            val grouped = ledger.listDayEntriesForDay(recentDay)
            assertEquals(1, grouped["10001"]?.size)
            assertEquals(1, grouped["10002"]?.size)

            // Prune removes old runs/ledger/kv while keeping recent data
            val report = ledger.pruneOldData(retentionDays = 30, windowPlanRetentionDays = 7, today = today)
            assertEquals(1, report.deletedRuns)
            assertEquals(1, report.deletedLedgerEntries)
            assertEquals(2, report.deletedKvKeys)
            assertEquals("{}", ledger.getState("window.plan.10001.$recentDay"))
            assertNull(ledger.getState("window.plan.10001.$oldWindowDay"))

            // Delete account removes associated ledger, runs, and kv_state atomically
            assertTrue(ledger.deleteAccount("10002"))
            assertTrue(ledger.listDayEntries("10002", recentDay).isEmpty())
            assertNull(ledger.getState("pet.state.10002"))
            assertNull(ledger.getState("presence.10002"))
        }
    }

    @Test
    fun taskSchedulerAsyncTickDoesNotBlockOtherAccounts() {
        SqliteAccountLedger(":memory:").use { ledger ->
            val zone = ZoneId.of("Asia/Shanghai")
            val day = LocalDate.of(2026, 12, 3)
            ledger.upsertAccount(AccountInfo("10001", "slow", enabled = true, tasksEnabled = true))
            ledger.upsertAccount(AccountInfo("10002", "fast", enabled = true, tasksEnabled = true))

            val planner = DailyWindowPlanner(ledger, zone)
            val p1 = planner.planFor("10001", day)
            val p2 = planner.planFor("10002", day)
            val nowMs = maxOf(p1.runAtMs, p2.runAtMs)

            val releaseSlow = CountDownLatch(1)
            val fastRan = CountDownLatch(1)
            val engine = TaskEngine(ledger, StubProtoTransport(), ledger)
            val scheduler = TaskScheduler(
                ledger = ledger,
                engine = engine,
                planner = planner,
                enabled = true,
                windowEnabled = false,
                zone = zone,
                isOnlineUin = { true },
                runTasks = { uin ->
                    if (uin == "10001") {
                        releaseSlow.await(3, TimeUnit.SECONDS)
                    } else {
                        fastRan.countDown()
                    }
                    listOf(TaskExecutionResult(uin, "vip_sign", ok = true, detail = "ok"))
                },
                reconcile = { emptyList() },
            )

            scheduler.safeTick(nowMs = nowMs, async = true)
            assertTrue("Account 10002 should run concurrently without waiting for slow 10001", fastRan.await(2, TimeUnit.SECONDS))
            releaseSlow.countDown()
        }
    }
}
