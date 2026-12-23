package com.music.bitchord.ui.entrance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntranceOverlayTest {

    @Test
    fun tvSelectsItsOwnVideoAndPoster() {
        val media = selectEntranceMedia(
            tv = true,
            tvVideoRes = 101,
            tvPosterRes = 202,
            phoneVideoRes = 303,
            phonePosterRes = 404,
        )
        assertEquals(EntranceMedia(101, 202, "tv"), media)
    }

    @Test
    fun phoneSelectsPortraitVideoAndPoster() {
        val media = selectEntranceMedia(
            tv = false,
            tvVideoRes = 101,
            tvPosterRes = 202,
            phoneVideoRes = 303,
            phonePosterRes = 404,
        )
        assertEquals(EntranceMedia(303, 404, "portrait"), media)
    }

    @Test
    fun missingVideoSkipsEntrance() {
        assertNull(selectEntranceMedia(true, 0, 0, 303, 404))
        assertNull(selectEntranceMedia(false, 101, 202, 0, 0))
    }

    @Test
    fun tvSoundNeedsSettingNoMusicAndNonZeroVolume() {
        assertTrue(decideEntranceSound(true, true, false, 1).on)
        assertEquals("setting off", decideEntranceSound(true, false, false, 5).reason)
        assertEquals("music active", decideEntranceSound(true, true, true, 5).reason)
        assertEquals("volume 0", decideEntranceSound(true, true, false, 0).reason)
        assertFalse(decideEntranceSound(false, true, false, 5).on)
    }
}
