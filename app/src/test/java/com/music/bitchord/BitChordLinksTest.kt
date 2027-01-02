package com.music.bitchord

import com.music.bitchord.playback.BitChordLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URLEncoder

class BitChordLinksTest {

    private val videoId = "dQw4w9WgXcQ"

    @Test
    fun slugLowercasesAndUsesHyphens() {
        assertEquals("never-gonna-give-you-up", BitChordLinks.slug("Never Gonna Give You Up"))
    }

    @Test
    fun slugStripsPunctuation() {
        assertEquals("hello-world", BitChordLinks.slug("  Hello,   World!  "))
        assertEquals("its-a-test", BitChordLinks.slug("It's (a) test..."))
    }

    @Test
    fun slugKeepsHindiLettersAndVowelMarks() {
        val expected = URLEncoder.encode("काला-चश्मा", "UTF-8")
        assertEquals(expected, BitChordLinks.slug("काला चश्मा"))
    }

    @Test
    fun slugLimitsLengthToSixtyCharacters() {
        assertEquals("a".repeat(60), BitChordLinks.slug("a".repeat(100)))
    }

    @Test
    fun slugIsEmptyForOnlyPunctuation() {
        assertEquals("", BitChordLinks.slug("!!! ..."))
    }

    @Test
    fun buildIncludesSongAndVideo() {
        assertEquals(
            "https://tejas-ma.github.io/t/?song=never-gonna-give-you-up&v=$videoId",
            BitChordLinks.build(videoId, "Never Gonna Give You Up"),
        )
    }

    @Test
    fun buildOmitsEmptySong() {
        assertEquals(
            "https://tejas-ma.github.io/t/?v=$videoId",
            BitChordLinks.build(videoId, ""),
        )
    }

    @Test
    fun parseReadsTheWebLink() {
        assertEquals(videoId, BitChordLinks.parse("https://tejas-ma.github.io/t/?song=test&v=$videoId"))
        assertEquals(videoId, BitChordLinks.parse("https://tejas-ma.github.io/t/?v=$videoId"))
    }

    @Test
    fun parseReadsTheCustomScheme() {
        assertEquals(videoId, BitChordLinks.parse("bitchord://track/$videoId"))
    }

    @Test
    fun parseRejectsInvalidIdsAndOtherLinks() {
        assertNull(BitChordLinks.parse("https://tejas-ma.github.io/t/?v=tooShort"))
        assertNull(BitChordLinks.parse("https://tejas-ma.github.io/t/?song=test"))
        assertNull(BitChordLinks.parse("https://example.com/t/?v=$videoId"))
        assertNull(BitChordLinks.parse("bitchord://track/short"))
        assertNull(BitChordLinks.parse("https://tejas-ma.github.io/other/?v=$videoId"))
    }
}
