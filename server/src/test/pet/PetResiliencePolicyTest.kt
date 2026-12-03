package io.github.luna.autosinin.server.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PetResiliencePolicyTest {

    @Test
    fun netRetryFastTracksFirstTwoTransientFailuresThenBackoffs() {
        assertEquals(8_000L, PetRunnerEnv.netRetryDelayMs(1))
        assertEquals(15_000L, PetRunnerEnv.netRetryDelayMs(2))
        // 第 3 次起回落到标准指数退避（远大于 15s）
        assertTrue(PetRunnerEnv.netRetryDelayMs(3) > 15_000L)
        assertTrue(PetRunnerEnv.netRetryDelayMs(4) >= PetRunnerEnv.netRetryDelayMs(3))
    }

    @Test
    fun rolledToResetsCoinBagBlockAndFriendAutoSkipState() {
        val prev = PetAccountState(
            day = "2026-12-02",
            coinBagBlockedToday = true,
            friendAutoSkipToday = listOf("10001", "10002"),
            friendFailCounts = mapOf("10003" to 2),
        )
        val rolled = prev.rolledTo("2026-12-03", nowMs = 1_700_000_000_000L, buildReport = false)
        assertFalse(rolled.coinBagBlockedToday)
        assertTrue(rolled.friendAutoSkipToday.isEmpty())
        assertTrue(rolled.friendFailCounts.isEmpty())
    }

    @Test
    fun compactedEnforcesFriendAutoSkipAndFailCountCaps() {
        val bloated = PetAccountState(
            friendAutoSkipToday = (1..700).map { "u_$it" },
            friendFailCounts = (1..700).associate { "f_$it" to 2 },
        )
        val compacted = bloated.compacted()
        assertEquals(PetAccountState.MAX_FRIEND_AUTO_SKIP, compacted.friendAutoSkipToday.size)
        assertEquals(PetAccountState.MAX_FRIEND_FAIL_COUNTS, compacted.friendFailCounts.size)
    }
}
