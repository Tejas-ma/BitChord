package com.music.bitchord.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the singing stage searches for.
 *
 * A recogniser transcribes a sung line with the syllables that carried the tune
 * mixed into the words. Searching those finds nothing, so the normaliser's job
 * is to keep the words that mean something and drop the ones that only meant a
 * pitch.
 */
class SungLyricsTest {

    @Test
    fun `fillers and punctuation are stripped from a sung line`() {
        assertEquals(
            "I can't stop the feeling",
            SungLyrics.searchPhrase("La la la, I can't stop the feeling! Oh oh oh"),
        )
    }

    @Test
    fun `a line that is only humming has nothing to search`() {
        assertEquals("", SungLyrics.normalize("mmm hmm laaa da da ooh"))
        assertNull(SungLyrics.searchPhrase("La la la, mmm, ooh ooh"))
    }

    @Test
    fun `drawn-out fillers are recognised as fillers`() {
        assertTrue(SungLyrics.isFiller("laaa"))
        assertTrue(SungLyrics.isFiller("Oooh"))
        assertTrue(SungLyrics.isFiller("mmmm"))
        assertTrue(SungLyrics.isFiller("\u2019mm\u2019"))
        assertFalse(SungLyrics.isFiller("love"))
        assertFalse(SungLyrics.isFiller("laundry"))
        // A one-letter word is a lyric, not a drawn-out syllable.
        assertFalse(SungLyrics.isFiller("I"))
        // Words a line is made of stay even when they also fill a tune.
        assertFalse(SungLyrics.isFiller("hey"))
        assertFalse(SungLyrics.isFiller("yeah"))
    }

    @Test
    fun `contractions keep their apostrophe`() {
        assertEquals("Don't stop me now", SungLyrics.searchPhrase("Don't -- stop me now!"))
    }

    @Test
    fun `a long transcript is cut to a query a catalogue can handle`() {
        val line = (1..40).joinToString(" ") { "word$it" }
        val phrase = SungLyrics.searchPhrase(line)
        assertTrue(phrase != null)
        assertEquals(SungLyrics.MAX_WORDS, phrase!!.split(' ').size)
        assertEquals("word1", phrase.split(' ').first())
    }

    @Test
    fun `the heard words keep their order and case`() {
        val heard = "I said hey what's going on"
        assertEquals(heard, SungLyrics.searchPhrase(heard))
        // Punctuation is spacing, not part of the query.
        assertEquals(heard, SungLyrics.searchPhrase("I said, \"hey!\" \u2014 what's going on?"))
    }
}
