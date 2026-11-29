package com.music.bitchord.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The humming stage, offline and deterministic: synthetic hummed notes in, the
 * interval contour out, and the comparisons that decide whether two hums are
 * the same tune.
 *
 * Nothing here records audio or reaches a network, so the tracker can be
 * exercised exactly as it runs on a phone: the buffer is mono 16-bit PCM at
 * [SAMPLE_RATE], which is what [PcmRecording.resampledTo] hands every
 * recogniser.
 */
class MelodyContourTest {

    @Test
    fun `a hummed arpeggio produces the steps that were hummed`() {
        // C4 E4 G4 C5: up four semitones, three, then five.
        val contour = MelodyContours.extract(notes(60, 64, 67, 72), SAMPLE_RATE)
        assertFalse("no pitch was tracked", contour.isEmpty)
        assertTrue("too few voiced frames: ${contour.voicedFrames}", contour.voicedFrames > 10)
        val expected = MelodyContour(listOf(4, 3, 5))
        assertTrue(
            "steps were ${contour.intervals}, not $expected",
            MelodyContours.similarity(contour, expected) >= 0.8f,
        )
    }

    @Test
    fun `the same tune an octave lower has the same steps`() {
        val high = MelodyContours.extract(notes(60, 64, 67, 72), SAMPLE_RATE)
        val low = MelodyContours.extract(notes(48, 52, 55, 60), SAMPLE_RATE)
        assertFalse(low.isEmpty)
        // Octave invariance is the point of tracking intervals rather than
        // pitches: a man humming what a woman hummed has to match.
        assertEquals(high.intervals, low.intervals)
        assertEquals(1f, MelodyContours.similarity(high, low), 0.001f)
    }

    @Test
    fun `the same tune in another key has the same steps`() {
        val inC = MelodyContours.extract(notes(60, 64, 67, 72), SAMPLE_RATE)
        // The same shape five semitones up, as if hummed along to a song in F.
        val inF = MelodyContours.extract(notes(65, 69, 72, 77), SAMPLE_RATE)
        assertFalse(inF.isEmpty)
        assertEquals(inC.intervals, inF.intervals)
        assertTrue(MelodyContours.matches(inC, inF))
    }

    @Test
    fun `a different tune falls below the match threshold`() {
        val arpeggio = MelodyContours.extract(notes(60, 64, 67, 72), SAMPLE_RATE)
        val falling = MelodyContours.extract(notes(72, 69, 65, 62), SAMPLE_RATE)
        assertFalse(falling.isEmpty)
        val score = MelodyContours.similarity(arpeggio, falling)
        assertTrue("a descending line scored $score against an arpeggio", score < MelodyContours.MATCH_THRESHOLD)
        assertFalse(MelodyContours.matches(arpeggio, falling))
    }

    @Test
    fun `a contour matches itself exactly`() {
        val contour = MelodyContour(listOf(2, 2, 3, -1, 5))
        assertEquals(1f, MelodyContours.similarity(contour, contour), 0.0001f)
        assertTrue(MelodyContours.matches(contour, MelodyContour(listOf(2, 2, 3, -1, 5))))
    }

    @Test
    fun `a note held twice as long still matches`() {
        // Hums are not metronomic: the same phrase arrives with notes held
        // longer, which repeats an interval in the tracked contour.
        val plain = MelodyContour(listOf(4, 3, 5))
        val held = MelodyContour(listOf(4, 4, 3, 3, 5, 5))
        assertTrue("held contour scored ${MelodyContours.similarity(plain, held)}", MelodyContours.matches(plain, held))
    }

    @Test
    fun `an empty contour never matches`() {
        assertEquals(MelodyContour.EMPTY, MelodyContours.extract(ShortArray(SAMPLE_RATE), SAMPLE_RATE))
        assertEquals(0f, MelodyContours.similarity(MelodyContour.EMPTY, MelodyContour(listOf(2, 3))), 0f)
        assertFalse(MelodyContours.matches(MelodyContour.EMPTY, MelodyContour.EMPTY))
    }

    @Test
    fun `the learned melody cache answers the same hum and forgets a different one`() {
        val store = MelodySignatureStore(file = null)
        val song = RecognizedSong(title = "Somewhere Only We Know", artist = "Keane")
        val hummed = MelodyContour(listOf(2, 2, -3, 5, -2))
        store.remember(song, hummed)
        assertEquals(1, store.size)

        val again = store.recall(hummed)
        assertEquals(listOf(song), again)

        // A tune the app has never heard is a miss, not the least-bad match.
        assertTrue(store.recall(MelodyContour(listOf(-5, -5, 7, -4, 6))).isEmpty())

        // Nothing is learned from silence.
        store.remember(RecognizedSong("Silence", ""), MelodyContour.EMPTY)
        assertEquals(1, store.size)
    }

    @Test
    fun `a melody cache survives a restart`() {
        val file = File.createTempFile("melody-signatures", ".json")
        try {
            val song = RecognizedSong(title = "Dreams", artist = "Fleetwood Mac")
            MelodySignatureStore(file).remember(song, MelodyContour(listOf(3, -2, 4, 2)))

            val reopened = MelodySignatureStore(file)
            assertEquals(1, reopened.size)
            assertEquals(listOf(song), reopened.recall(MelodyContour(listOf(3, -2, 4, 2))))
        } finally {
            file.delete()
        }
    }

    /**
     * [midis] hummed in order, a third of a second each.
     *
     * Each note is a plain sine with a short fade at both ends, so the buffer
     * has no clicks for the tracker to mistake for onsets, and its amplitude is
     * far above the silence gate.
     */
    private fun notes(vararg midis: Int, millis: Int = 350): ShortArray {
        val samples = ArrayList<Short>()
        for (midi in midis) {
            val hz = 440.0 * 2.0.pow((midi - 69) / 12.0)
            val count = SAMPLE_RATE * millis / 1_000
            for (index in 0 until count) {
                val fade = when {
                    index < 240 -> index / 240.0
                    index > count - 240 -> (count - index) / 240.0
                    else -> 1.0
                }
                val value = 8_000.0 * fade * sin(2.0 * PI * hz * index / SAMPLE_RATE)
                samples.add(value.roundToInt().toShort())
            }
        }
        return samples.toShortArray()
    }
}
