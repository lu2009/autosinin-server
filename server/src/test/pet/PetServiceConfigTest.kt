package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PetServiceConfigTest {

    private class NoopTransport : ProtoTransport {
        override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse =
            ProtoTransport.RawResponse(-1, "noop")
    }

    private fun service(ledger: SqliteAccountLedger): Pair<PetService, PetLedgerStore> {
        val store = PetLedgerStore(ledger)
        val runner = PetCycleRunner(
            store = store,
            runtime = PetRuntime(NoopTransport(), gatewayFactory = {
                io.github.luna.autosinin.protocol.pet.PetGateway(NoopTransport(), readRetries = 1, readRetryDelayMs = 0, sleeper = {}, log = {})
            }, log = {}),
            clock = { 1L },
            sleeper = {},
            log = { _, _ -> },
        )
        val scheduler = PetSchedulerService(
            ledger = ledger,
            store = store,
            executor = PetCycleExecutor { uin, _ -> PetCycleOutcome(uin, true, detail = "noop") },
            enabled = false,
            log = {},
        )
        return PetService(ledger, store, runner, scheduler, scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined), log = {}) to store
    }

    @Test
    fun partialJsonUpdateKeepsUnrelatedFields() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "a", enabled = true))
        val (svc, store) = service(ledger)

        store.saveConfig("10001", PetPolicyConfig(feedThreshold = 40, friendEnabled = true, goal = PetGoal.GOLD))
        val updated = svc.updateConfigJson("10001", """{"goal":"POINTS","feedThreshold":25}""")

        assertEquals(PetGoal.POINTS, updated.goal)
        assertEquals(25, updated.feedThreshold)
        assertTrue(updated.friendEnabled) // 未被部分更新冲掉
        assertEquals(PetGoal.POINTS, store.loadConfig("10001").goal)
    }

    @Test
    fun invalidJsonIsRejectedWithoutLosingConfig() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10002", "b", enabled = true))
        val (svc, store) = service(ledger)
        store.saveConfig("10002", PetPolicyConfig(feedThreshold = 33))

        val failed = runCatching { svc.updateConfigJson("10002", "not-json") }
        assertTrue(failed.isFailure)
        assertEquals(33, store.loadConfig("10002").feedThreshold)
    }

    @Test
    fun overviewReturnsNullForUnknownAccount() {
        val ledger = SqliteAccountLedger(":memory:")
        val (svc, _) = service(ledger)
        assertEquals(null, svc.overview("99999"))
    }

    @Test
    fun overviewEtagStableAcrossNoopAndChangesOnStateOrConfigUpdate() {
        val ledger = SqliteAccountLedger(":memory:")
        val (svc, store) = service(ledger)
        assertNull(svc.overviewEtag("missing"))

        ledger.upsertAccount(AccountInfo("10099", "nick1", enabled = true))
        val e1 = svc.overviewEtag("10099")
        val e2 = svc.overviewEtag("10099")
        assertEquals(e1, e2)

        store.saveState("10099", PetAccountState(lastAction = "changed"))
        val e3 = svc.overviewEtag("10099")
        assertNotEquals(e1, e3)

        svc.updateConfig("10099", PetPolicyConfig(enabled = true, goal = PetGoal.POINTS))
        val e4 = svc.overviewEtag("10099")
        assertNotEquals(e3, e4)
    }
}
