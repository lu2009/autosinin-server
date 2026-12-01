package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.SparkEntry
import io.github.luna.autosinin.protocol.pet.SparkStage
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class P0PolicyTest {
    @Test
    fun encourageCadenceWaitsTwentySeconds() {
        assertTrue(EncouragePlan.due(3, 1, 1_000, 21_000))
        assertFalse(EncouragePlan.due(3, 1, 1_000, 20_999))
        assertFalse(EncouragePlan.due(1, 1, 0, 99_999))
        assertEquals(0, EncouragePlan.left(1, 1))
        assertEquals(20_000, EncouragePlan.nextAt(3, 1, 0))
    }

    @Test
    fun sparkWhitelistOnlyKeepsListedFriends() {
        val sparks = listOf(
            SparkEntry("1", "a", "", SparkStage.LIT, 2),
            SparkEntry("2", "b", "", SparkStage.LIT, 2),
            SparkEntry("3", "c", "", SparkStage.LIT, 2),
        )
        val white = SparkPolicy.dailyTargets(listOf("1", "2", "3"), setOf("2"), emptySet(), "9", sparks, mode = "wl")
        val black = SparkPolicy.dailyTargets(listOf("1", "2", "3"), setOf("2"), emptySet(), "9", sparks, mode = "bl")
        assertEquals(listOf("2"), white)
        assertEquals(listOf("1", "3"), black)
    }

    @Test
    fun friendListModesAreExclusive() {
        assertTrue(FriendLists.allows("1", emptyList(), "wl"))
        assertTrue(FriendLists.allows("1", listOf("1"), "wl"))
        assertFalse(FriendLists.allows("2", listOf("1"), "wl"))
        assertFalse(FriendLists.allows("1", listOf("1"), "bl"))
        assertTrue(FriendLists.allows("2", listOf("1"), "bl"))
    }
}
