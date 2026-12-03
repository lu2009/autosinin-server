package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.HttpClients
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1ResilienceTest {

    @Test
    fun httpClientsShareConnectionPoolAndDispatcher() {
        val c1 = HttpClients.withTimeouts(connectSec = 5, readSec = 5, writeSec = 5)
        val c2 = HttpClients.withTimeouts(connectSec = 10, readSec = 20, writeSec = 10)
        assertSame(HttpClients.shared.connectionPool, c1.connectionPool)
        assertSame(HttpClients.shared.connectionPool, c2.connectionPool)
        assertSame(HttpClients.shared.dispatcher, c1.dispatcher)
        assertSame(HttpClients.shared.dispatcher, c2.dispatcher)
    }

    @Test
    fun adSweepStateMigratesFromLegacyPetAccountStateAndEvictsCleanly() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.use { db ->
            val uin = "10001"
            db.upsertAccount(AccountInfo(uin = uin, nickname = "test"))
            val store = PetLedgerStore(db)
            store.saveState(
                uin,
                PetAccountState(
                    adSweepDoneIds = listOf("story_1", "story_2"),
                    adSweepPendingIds = listOf("story_3"),
                    adSweepCursorMs = 123456L,
                    adSweepScanDone = true,
                ),
            )

            val migrated = store.loadAdSweepState(uin)
            assertEquals(listOf("story_1", "story_2"), migrated.doneIds)
            assertEquals(listOf("story_3"), migrated.pendingIds)
            assertEquals(123456L, migrated.cursorMs)
            assertTrue(migrated.scanDone)
            assertNotNull(db.getState(store.adSweepKey(uin)))

            // Updating independent adSweep state must not touch PetAccountState version
            val vBefore = store.stateVersion(uin)
            store.saveAdSweepState(uin, migrated.copy(doneIds = migrated.doneIds + "story_3", pendingIds = emptyList()))
            assertEquals(vBefore, store.stateVersion(uin))

            // Evict clears caches without error
            store.evict(uin)
            assertEquals(0L, store.stateVersion(uin))
        }
    }

    @Test
    fun petServiceMutationsUseRunnerLockAndEvictCleanly() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.use { db ->
            val uin = "10002"
            db.upsertAccount(AccountInfo(uin = uin, nickname = "pet-user"))
            val store = PetLedgerStore(db)
            val runtime = PetRuntime(StubProtoTransport())
            val runner = PetCycleRunner(store = store, runtime = runtime)
            val scheduler = PetSchedulerService(ledger = db, store = store, executor = runner, enabled = false)
            val service = PetService(ledger = db, store = store, runner = runner, scheduler = scheduler)

            assertTrue(service.pause(uin, 30, "manual"))
            assertTrue(store.loadState(uin).pausedUntilMs > 0L)
            assertEquals("manual", store.loadState(uin).pauseReason)

            assertTrue(service.unblockPk(uin, null))
            service.evict(uin)
            service.shutdown()
        }
    }
}
