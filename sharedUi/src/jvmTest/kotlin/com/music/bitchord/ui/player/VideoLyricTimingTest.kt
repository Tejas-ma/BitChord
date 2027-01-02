package com.music.bitchord.ui.player

import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.VersionTimeMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoLyricTimingTest {

    private val map = VersionTimeMap(
        listOf(
            VersionTimeMap.Segment(fromStartMs = 10_000L, toStartMs = 0L, durationMs = 30_000L),
            VersionTimeMap.Segment(fromStartMs = 50_000L, toStartMs = 45_000L, durationMs = 30_000L),
        ),
    )

    @Test
    fun matchedRangesHideIntrosAndCuts() {
        val ranges = VideoLyricTiming.rangesOf(map)
        val timing = VideoLyricTiming(timeMap = map, matchedRanges = ranges)
        assertFalse(timing.inSong(5_000L))
        assertTrue(timing.inSong(15_000L))
        assertFalse(timing.inSong(45_000L)) // skit/cut between the two stretches
        assertTrue(timing.inSong(60_000L))
        assertEquals(5_000L, timing.videoToAudio(15_000L))
    }

    @Test
    fun offsetMapsBothWaysAndUserOffsetAppliesOnce() {
        val timing = VideoLyricTiming(offsetMs = 2_000L, confidence = 1.0)
        assertEquals(7_000L, lyricPositionAt(5_000L, timing, userOffsetMs = 0))
        assertEquals(6_800L, lyricPositionAt(5_000L, timing, userOffsetMs = 200))
        assertEquals(4_200L, lyricSeekPosition(6_000L, timing, userOffsetMs = 200))
    }

    @Test
    fun weakMatchShiftsFirstRealLineToVocalStart() {
        val lines = listOf(
            LyricLine(0L, ""),
            LyricLine(1_000L, "Lyrics by Someone"),
            LyricLine(20_000L, "First sung line"),
            LyricLine(23_000L, "Second line"),
        )
        val timing = VideoLyricTiming(
            failed = true,
            confidence = 0.2,
            firstVocalStartMs = 8_000L,
        )
        assertTrue(timing.weakMatch)
        val shown = videoLyricLinesFor(lines, timing)
        assertEquals(8_000L, shown.first { it.text == "First sung line" }.timeMs)
        assertEquals(11_000L, shown.first { it.text == "Second line" }.timeMs)
        // A confident match leaves the lines untouched.
        val confident = timing.copy(timeMap = map, confidence = 0.95, failed = false)
        assertFalse(confident.weakMatch)
        assertEquals(lines, videoLyricLinesFor(lines, confident))
    }

    @Test
    fun seekReverseMapsAudioLineBackToVideoAcrossSegments() {
        val timing = VideoLyricTiming(timeMap = map)
        val ranges = VideoLyricTiming.rangesOf(map)
        assertEquals(10_000L, ranges.first().videoStartMs)
        assertEquals(45_000L, ranges[1].audioStartMs)
        assertEquals(50_000L, timing.audioToVideo(45_000L))
        assertEquals(10_000L, timing.audioToVideo(0L))
    }
}
