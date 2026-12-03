package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import io.github.luna.autosinin.server.engine.TaskEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskAllowlistTest {

    private fun engine(ledger: SqliteAccountLedger): TaskEngine {
        ledger.upsertAccount(AccountInfo("10001", "tester"))
        return TaskEngine(ledger, StubProtoTransport(), ledger)
    }

    @Test
    fun defaultSkipsManualOnlyTasks() {
        val ledger = SqliteAccountLedger(":memory:")
        val engine = engine(ledger)
        val selected = engine.selectedTasks("10001", null)
        assertTrue("默认应包含 song_exchange", "song_exchange" in selected)
        assertFalse("yuanbao_try 默认不跑", "yuanbao_try" in selected)
    }

    @Test
    fun manualFilterCanRunYuanbao() {
        val ledger = SqliteAccountLedger(":memory:")
        val engine = engine(ledger)
        assertEquals(listOf("yuanbao_try"), engine.selectedTasks("10001", setOf("yuanbao_try")))
    }

    @Test
    fun perAccountAllowlistOverridesDefault() {
        val ledger = SqliteAccountLedger(":memory:")
        val engine = engine(ledger)
        ledger.setState("tasks.allow.10001", "yuanbao_try, song_exchange")
        val selected = engine.selectedTasks("10001", null)
        assertEquals(setOf("yuanbao_try", "song_exchange"), selected.toSet())
    }
}
