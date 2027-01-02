package com.music.bitchord.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperWriteGuardTest {

    @Test
    fun hiddenEngineAndSongChangeDoesNotWrite() {
        // A hidden engine means isVisible is false, but selection is separate:
        // the listener still has BitChord's live wallpaper selected.
        val selection = LiveWallpaperSelectionState.SELECTED
        assertFalse(WallpaperWriteGuard.shouldWriteStill(animatedLiveCover = false, selection = selection))
        assertNotNull(WallpaperWriteGuard.skipReason(animatedLiveCover = false, selection = selection))
    }

    @Test
    fun animatedLiveCoverNeverUsesStillPainter() {
        assertFalse(
            WallpaperWriteGuard.shouldWriteStill(
                animatedLiveCover = true,
                selection = LiveWallpaperSelectionState.NOT_SELECTED,
            ),
        )
        assertTrue(WallpaperWriteGuard.skipReason(true, LiveWallpaperSelectionState.NOT_SELECTED)!!.contains("animated"))
    }

    @Test
    fun unknownSelectionNeverWrites() {
        assertFalse(WallpaperWriteGuard.shouldWriteStill(false, LiveWallpaperSelectionState.UNKNOWN))
        assertFalse(WallpaperWriteGuard.shouldWriteStill(false, LiveWallpaperSelectionState.SELECTED))
        assertTrue(WallpaperWriteGuard.shouldWriteStill(false, LiveWallpaperSelectionState.NOT_SELECTED))
        assertNull(WallpaperWriteGuard.skipReason(false, LiveWallpaperSelectionState.NOT_SELECTED))
    }

    @Test
    fun android14ChecksBothHomeAndLockWallpaper() {
        assertEquals(
            LiveWallpaperSelectionState.SELECTED,
            WallpaperWriteGuard.decideSelection(
                android14OrNewer = true,
                systemMatches = false,
                lockMatches = true,
                otherWallpaperReported = true,
                persistedChosen = false,
            ),
        )
        assertEquals(
            LiveWallpaperSelectionState.NOT_SELECTED,
            WallpaperWriteGuard.decideSelection(
                android14OrNewer = true,
                systemMatches = false,
                lockMatches = false,
                otherWallpaperReported = true,
                persistedChosen = true,
            ),
        )
    }

    @Test
    fun olderAndroidUsesPersistedChoiceUntilAnotherWallpaperAppears() {
        assertEquals(
            LiveWallpaperSelectionState.SELECTED,
            WallpaperWriteGuard.decideSelection(
                android14OrNewer = false,
                systemMatches = false,
                lockMatches = false,
                otherWallpaperReported = false,
                persistedChosen = true,
            ),
        )
        assertEquals(
            LiveWallpaperSelectionState.NOT_SELECTED,
            WallpaperWriteGuard.decideSelection(
                android14OrNewer = false,
                systemMatches = false,
                lockMatches = false,
                otherWallpaperReported = true,
                persistedChosen = true,
            ),
        )
        assertEquals(
            LiveWallpaperSelectionState.NOT_SELECTED,
            WallpaperWriteGuard.decideSelection(
                android14OrNewer = false,
                systemMatches = false,
                lockMatches = false,
                otherWallpaperReported = false,
                persistedChosen = false,
            ),
        )
    }
}
