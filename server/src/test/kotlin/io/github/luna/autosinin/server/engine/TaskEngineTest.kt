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
    fun remoteIdMapMatchesTheTaskCatalog() {
        val expected = mapOf(
            "vip_sign" to 1048,
            "daily_cards" to 28,
            "welfare_claim" to 1024,
            "drama" to 1043,
            "publish_mood" to 1010,
            "publish_blind_box" to 1013,
            "feed_read" to 1019,
            "novel_read" to 1029,
            "minigame_arena" to 1045,
            "minigame_trial" to 1036,
            "farm_login" to 1037,
            "video_ad" to 1021,
            "add_friend" to 23,
            "song_exchange" to 1020,
            "yuanbao_try" to 1052,
        )
        assertEquals(expected, TaskEngine.TASK_ID_MAP)
    }
}
