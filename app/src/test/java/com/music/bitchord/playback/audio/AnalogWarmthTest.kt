package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.AnalogWarmthSettings
import com.music.bitchord.playback.dsp.WarmthModel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalogWarmthTest {
    private val sampleRate = 48_000
    private val blockFrames = 16_384

    private fun processCapture(
        model: WarmthModel,
        freqHz: Double,
        amp: Float,
        drivePercent: Float = 75f,
        tonePercent: Float = 50f,
        mixPercent: Float = 100f,
        blocks: Int = 3,
    ): FloatArray {
        val p = AnalogWarmthProcessor()
        p.configure(sampleRate, 2)
        p.applySettings(
            AnalogWarmthSettings(
                enabled = true,
                model = model,
                drivePercent = drivePercent,
                tonePercent = tonePercent,
                mixPercent = mixPercent,
            ),
        )
        p.configure(sampleRate, 2)
        var frameBase = 0
        var last = FloatArray(0)
        repeat(blocks) {
            val block = AudioBlock(2, blockFrames)
            for (f in 0 until blockFrames) {
                val v = (amp * sin(2.0 * PI * freqHz * (frameBase + f) / sampleRate)).toFloat()
                block.samples[f * 2] = v
                block.samples[f * 2 + 1] = v
            }
            block.reset(blockFrames)
            p.process(block)
            last = block.samples.copyOf()
            frameBase += blockFrames
        }
        return last
    }

    private fun toneAmp(samples: FloatArray, freqHz: Double, channel: Int = 0): Double {
        val n = samples.size / 2
        val w = 2.0 * PI * freqHz / sampleRate
        var re = 0.0
        var im = 0.0
        for (i in 0 until n) {
            // Hann window to suppress leakage between bins.
            val win = 0.5 - 0.5 * cos(2.0 * PI * i / (n - 1))
            val v = samples[i * 2 + channel] * win
            re += v * cos(w * i)
            im += v * sin(w * i)
        }
        return 2.0 * sqrt(re * re + im * im) / n
    }

    @Test
    fun `null at zero drive and zero mix`() {
        val frames = 4096
        val source = FloatArray(frames * 2) { sin(it * 0.031).toFloat() * 0.4f }
        for (settings in listOf(
            AnalogWarmthSettings(enabled = true, drivePercent = 0f, mixPercent = 100f),
            AnalogWarmthSettings(enabled = true, drivePercent = 80f, mixPercent = 0f),
            AnalogWarmthSettings(enabled = false, drivePercent = 80f, mixPercent = 100f),
        )) {
            val p = AnalogWarmthProcessor()
            p.configure(sampleRate, 2)
            p.applySettings(settings)
            p.configure(sampleRate, 2)
            val block = AudioBlock(2, frames)
            source.copyInto(block.samples)
            block.reset(frames)
            p.process(block)
            assertFalse(p.isActive)
            for (i in source.indices) {
                assertEquals("sample $i for $settings", source[i].toRawBits(), block.samples[i].toRawBits())
            }
        }
    }

    @Test
    fun `mono and multichannel pass through untouched and latency is reported`() {
        val frames = 1024
        val src = FloatArray(frames * 2) { sin(it * 0.05).toFloat() * 0.5f }
        val mono = AudioBlock(1, frames)
        for (i in 0 until frames) mono.samples[i] = src[i * 2]
        mono.reset(frames)
        val monoBefore = mono.samples.copyOf()
        val p = AnalogWarmthProcessor()
        p.configure(sampleRate, 1)
        p.applySettings(AnalogWarmthSettings(enabled = true, drivePercent = 80f, mixPercent = 100f))
        p.configure(sampleRate, 1)
        p.process(mono)
        for (i in 0 until frames) assertEquals(monoBefore[i].toRawBits(), mono.samples[i].toRawBits())
        assertEquals(0, p.latencyFrames)

        val stereo = AnalogWarmthProcessor()
        stereo.configure(sampleRate, 2)
        stereo.applySettings(AnalogWarmthSettings(enabled = true, drivePercent = 80f, mixPercent = 100f))
        stereo.configure(sampleRate, 2)
        assertEquals(AnalogWarmthProcessor.LATENCY_FRAMES, stereo.latencyFrames)
        assertEquals(48, stereo.latencyFrames)
    }

    @Test
    fun `harmonic content differs per model`() {
        val amp = 0.3f
        val tube = processCapture(WarmthModel.TUBE, 1000.0, amp, drivePercent = 75f)
        val tape = processCapture(WarmthModel.TAPE, 1000.0, amp, drivePercent = 75f)
        val tube1 = toneAmp(tube, 1000.0)
        val tube2 = toneAmp(tube, 2000.0)
        val tape1 = toneAmp(tape, 1000.0)
        val tape2 = toneAmp(tape, 2000.0)
        val tape3 = toneAmp(tape, 3000.0)
        fun db(x: Double, ref: Double) = 20.0 * log10((x / ref).coerceAtLeast(1e-12))
        assertTrue("tube fundamental $tube1", tube1 > amp * 0.2)
        assertTrue("tube even harmonic ${db(tube2, tube1)} dB", db(tube2, tube1) > -45.0)
        assertTrue(
            "tube second harmonic should dominate tape's: tube=${db(tube2, tube1)} tape=${db(tape2, tape1)}",
            db(tube2, tube1) > db(tape2, tape1) + 15.0,
        )
        assertTrue("tape odd harmonic ${db(tape3, tape1)} dB", db(tape3, tape1) > -45.0)
        assertTrue("tape is symmetric so second harmonic is low: ${db(tape2, tape1)}", db(tape2, tape1) < -50.0)
        // DC offset is removed.
        var mean = 0.0
        for (i in 0 until tube.size step 2) mean += tube[i]
        mean /= (tube.size / 2)
        assertTrue("tube DC $mean", abs(mean) < 1e-3)
    }

    @Test
    fun `aliasing products stay 60 dB below the fundamental across a stepped sweep`() {
        val amp = 0.25f
        for (model in WarmthModel.entries) {
            for (freq in listOf(9_000.0, 13_000.0, 17_000.0)) {
                val out = processCapture(model, freq, amp, drivePercent = 80f, mixPercent = 100f)
                val fundamental = toneAmp(out, freq)
                assertTrue("${model.name} $freq fund $fundamental", fundamental > amp * 0.1)
                var maxAlias = 0.0
                var maxAliasFreq = 0.0
                for (n in 2..8) {
                    val product = n * freq
                    if (product <= sampleRate / 2.0) continue
                    val m = product % sampleRate
                    val alias = if (m > sampleRate / 2.0) sampleRate - m else m
                    if (alias < 100.0 || abs(alias - freq) < 300.0) continue
                    val a = toneAmp(out, alias)
                    if (a > maxAlias) {
                        maxAlias = a
                        maxAliasFreq = alias
                    }
                }
                val relDb = 20.0 * log10((maxAlias / fundamental).coerceAtLeast(1e-15))
                assertTrue(
                    "${model.name} ${freq}Hz alias ${maxAliasFreq}Hz is ${relDb} dB",
                    relDb <= -60.0,
                )
            }
        }
    }

    @Test
    fun `silence in gives silence out and parameter changes are smoothed`() {
        val p = AnalogWarmthProcessor()
        p.configure(sampleRate, 2)
        p.applySettings(AnalogWarmthSettings(enabled = true, model = WarmthModel.TUBE, drivePercent = 80f, mixPercent = 100f))
        p.configure(sampleRate, 2)
        val silent = AudioBlock(2, 4096)
        silent.reset(4096)
        p.process(silent)
        for (i in 0 until 4096 * 2) assertEquals(0f, silent.samples[i], 0f)

        // Switch model/tone mid-stream; first 64-frame block must not slam the mix.
        p.applySettings(AnalogWarmthSettings(enabled = true, model = WarmthModel.TAPE, drivePercent = 100f, tonePercent = 0f, mixPercent = 100f))
        val block = AudioBlock(2, 64)
        for (f in 0 until 64) {
            val v = (0.8f * sin(2.0 * PI * 440.0 * f / sampleRate)).toFloat()
            block.samples[f * 2] = v
            block.samples[f * 2 + 1] = v
        }
        block.reset(64)
        p.process(block)
        for (f in 0 until 64) {
            val v = block.samples[f * 2]
            assertTrue("no jump/NaN at $f: $v", v.isFinite() && abs(v) < 1.2f)
        }
    }
}
