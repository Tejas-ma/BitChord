package com.music.bitchord.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player menu swaps Play next for Add to playlist, once. */
class SongMenuRowPlanTest {
    @Test
    fun playerMenuRemovesPlayNextAndShowsAddToPlaylistOnce() {
        for (canRate in listOf(true, false)) {
            val plan = songMenuRowPlan(fromQueue = false, fromPlayer = true, canRate = canRate)
            assertFalse(plan.showPlayNext)
            assertTrue(plan.showAddToPlaylistInQueue)
            assertFalse(plan.showAccountAddToPlaylist)
            assertTrue(plan.showAddToQueue)
            // Exactly once: the account group never repeats it.
            assertEquals(1, listOf(plan.showAccountAddToPlaylist, plan.showAddToPlaylistInQueue).count { it })
        }
    }

    @Test
    fun otherMenusKeepPlayNext() {
        val signedIn = songMenuRowPlan(fromQueue = false, fromPlayer = false, canRate = true)
        assertTrue(signedIn.showPlayNext)
        assertTrue(signedIn.showAccountAddToPlaylist)
        assertFalse(signedIn.showAddToPlaylistInQueue)

        val signedOut = songMenuRowPlan(fromQueue = false, fromPlayer = false, canRate = false)
        assertTrue(signedOut.showPlayNext)
        assertFalse(signedOut.showAccountAddToPlaylist)
        assertFalse(signedOut.showAddToPlaylistInQueue)
    }

    @Test
    fun queueMenuKeepsQueueRowsOff() {
        val plan = songMenuRowPlan(fromQueue = true, fromPlayer = true, canRate = true)
        assertFalse(plan.showPlayNext)
        assertFalse(plan.showAddToPlaylistInQueue)
        assertFalse(plan.showAddToQueue)
        assertTrue(plan.showAccountAddToPlaylist)
    }
}
