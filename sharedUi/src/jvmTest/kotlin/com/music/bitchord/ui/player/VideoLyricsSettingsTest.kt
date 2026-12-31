package com.music.bitchord.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Per-song video lyric offset, style and animation rules. */
class VideoLyricsSettingsTest {
    @Test
    fun offsetMovesInHundredMillisecondStepsAndClamps() {
        assertEquals(100, stepVideoLyricOffsetMs(0, 1))
        assertEquals(-100, stepVideoLyricOffsetMs(0, -1))
        assertEquals(VIDEO_LYRIC_MAX_OFFSET_MS, stepVideoLyricOffsetMs(VIDEO_LYRIC_MAX_OFFSET_MS, 1))
        assertEquals(VIDEO_LYRIC_MIN_OFFSET_MS, stepVideoLyricOffsetMs(VIDEO_LYRIC_MIN_OFFSET_MS, -1))
        assertEquals(400, stepVideoLyricOffsetMs(200, 2))
    }

    @Test
    fun tapWhenFirstLineIsSungAlignsThatLine() {
        // The lyric clock reads 100 ms early at the first line's 4.2 s.
        assertEquals(100, tapVideoLyricOffsetMs(lineTimeMs = 4_200L, currentLyricPositionMs = 4_100L, currentOffsetMs = 0))
        // The current offset is part of the reading, so it is carried over.
        assertEquals(200, tapVideoLyricOffsetMs(lineTimeMs = 4_200L, currentLyricPositionMs = 4_100L, currentOffsetMs = 100))
        // Clamped to the range.
        assertEquals(VIDEO_LYRIC_MAX_OFFSET_MS, tapVideoLyricOffsetMs(10_000L, 0L, 0))
        assertEquals(VIDEO_LYRIC_MIN_OFFSET_MS, tapVideoLyricOffsetMs(0L, 10_000L, 0))
    }

    @Test
    fun sliderFractionRoundTripsWholeSteps() {
        assertEquals(-1_000, videoLyricOffsetFromFraction(0f))
        assertEquals(1_000, videoLyricOffsetFromFraction(1f))
        assertEquals(0, videoLyricOffsetFromFraction(0.5f))
        assertEquals(0.5f, videoLyricOffsetToFraction(0), 0.001f)
    }

    @Test
    fun reduceAnimationForcesMinimalFadeOnly() {
        for (animation in VideoLyricAnimation.entries) {
            assertEquals(
                if (animation == VideoLyricAnimation.MinimalFade) VideoLyricAnimation.MinimalFade else VideoLyricAnimation.MinimalFade,
                effectiveVideoLyricAnimation(animation, reduceAnimation = true),
            )
            assertEquals(animation, effectiveVideoLyricAnimation(animation, reduceAnimation = false))
        }
        assertEquals(1f, neonPulseAlpha(1234L, reduceAnimation = true))
        assertEquals(1f, kineticSlamProgress(0L, reduceAnimation = true))
        assertEquals(1f, typewriterRevealFraction(0L, 3000L, reduceAnimation = true))
    }

    @Test
    fun neonPulseChangesWithTimeAndStaysInRange() {
        val samples = (0L..3000L step 100L).map { neonPulseAlpha(it, reduceAnimation = false) }
        assertTrue(samples.all { it in 0.70f..1.01f })
        assertNotEquals(samples.first(), samples.drop(1).max())
    }

    @Test
    fun kineticSlamReachesRestAndTypewriterFitsLineDuration() {
        assertEquals(0f, kineticSlamProgress(0L, reduceAnimation = false))
        assertEquals(1f, kineticSlamProgress(5_000L, reduceAnimation = false))
        assertEquals(1f, kineticSlamProgress(1_000L, reduceAnimation = false))
        assertEquals(1f, typewriterRevealFraction(2_000L, 1_000L, reduceAnimation = false))
        assertEquals(0f, typewriterRevealFraction(0L, 1_000L, reduceAnimation = false))
    }

    @Test
    fun styleNormalizesAndDefaultsAreStable() {
        val wild = VideoLyricStyle(
            fontSizeScale = 99f,
            fontWeight = 10,
            textAlpha = 0f,
        ).normalized()
        assertEquals(MAX_FONT_SCALE, wild.fontSizeScale, 0.001f)
        assertEquals(100, wild.fontWeight)
        assertEquals(MIN_TEXT_ALPHA, wild.textAlpha, 0.001f)
        assertEquals(defaultVideoLyricStyle(), VideoLyricStyle())
        assertEquals(VideoLyricAnimation.MinimalFade, defaultVideoLyricStyle().animation)
        assertEquals(0xFFFFFFFF.toInt(), defaultVideoLyricStyle().colorArgb)
    }
}
