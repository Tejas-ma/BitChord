package com.music.bitchord.data.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LyricStartAlignmentTest {

    @Test
    fun creditsGapsAndCuesAreNotRealLyricLines() {
        assertFalse(LyricStartAlignment.isRealLyricLine(LyricLine(0L, "")))
        assertFalse(LyricStartAlignment.isRealLyricLine(LyricLine(100L, "Lyrics by Someone")))
        assertFalse(LyricStartAlignment.isRealLyricLine(LyricLine(200L, "[Instrumental]")))
        assertFalse(LyricStartAlignment.isRealLyricLine(LyricLine(250L, "[Music]")))
        assertFalse(LyricStartAlignment.isRealLyricLine(LyricLine(300L, "[Spoken:]")))
        assertTrue(LyricStartAlignment.isRealLyricLine(LyricLine(500L, "Hello from the other side")))
        assertTrue(LyricStartAlignment.isRealLyricLine(LyricLine(600L, "(Ooh)")))
    }

    @Test
    fun firstRealLineMovesToVocalStartAndKeepsSpacing() {
        val lines = listOf(
            LyricLine(0L, ""),
            LyricLine(1_000L, "Lyrics by Someone"),
            LyricLine(12_000L, "First sung line"),
            LyricLine(15_000L, "Second line"),
        )
        val shifted = LyricStartAlignment.alignFirstLineToVocalStart(lines, 4_000L)
        assertEquals(4_000L, shifted.first { it.text == "First sung line" }.timeMs)
        assertEquals(7_000L, shifted.first { it.text == "Second line" }.timeMs)
        // Untouched non-lyric lines keep their place.
        assertEquals(1_000L, shifted.first { it.text == "Lyrics by Someone" }.timeMs)
    }

    @Test
    fun smallJitterDoesNotShiftTheTimeline() {
        val lines = listOf(LyricLine(10_000L, "First line"), LyricLine(14_000L, "Next"))
        assertEquals(lines, LyricStartAlignment.alignFirstLineToVocalStart(lines, 10_300L))
        assertEquals(lines, LyricStartAlignment.alignFirstLineToVocalStart(lines, null))
    }

    @Test
    fun wordTimingMovesWithTheLine() {
        val line = LyricLine(
            timeMs = 10_000L,
            text = "Hello world",
            words = listOf(
                LyricWord(10_000L, 10_400L, "Hello"),
                LyricWord(10_500L, 11_000L, "world"),
            ),
        )
        val shifted = LyricStartAlignment.alignFirstLineToVocalStart(listOf(line), 6_000L).single()
        assertEquals(6_000L, shifted.timeMs)
        assertEquals(6_000L, shifted.words[0].startMs)
        assertEquals(7_000L, shifted.words[1].endMs)
    }
}
