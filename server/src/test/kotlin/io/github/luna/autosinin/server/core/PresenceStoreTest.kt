package io.github.luna.autosinin.server.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PresenceStoreTest {

    @Test
    fun defaultsToAutoAndPersistsOverrides() {
        val ledger = SqliteAccountLedger(":memory:")
        val store = PresenceStore(ledger)

        assertEquals(PresenceMode.AUTO, store.modeOf("10001"))

        store.set("10001", PresenceMode.MANUAL_ONLINE)
        assertEquals(PresenceMode.MANUAL_ONLINE, store.modeOf("10001"))

        store.set("10001", PresenceMode.MANUAL_OFFLINE)
        assertEquals(PresenceMode.MANUAL_OFFLINE, store.modeOf("10001"))

        store.set("10001", PresenceMode.AUTO)
        assertEquals(PresenceMode.AUTO, store.modeOf("10001"))
        assertEquals("", ledger.getState(store.key("10001")))
    }
}
