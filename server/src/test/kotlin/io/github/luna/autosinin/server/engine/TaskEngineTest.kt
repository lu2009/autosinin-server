package io.github.luna.autosinin.server.engine

import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskEngineTest {

    @Test
    fun disabledAccountDoesNotTriggerTicketRefresh() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo(uin = "10010", nickname = "off", tasksEnabled = false))
        var refreshed = 0
        val engine = TaskEngine(
            ledger,
            StubProtoTransport(),
            ledger,
            beforeRun = { refreshed++ },
            gapRangeMs = 0L..0L,
        )

        assertTrue(engine.runAccount("10010").isEmpty())
        assertEquals(0, refreshed)
    }

    @Test
    fun moodAndBlindBoxUseTheirOwnRemoteIds() {
        assertEquals(1010, TaskEngine.TASK_ID_MAP["publish_mood"])
        assertEquals(1013, TaskEngine.TASK_ID_MAP["publish_blind_box"])
    }
}
