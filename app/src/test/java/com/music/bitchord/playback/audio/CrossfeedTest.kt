package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.CrossfeedPreset
import com.music.bitchord.playback.dsp.CrossfeedSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossfeedTest {
    private val sampleRate = 48_000

    private fun runSine(
        settings: CrossfeedSettings,
        freqHz: Double,
        leftOnly: Boolean,
        mono: Boolean = false,
        channels: Int = 2,
    ): FloatArray {
        val processor = CrossfeedProcessor()
        processor.configure(sampleRate, channels)
        processor.applySettings(settings)
        processor.configure(sampleRate, channels)
        val frames = 16_384
        val block = AudioBlock(channels, frames)
        for (f in 0 until frames) {
            val v = (0.25 * sin(2.0 * PI * freqHz * f / sampleRate)).toFloat()
            when {
                channels != 2 -> for (c in 0 until channels) block.samples[f * channels + c] = v
                mono -> {
                    block.samples[f * 2] = v
                    block.samples[f * 2 + 1] = v
                }
                leftOnly -> {
                    block.samples[f * 2] = v
                    block.samples[f * 2 + 1] = 0f
                }
                else -> {
                    block.samples[f * 2] = v
                    block.samples[f * 2 + 1] = v
                }
            }
        }
        block.reset(frames)
        processor.process(block)
        return block.samples.copyOf()
    }

    private fun rms(samples: FloatArray, channel: Int, channels: Int, from: Int, to: Int): Double {
        var sum = 0.0
        for (f in from until to) {
            val v = samples[f * channels + channel].toDouble()
            sum += v * v
        }
        return sqrt(sum / (to - from))
    }

    private fun ratioRightLeft(settings: CrossfeedSettings, freqHz: Double): Double {
        val out = runSine(settings, freqHz, leftOnly = true)
        val l = rms(out, 0, 2, 8192, 16_384)
        val r = rms(out, 1, 2, 8192, 16_384)
        return r / l
    }

    @Test
    fun `preset constants match published libbs2b values`() {
        assertEquals(700f, CrossfeedPreset.DEFAULT.cutoffHz)
        assertEquals(4.5f, CrossfeedPreset.DEFAULT.levelDb)
        assertEquals(700f, CrossfeedPreset.CHU_MOY.cutoffHz)
        assertEquals(6f, CrossfeedPreset.CHU_MOY.levelDb)
        assertEquals(650f, CrossfeedPreset.JAN_MEIER.cutoffHz)
        assertEquals(9.5f, CrossfeedPreset.JAN_MEIER.levelDb)
    }

    @Test
    fun `channel separation and frequency response for each preset`() {
        val presets = listOf(CrossfeedPreset.DEFAULT, CrossfeedPreset.CHU_MOY, CrossfeedPreset.JAN_MEIER)
        val lowRatios = ArrayList<Double>()
        for (preset in presets) {
            val settings = CrossfeedSettings(enabled = true, preset = preset)
            val low = ratioRightLeft(settings, 100.0)
            val mid = ratioRightLeft(settings, preset.cutoffHz.toDouble())
            val high = ratioRightLeft(settings, 10_000.0)
            lowRatios.add(low)
            // Low frequencies crossfeed strongly; high frequencies barely at all.
            assertTrue("${preset.name} low ratio $low", low > 0.2 && low < 0.95)
            assertTrue("${preset.name} mid $mid < low $low", mid < low)
            assertTrue("${preset.name} high $high < mid $mid", high < mid)
            assertTrue("${preset.name} high frequency separation $high", high < 0.15)
            // Attenuation never increases energy on the opposite channel beyond input.
            assertTrue("${preset.name} passive crossfeed", low < 1.0)
        }
        // Higher level = less crossfeed = more channel separation.
        assertTrue("Default > Chu Moy: $lowRatios", lowRatios[0] > lowRatios[1])
        assertTrue("Chu Moy > Jan Meier: $lowRatios", lowRatios[1] > lowRatios[2])
    }

    @Test
    fun `custom cutoff and level are honoured`() {
        val custom = CrossfeedSettings(
            enabled = true,
            preset = CrossfeedPreset.CUSTOM,
            cutoffHz = 400f,
            levelDb = 12f,
        )
        val r = ratioRightLeft(custom, 100.0)
        // feed = 10^((-12*5/6 - 3)/20) = 0.2239 -> ratio ~0.289.
        assertTrue("custom low ratio $r", abs(r - 0.29) < 0.08)
        val higherCutoff = custom.copy(cutoffHz = 1800f)
        val rHighCut = ratioRightLeft(higherCutoff, 400.0)
        val rLowCut = ratioRightLeft(custom, 400.0)
        assertTrue("higher cutoff feeds more at 400 Hz: $rHighCut vs $rLowCut", rHighCut > rLowCut)
    }

    @Test
    fun `mono input stays centred`() {
        val settings = CrossfeedSettings(enabled = true, preset = CrossfeedPreset.DEFAULT)
        val out = runSine(settings, 200.0, leftOnly = false, mono = true)
        for (f in 0 until out.size / 2) {
            assertEquals("frame $f left/right", out[f * 2], out[f * 2 + 1], 0f)
        }
    }

    @Test
    fun `inactive crossfeed is bit exact and non-stereo passes through`() {
        val off = CrossfeedSettings()
        val source = FloatArray(512 * 2) { sin(it * 0.07).toFloat() * 0.5f }
        val block = AudioBlock(2, 512)
        source.copyInto(block.samples)
        block.reset(512)
        val processor = CrossfeedProcessor()
        processor.configure(sampleRate, 2)
        processor.applySettings(off)
        processor.process(block)
        for (i in source.indices) assertEquals(source[i].toRawBits(), block.samples[i].toRawBits())

        val on = CrossfeedSettings(enabled = true, preset = CrossfeedPreset.CHU_MOY)
        val mono = runSine(on, 200.0, leftOnly = false, channels = 1)
        val monoIn = FloatArray(mono.size) { (0.25 * sin(2.0 * PI * 200.0 * it / sampleRate)).toFloat() }
        for (i in mono.indices) assertEquals(monoIn[i], mono[i], 0f)
        val six = runSine(on, 200.0, leftOnly = false, channels = 6)
        val sixIn = FloatArray(six.size) { (0.25 * sin(2.0 * PI * 200.0 * (it / 6) / sampleRate)).toFloat() }
        for (i in six.indices) assertEquals(sixIn[i], six[i], 0f)
    }
}
