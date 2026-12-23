package com.music.bitchord.playback.audio

import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.dsp.SubHarmonicSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubHarmonicTest {
    private val sampleRate = 48_000

    private fun runSine(
        freqHz: Double,
        amp: Float,
        levelPercent: Float = 60f,
        frames: Int = 48_000,
    ): FloatArray {
        val p = SubHarmonicProcessor()
        p.configure(sampleRate, 2)
        p.applySettings(SubHarmonicSettings(enabled = true, levelPercent = levelPercent))
        p.configure(sampleRate, 2)
        val block = AudioBlock(2, frames)
        for (f in 0 until frames) {
            val v = (amp * sin(2.0 * PI * freqHz * f / sampleRate)).toFloat()
            block.samples[f * 2] = v
            block.samples[f * 2 + 1] = v
        }
        block.reset(frames)
        // Process in blocks to match the real chain.
        var pos = 0
        while (pos < frames) {
            val n = minOf(4096, frames - pos)
            // Shift the window to the front of a scratch block.
            val scratch = AudioBlock(2, n)
            for (k in 0 until n) {
                scratch.samples[k * 2] = block.samples[(pos + k) * 2]
                scratch.samples[k * 2 + 1] = block.samples[(pos + k) * 2 + 1]
            }
            scratch.reset(n)
            p.process(scratch)
            for (k in 0 until n) {
                block.samples[(pos + k) * 2] = scratch.samples[k * 2]
                block.samples[(pos + k) * 2 + 1] = scratch.samples[k * 2 + 1]
            }
            pos += n
        }
        return block.samples.copyOf()
    }

    private fun goertzelAmp(samples: FloatArray, channel: Int, freqHz: Double, from: Int, to: Int): Double {
        val n = to - from
        val w = 2.0 * PI * freqHz / sampleRate
        var re = 0.0
        var im = 0.0
        for (i in from until to) {
            val v = samples[i * 2 + channel].toDouble()
            re += v * kotlin.math.cos(w * i)
            im += v * kotlin.math.sin(w * i)
        }
        return 2.0 * kotlin.math.sqrt(re * re + im * im) / n
    }

    @Test
    fun `80 Hz sine produces 40 Hz component at expected level`() {
        val amp = 0.5f
        val level = 60f
        val out = runSine(80.0, amp, level)
        val sub40 = goertzelAmp(out, 0, 40.0, 24_000, 48_000)
        val sub40R = goertzelAmp(out, 1, 40.0, 24_000, 48_000)
        val expected = amp * (level / 100f) * SubHarmonicSettings.MAX_MIX * SubHarmonicProcessor.ENVELOPE_SCALE
        assertTrue("40 Hz component $sub40 vs expected $expected", sub40 > expected * 0.5 && sub40 < expected * 1.6)
        assertEquals("sub is mixed equally to both channels", sub40, sub40R, 1e-4)
        // Fundamental 80 Hz should still be present (sub is additive, not replacing).
        val fund80 = goertzelAmp(out, 0, 80.0, 24_000, 48_000)
        assertTrue("80 Hz fundamental $fund80", fund80 > amp * 0.5)
    }

    @Test
    fun `no DC offset in output`() {
        val out = runSine(80.0, 0.5f)
        var sum = 0.0
        for (f in 24_000 until 48_000) sum += out[f * 2].toDouble()
        val mean = sum / 24_000
        assertTrue("DC mean $mean", abs(mean) < 1e-4)
    }

    @Test
    fun `no output when input has no low content`() {
        val out = runSine(1_000.0, 0.5f, 100f)
        var maxResidual = 0.0
        for (f in 0 until 48_000) {
            val input = 0.5 * sin(2.0 * PI * 1_000.0 * f / sampleRate)
            val residual = abs(out[f * 2] - input)
            if (residual > maxResidual) maxResidual = residual
        }
        assertTrue("no sub-harmonic for 1 kHz input (max residual $maxResidual)", maxResidual < 1e-4)
    }

    @Test
    fun `silence in gives silence out with no tail`() {
        val p = SubHarmonicProcessor()
        p.configure(sampleRate, 2)
        p.applySettings(SubHarmonicSettings(enabled = true, levelPercent = 100f))
        p.configure(sampleRate, 2)
        val silent = AudioBlock(2, 4096)
        silent.reset(4096)
        p.process(silent)
        for (i in 0 until 4096 * 2) assertEquals(0f, silent.samples[i], 0f)
        // A burst followed by silence must end in exact zeros.
        val frames = 48_000
        val block = AudioBlock(2, frames)
        for (f in 0 until frames) {
            val v = if (f < 12_000) (0.5 * sin(2.0 * PI * 80.0 * f / sampleRate)).toFloat() else 0f
            block.samples[f * 2] = v
            block.samples[f * 2 + 1] = v
        }
        block.reset(frames)
        p.process(block)
        for (f in 24_000 until frames) {
            assertEquals(0f, block.samples[f * 2], 0f)
            assertEquals(0f, block.samples[f * 2 + 1], 0f)
        }
    }

    @Test
    fun `inactive and mono pass through untouched`() {
        val frames = 1024
        val block = AudioBlock(2, frames)
        val src = FloatArray(frames * 2) { sin(it * 0.07).toFloat() * 0.4f }
        src.copyInto(block.samples)
        block.reset(frames)
        val p = SubHarmonicProcessor()
        p.configure(sampleRate, 2)
        p.process(block)
        for (i in src.indices) assertEquals(src[i].toRawBits(), block.samples[i].toRawBits())

        val mono = AudioBlock(1, frames)
        for (i in 0 until frames) mono.samples[i] = src[i * 2]
        mono.reset(frames)
        val before = mono.samples.copyOf()
        val pm = SubHarmonicProcessor()
        pm.configure(sampleRate, 1)
        pm.applySettings(SubHarmonicSettings(enabled = true, levelPercent = 100f))
        pm.configure(sampleRate, 1)
        pm.process(mono)
        for (i in 0 until frames) assertEquals(before[i].toRawBits(), mono.samples[i].toRawBits())
    }

    @Test
    fun `route hint reports sub-bass capability by output kind`() {
        assertTrue(AudioRouting.canUsuallyReproduceSubBass(AudioRouting.Kind.WIRED))
        assertTrue(AudioRouting.canUsuallyReproduceSubBass(AudioRouting.Kind.USB))
        assertTrue(AudioRouting.canUsuallyReproduceSubBass(AudioRouting.Kind.HDMI))
        assertFalse(AudioRouting.canUsuallyReproduceSubBass(AudioRouting.Kind.PHONE))
        assertFalse(AudioRouting.canUsuallyReproduceSubBass(AudioRouting.Kind.BLUETOOTH))
        assertFalse(AudioRouting.canUsuallyReproduceSubBass(AudioRouting.Kind.OTHER))
    }
}
