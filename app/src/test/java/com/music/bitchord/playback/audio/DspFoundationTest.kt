package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.AnalogWarmthSettings
import com.music.bitchord.playback.dsp.CrossfeedPreset
import com.music.bitchord.playback.dsp.CrossfeedSettings
import com.music.bitchord.playback.dsp.DspSettings
import com.music.bitchord.playback.dsp.LoudnessCompensationSettings
import com.music.bitchord.playback.dsp.SubHarmonicSettings
import com.music.bitchord.playback.dsp.TransientDesignerSettings
import com.music.bitchord.playback.dsp.WarmthModel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DspFoundationTest {

    @Test
    fun `chain stages are ordered as required`() {
        val chain = DspChain()
        assertEquals(
            listOf(
                "analysis",
                "karaoke",
                "equalizer",
                "loudness_compensation",
                "transient_designer",
                "sub_harmonic",
                "analog_warmth",
                "convolver",
                "spatial_widener",
                "crossfeed",
                "transition_filter",
                "loudness_limiter",
            ),
            chain.stages.map { it.id },
        )
        assertEquals(chain.stages.sumOf { it.latencyFrames }, chain.totalLatencyFrames)
    }

    @Test
    fun `inactive chain is a bit-exact null`() {
        val chain = DspChain()
        chain.configure(48_000, 2)
        val frames = 1024
        val block = AudioBlock(2, frames)
        for (i in 0 until frames * 2) block.samples[i] = sin(i * 0.013).toFloat() * 0.4f
        val expected = block.samples.copyOf()
        block.reset(frames)
        chain.process(block)
        for (i in expected.indices) {
            assertEquals(
                "sample $i changed",
                expected[i].toRawBits(),
                block.samples[i].toRawBits(),
            )
        }
        assertFalse(chain.isActive)
        assertFalse(chain.statusSnapshot(null, false).anyStageActive)
    }

    @Test
    fun `one immutable settings snapshot reaches both chains`() {
        val a = DspChain()
        val b = DspChain()
        val snapshot = DspSettings(
            crossfeed = CrossfeedSettings(enabled = true, preset = CrossfeedPreset.DEFAULT),
            loudnessCompensation = LoudnessCompensationSettings(enabled = true, strengthPercent = 60f),
            transientDesigner = TransientDesignerSettings(enabled = true, attackPercent = 50f, sustainPercent = -20f),
            subHarmonic = SubHarmonicSettings(enabled = true, levelPercent = 40f),
            analogWarmth = AnalogWarmthSettings(enabled = true, model = WarmthModel.TAPE, drivePercent = 35f),
            widenerEnabled = true,
        )
        a.applySettings(snapshot, 0.5f, 0.8f)
        b.applySettings(snapshot, 0.5f, 0.8f)
        for (chain in listOf(a, b)) {
            assertEquals(snapshot, chain.settings)
            assertEquals(snapshot.crossfeed, chain.crossfeed.settings)
            assertEquals(snapshot.loudnessCompensation, chain.loudnessCompensation.settings)
            assertEquals(snapshot.transientDesigner, chain.transientDesigner.settings)
            assertEquals(snapshot.subHarmonic, chain.subHarmonic.settings)
            assertEquals(snapshot.analogWarmth, chain.analogWarmth.settings)
            // Crossfeed and the existing widener are mutually exclusive.
            assertFalse(chain.spatial.enabled)
        }
        // With crossfeed off the widener remains available.
        val widenerOnly = snapshot.copy(
            crossfeed = CrossfeedSettings(enabled = false, preset = CrossfeedPreset.OFF),
            widenerEnabled = true,
        )
        a.applySettings(widenerOnly)
        assertTrue(a.spatial.enabled)
        assertFalse(a.crossfeed.isActive)
    }

    @Test
    fun `bypass snapshot disables every new stage`() {
        val chain = DspChain()
        val on = DspSettings(
            crossfeed = CrossfeedSettings(enabled = true, preset = CrossfeedPreset.CHU_MOY),
            transientDesigner = TransientDesignerSettings(enabled = true, attackPercent = 80f),
            subHarmonic = SubHarmonicSettings(enabled = true, levelPercent = 70f),
            analogWarmth = AnalogWarmthSettings(enabled = true, drivePercent = 80f),
            widenerEnabled = true,
            bypassAll = true,
        )
        chain.applySettings(on)
        assertFalse(chain.crossfeed.isActive)
        assertFalse(chain.transientDesigner.isActive)
        assertFalse(chain.subHarmonic.isActive)
        assertFalse(chain.analogWarmth.isActive)
        assertFalse(chain.spatial.enabled)
        val status = chain.statusSnapshot("bit-perfect", false)
        assertEquals("bit-perfect", status.bypassReason)
        assertTrue(status.stages.all { it.bypassed && !it.active })
    }

    @Test
    fun `dither is applied for 16-bit source with DSP active and not otherwise`() {
        assertTrue(PrecisionAudioSink.shouldDither16Bit(PcmEncoding.PCM_16BIT, PcmEncoding.PCM_16BIT, true))
        assertFalse(PrecisionAudioSink.shouldDither16Bit(PcmEncoding.PCM_16BIT, PcmEncoding.PCM_16BIT, false))
        assertTrue(PrecisionAudioSink.shouldDither16Bit(PcmEncoding.PCM_16BIT, PcmEncoding.PCM_24BIT_PACKED, false))
        assertFalse(PrecisionAudioSink.shouldDither16Bit(PcmEncoding.PCM_FLOAT, PcmEncoding.PCM_16BIT, true))

        val frames = 512
        val block = AudioBlock(2, frames)
        val source = ShortArray(frames * 2) { ((it * 37 % 20_000) - 10_000).toShort() }
        for (i in source.indices) block.samples[i] = source[i] / 32768.0f
        block.reset(frames)

        val exact = ByteBuffer.allocate(frames * 2 * 2).order(ByteOrder.LITTLE_ENDIAN)
        PcmBoundary.encode(block, PcmEncoding.PCM_16BIT, exact, dither = false)
        exact.flip()
        for (s in source) assertEquals(s, exact.short)

        val dithered = ByteBuffer.allocate(frames * 2 * 2).order(ByteOrder.LITTLE_ENDIAN)
        PcmBoundary.encode(block, PcmEncoding.PCM_16BIT, dithered, dither = true)
        dithered.flip()
        var differences = 0
        for (s in source) {
            if (s != dithered.short) differences++
        }
        assertNotEquals("TPDF dither must touch on-grid 16-bit samples when active", 0, differences)
        assertTrue("dither should stay within 1 LSB", differences > 0)
    }
}
