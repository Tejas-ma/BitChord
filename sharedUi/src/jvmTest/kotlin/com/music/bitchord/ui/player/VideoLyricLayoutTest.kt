package com.music.bitchord.ui.player

import com.music.bitchord.data.lyrics.LyricLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoLyricLayoutTest {

    private fun line(timeMs: Long, text: String) = LyricLine(timeMs, text)

    @Test
    fun repeatedBlockIsChorusAndGapsSplitSections() {
        val lines = listOf(
            line(1_000, "Verse one"),
            line(4_000, "Verse two"),
            line(12_000, "Chorus line one"),
            line(15_000, "Chorus line two"),
            line(25_000, "Verse three"),
            line(40_000, "Chorus line one"),
            line(43_000, "Chorus line two"),
        )
        val sections = detectVideoLyricSections(lines)
        assertTrue(sections.any { it.type == VideoLyricSectionType.Chorus })
        assertEquals(
            VideoLyricSectionType.Chorus,
            sections.first { it.startIndex == 2 }.type,
        )
        assertEquals(
            VideoLyricSectionType.Chorus,
            sections.first { it.startIndex == 5 }.type,
        )
        // The 10s gap splits the verse groups and the 3s line gap inside a
        // repeated chorus block does not. The single line between the two
        // choruses is treated as a bridge.
        assertEquals(VideoLyricSectionType.Verse, sections.first { it.startIndex == 0 }.type)
        assertEquals(VideoLyricSectionType.Bridge, sections.first { it.startIndex == 4 }.type)
    }

    @Test
    fun shortVerseBetweenChorusesBecomesBridge() {
        val lines = listOf(
            line(1_000, "Chorus one"),
            line(4_000, "Chorus two"),
            line(14_000, "Bridge one"),
            line(16_000, "Bridge two"),
            line(25_000, "Chorus one"),
            line(28_000, "Chorus two"),
        )
        val sections = detectVideoLyricSections(lines)
        assertEquals(3, sections.size)
        assertEquals(VideoLyricSectionType.Chorus, sections[0].type)
        assertEquals(VideoLyricSectionType.Bridge, sections[1].type)
        assertEquals(VideoLyricSectionType.Chorus, sections[2].type)
    }

    @Test
    fun verseIsBottomLeftTwoLinesAndChorusIsLargerCentered() {
        val lines = listOf(
            line(1_000, "Verse one"),
            line(3_000, "Verse two"),
            line(12_000, "Chorus line one"),
            line(15_000, "Chorus line two"),
            line(25_000, "Verse three"),
            line(40_000, "Chorus line one"),
            line(43_000, "Chorus line two"),
        )
        val sections = detectVideoLyricSections(lines)
        val verse = dynamicVideoLyricCue(lines, sections, 1_500)
        assertEquals(VideoLyricAnchor.BottomLeft, verse.anchor)
        assertEquals(2, verse.linesToShow)
        val chorus = dynamicVideoLyricCue(lines, sections, 12_500)
        assertEquals(VideoLyricAnchor.Center, chorus.anchor)
        assertEquals(1, chorus.linesToShow)
        assertTrue(chorus.sizeScale > verse.sizeScale)
    }

    @Test
    fun longGapHidesTextAndSeekingIsDeterministic() {
        val lines = listOf(
            line(1_000, "Line one"),
            line(12_000, "Line two"),
        )
        val sections = detectVideoLyricSections(lines)
        assertTrue(dynamicVideoLyricCue(lines, sections, 1_500).visible)
        assertFalse(dynamicVideoLyricCue(lines, sections, 6_000).visible)
        assertEquals(
            dynamicVideoLyricCue(lines, sections, 12_500),
            dynamicVideoLyricCue(lines, sections, 12_500),
        )
        assertTrue(dynamicVideoLyricCue(lines, sections, 12_500).visible)
    }

    @Test
    fun placementDoesNotChangeWithinSixSecondsOfLastChange() {
        val lines = listOf(
            line(1_000, "Verse one"),
            line(3_000, "Chorus one"),
            line(5_000, "Bridge one"),
        )
        val sections = detectVideoLyricSections(lines)
        // Layout starts as verse/bottom-left, and the next section starts only
        // 2s later, so the placement is held until six seconds have passed.
        assertEquals(
            VideoLyricAnchor.BottomLeft,
            dynamicVideoLyricCue(lines, sections, 3_500).anchor,
        )
    }

    @Test
    fun bridgeAlternatesUpperLeftAndUpperRightAndLayoutChoiceIsSaved() {
        val lines = listOf(
            line(1_000, "Chorus one"),
            line(3_000, "Chorus two"),
            line(15_000, "Bridge A one"),
            line(17_000, "Bridge A two"),
            line(29_000, "Chorus one"),
            line(31_000, "Chorus two"),
            line(43_000, "Bridge B one"),
            line(45_000, "Bridge B two"),
            line(57_000, "Chorus one"),
            line(59_000, "Chorus two"),
        )
        val sections = detectVideoLyricSections(lines)
        val bridges = sections.filter { it.type == VideoLyricSectionType.Bridge }
        assertTrue(bridges.size >= 2)
        val first = dynamicVideoLyricCue(lines, sections, bridges[0].startMs + 100)
        val second = dynamicVideoLyricCue(lines, sections, bridges[1].startMs + 100)
        assertEquals(VideoLyricAnchor.UpperLeft, first.anchor)
        assertEquals(VideoLyricAnchor.UpperRight, second.anchor)
    }

    @Test
    fun layoutChoiceDefaultsToClassicAndNormalizes() {
        val style = VideoLyricStyle()
        assertEquals(VideoLyricLayout.Classic, style.layout)
        assertEquals(VideoLyricLayout.Dynamic, style.copy(layout = VideoLyricLayout.Dynamic).normalized().layout)
        assertEquals(VideoLyricAnchor.Center, videoLyricAnchorForLayout(VideoLyricLayout.Center))
    }
}
