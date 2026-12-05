package com.music.bitchord.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.sound.sampled.AudioSystem

/**
 * The parts of desktop microphone selection that can be checked without audio
 * hardware: the fallback order, the Linux mixer priority, and the states the
 * Identify-song sheet distinguishes.
 */
class MicrophoneDiscoveryTest {

    @Test
    fun `formats cover the PulseAudio and PipeWire rates in mono and stereo`() {
        val formats = MicDiscoveryRules.FORMAT_CANDIDATES.map { (rate, channels) -> audioFormat(rate, channels) }

        // Every candidate is signed 16-bit little-endian PCM, the only encoding
        // both recognisers consume.
        formats.forEach { format ->
            assertEquals(16, format.sampleSizeInBits)
            assertFalse(format.isBigEndian)
            assertTrue(format.channels == 1 || format.channels == 2)
        }
        val rates = MicDiscoveryRules.FORMAT_CANDIDATES.map { it.first }.toSet()
        assertTrue(48_000 in rates)
        assertTrue(44_100 in rates)
        assertTrue(16_000 in rates)
        // Mono is tried before stereo at the same rate so the unrecognised
        // stereo line is not the first thing a mixer is asked for.
        val firstStereo = MicDiscoveryRules.FORMAT_CANDIDATES.indexOfFirst { it.second == 2 }
        val monoCandidates = MicDiscoveryRules.FORMAT_CANDIDATES.take(firstStereo)
        assertTrue(monoCandidates.isNotEmpty())
        assertTrue(monoCandidates.all { it.second == 1 })
    }

    @Test
    fun `PipeWire and PulseAudio mixers sort ahead of raw ALSA nodes`() {
        val ordered = MicDiscoveryRules.orderMixerNames(
            listOf(
                "hw:0,0" to "Raw ALSA hardware",
                "plughw:1,0" to "Raw ALSA plugin",
                "default" to "Default device",
                "PulseAudio Mixer" to "PulseAudio",
                "PipeWire Sound Server" to "PipeWire",
            ),
        )
        assertEquals("PipeWire Sound Server", ordered.first())
        val pulse = ordered.indexOf("PulseAudio Mixer")
        val defaultIndex = ordered.indexOf("default")
        val rawHw = ordered.indexOf("hw:0,0")
        val rawPlugin = ordered.indexOf("plughw:1,0")
        assertTrue(pulse < defaultIndex)
        assertTrue(defaultIndex < rawHw)
        assertTrue(defaultIndex < rawPlugin)
    }

    @Test
    fun `an empty mixer list is no device, not an open failure`() {
        assertFalse(MicDiscoveryRules.hasCaptureDevice(emptyList()))
        assertFalse(MicDiscoveryRules.hasCaptureDevice(listOf(false, false)))
        assertTrue(MicDiscoveryRules.hasCaptureDevice(listOf(false, true)))

        // The state the modal reads for a PC with no microphone at all.
        assertEquals(RecognitionResult.NoMicrophone, recognitionUnavailable(available = false))
        // An available recorder must never be reported as missing; the listen
        // continues to the capture and reports whatever it heard.
        assertNotEquals(RecognitionResult.NoMicrophone, recognitionUnavailable(available = true))
    }

    @Test
    fun `amplitude normalisation stays inside the waveform range and rises with loudness`() {
        assertEquals(0f, levelOfRms(0.0), 0f)
        val quiet = levelOfRms(0.002)
        val room = levelOfRms(0.01)
        val voice = levelOfRms(0.2)
        val loud = levelOfRms(1.0)
        assertTrue(quiet >= 0f)
        assertTrue(quiet < room)
        assertTrue(room < voice)
        assertTrue(voice <= 1f)
        assertEquals(1f, loud, 0f)

        // A synthetically constant capture is in range and non-zero, so the
        // waveform has something to draw for real input.
        val samples = ShortArray(1_600) { 3_000 }
        val level = amplitudeOf(samples)
        assertTrue(level in 0.01f..1f)
    }

    @Test
    fun `live level meter normalises, stays bounded and resets to flat`() {
        val meter = LiveLevelMeter()
        val readings = listOf(0.05f, 0.4f, 0.9f, 0.3f, 0.0f)
        readings.forEach { reading ->
            val level = meter.accept(reading)
            assertTrue("level $level out of range", level in 0f..1f)
        }
        meter.reset()
        assertEquals(0f, meter.value, 0f)
    }

    @Test
    fun `a real-machine probe either finds a line or reports none, never throws`() {
        // Runs on CI with no audio device: the result is a state, not an
        // exception, which is what lets the sheet show "No microphone detected".
        val availability = runCatching { DesktopMicrophones.availability() }.getOrNull()
        assertTrue(availability != null)
        assertTrue(availability in MicAvailability.entries)
        assertTrue(runCatching { AudioSystem.getMixerInfo() }.isSuccess)
    }
}
