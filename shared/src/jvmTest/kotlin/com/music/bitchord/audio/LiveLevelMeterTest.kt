package com.music.bitchord.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * The two halves of the recognition waveform: the decibel curve a capture's
 * RMS is drawn on, and the meter that smooths it for the eye.
 *
 * The bug these guard against was visible rather than audible: the song path
 * fed the waveform a linear fraction of full scale, so a track playing across
 * the room — and a hum at a normal distance — arrived as a nearly flat line
 * while voice search's recogniser-driven bars moved. Nothing here records
 * audio; the numbers are what a real microphone produces.
 */
class LiveLevelMeterTest {

    @Test
    fun `a quiet capture is drawn well above the floor`() {
        // -34 dBFS: a track playing out loud a couple of metres away.
        val level = levelOfRms(0.02)
        assertTrue("a quiet capture scored $level", level > 0.45f && level < 0.75f)
    }

    @Test
    fun `a close voice fills the waveform without overflowing`() {
        assertEquals(1f, levelOfRms(0.2), 0.0001f)
        assertEquals(1f, levelOfRms(1.0), 0.0001f)
    }

    @Test
    fun `room noise stays at the floor`() {
        assertEquals(0f, levelOfRms(0.0), 0f)
        assertEquals(0f, levelOfRms(0.0004), 0f)
    }

    @Test
    fun `a buffer of quiet audio produces a visible amplitude`() {
        // 2% of full scale, which is what a phone on a table beside a speaker
        // hears: the old linear curve put this below a tenth of the height.
        val samples = ShortArray(SAMPLE_RATE / 10) { index ->
            (0.02 * 32_767.0 * sin(2.0 * PI * 220.0 * index / SAMPLE_RATE)).toInt().toShort()
        }
        val level = amplitudeOf(samples)
        assertTrue("a quiet buffer scored $level", level > 0.3f)
    }

    @Test
    fun `a steady quiet hum is lifted to the waveform's upper half`() {
        val meter = LiveLevelMeter()
        var level = 0f
        repeat(8) { level = meter.accept(0.02f) }
        assertTrue("a quiet steady source settled at $level", level > 0.4f)
    }

    @Test
    fun `a loud source fills the waveform`() {
        val meter = LiveLevelMeter()
        var level = 0f
        repeat(10) { level = meter.accept(0.9f) }
        assertTrue("a loud source settled at $level", level > 0.9f)
    }

    @Test
    fun `the level falls back slowly rather than snapping to silence`() {
        val meter = LiveLevelMeter()
        repeat(10) { meter.accept(0.9f) }
        repeat(4) { meter.accept(0f) }
        val falling = meter.value
        assertTrue("four quiet frames dropped the level to $falling", falling > 0.3f)
        repeat(30) { meter.accept(0f) }
        assertTrue("the level never came down: ${meter.value}", meter.value < 0.05f)
    }

    @Test
    fun `reset leaves nothing of the last capture behind`() {
        val meter = LiveLevelMeter()
        repeat(10) { meter.accept(0.9f) }
        meter.reset()
        assertEquals(0f, meter.value, 0f)
        // The next capture starts from silence, not from the old peak.
        val first = meter.accept(0.02f)
        assertTrue("the first reading of a new capture was $first", first < 0.5f)
    }
}
