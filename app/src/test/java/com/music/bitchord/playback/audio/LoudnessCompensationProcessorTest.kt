package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.DspSettings
import com.music.bitchord.playback.dsp.LoudnessCompensationSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoudnessCompensationProcessorTest {
    private val sampleRate = 48_000

    private fun measureGainDb(
        processor: LoudnessCompensationProcessor,
        freqHz: Double,
        inputAmp: Float = 0.2f,
    ): Double {
        val frames = 16_384
        val block = AudioBlock(2, frames)
        for (f in 0 until frames) {
            val v = (inputAmp * sin(2.0 * PI * freqHz * f / sampleRate)).toFloat()
            block.samples[f * 2] = v
            block.samples[f * 2 + 1] = v
        }
        block.reset(frames)
        processor.process(block)
        var inSum = 0.0
        var outSum = 0.0
        for (f in 8192 until frames) {
            val t = 2.0 * PI * freqHz * f / sampleRate
            val input = inputAmp * sin(t)
            val out = block.samples[f * 2].toDouble()
            inSum += input * input
            outSum += out * out
        }
        return 10.0 * log10(outSum / inSum)
    }

    @Test
    fun `gain is zero at reference level and processor is inactive`() {
        val p = LoudnessCompensationProcessor()
        p.configure(sampleRate, 2)
        val settings = LoudnessCompensationSettings(enabled = true, strengthPercent = 100f, referenceLevelPercent = 70f)
        p.applySettings(settings)
        p.setPlaybackLevels(0.7f, 1f)
        assertEquals(0f, p.bassGainDb)
        assertEquals(0f, p.trebleGainDb)
        assertFalse(p.isActive)

        val frames = 256
        val block = AudioBlock(2, frames)
        val source = FloatArray(frames * 2) { sin(it * 0.05).toFloat() * 0.3f }
        source.copyInto(block.samples)
        block.reset(frames)
        p.process(block)
        for (i in source.indices) assertEquals(source[i].toRawBits(), block.samples[i].toRawBits())
    }

    @Test
    fun `gains grow as level falls and are monotonic`() {
        val p = LoudnessCompensationProcessor()
        p.configure(sampleRate, 2)
        p.applySettings(LoudnessCompensationSettings(enabled = true, strengthPercent = 100f, referenceLevelPercent = 70f))
        var lastBass = -1f
        var lastTreble = -1f
        for (level in listOf(0.7f, 0.55f, 0.4f, 0.2f, 0.05f)) {
            p.setPlaybackLevels(level, 1f)
            assertTrue(p.bassGainDb >= lastBass)
            assertTrue(p.trebleGainDb >= lastTreble)
            if (level < 0.7f) {
                assertTrue(p.bassGainDb > 0f)
                assertTrue(p.bassGainDb <= 10f)
                assertTrue(p.trebleGainDb <= 6f)
                assertTrue(p.isActive)
            }
            lastBass = p.bassGainDb
            lastTreble = p.trebleGainDb
        }
        p.setPlaybackLevels(0.35f, 1f)
        assertEquals(5f, p.bassGainDb, 0.01f)
        assertEquals(1.5f, p.trebleGainDb, 0.01f)
    }

    @Test
    fun `measured shelf response matches computed gains`() {
        val p = LoudnessCompensationProcessor()
        p.configure(sampleRate, 2)
        p.applySettings(LoudnessCompensationSettings(enabled = true, strengthPercent = 100f, referenceLevelPercent = 70f))
        // level 0.14: shortfall 0.8 -> bass 8 dB, treble 6*0.64 = 3.84 dB
        p.setPlaybackLevels(0.14f, 1f)
        assertEquals(8f, p.bassGainDb, 0.01f)
        assertEquals(3.84f, p.trebleGainDb, 0.01f)
        // Settle the smoothed coefficients.
        val warm = AudioBlock(2, 8192)
        warm.reset(8192)
        p.process(warm)

        val bassGain = measureGainDb(p, 40.0)
        val trebleGain = measureGainDb(p, 16_000.0)
        assertEquals("bass shelf at 40 Hz", 8.0, bassGain, 1.0)
        assertEquals("treble shelf at 16 kHz", 3.84, trebleGain, 1.0)
        val midGain = measureGainDb(p, 1_500.0)
        assertEquals("mid band largely unchanged", 0.0, midGain, 0.8)
    }

    @Test
    fun `chain status exposes computed shelf gains`() {
        val chain = DspChain()
        chain.configure(sampleRate, 2)
        chain.applySettings(
            DspSettings(
                loudnessCompensation = LoudnessCompensationSettings(
                    enabled = true,
                    strengthPercent = 100f,
                    referenceLevelPercent = 70f,
                ),
            ),
            musicStreamVolume = 0.35f,
            playerVolume = 1f,
        )
        val status = chain.statusSnapshot(null, false)
        assertEquals(5f, status.loudnessBassGainDb, 0.01f)
        assertEquals(1.5f, status.loudnessTrebleGainDb, 0.01f)
        assertTrue(status.stage("loudness_compensation")?.active == true)
    }

    @Test
    fun `silence in gives silence out and parameter change is smoothed`() {
        val p = LoudnessCompensationProcessor()
        p.configure(sampleRate, 2)
        p.applySettings(LoudnessCompensationSettings(enabled = true, strengthPercent = 100f, referenceLevelPercent = 70f))
        p.setPlaybackLevels(0.05f, 1f)
        val silent = AudioBlock(2, 4096)
        silent.reset(4096)
        p.process(silent)
        for (i in 0 until 4096 * 2) assertEquals(0f, silent.samples[i], 0f)

        // Fresh processor jumps from zero gain to a quiet-level target; the
        // first short block must not apply the full shelf boost instantly.
        val p2 = LoudnessCompensationProcessor()
        p2.configure(sampleRate, 2)
        p2.applySettings(LoudnessCompensationSettings(enabled = true, strengthPercent = 100f, referenceLevelPercent = 70f))
        val block = AudioBlock(2, 64)
        for (f in 0 until 64) {
            val v = (0.25 * sin(2.0 * PI * 60.0 * f / sampleRate)).toFloat()
            block.samples[f * 2] = v
            block.samples[f * 2 + 1] = v
        }
        block.reset(64)
        p2.setPlaybackLevels(0.05f, 1f)
        val before = block.samples.copyOf()
        p2.process(block)
        val maxFirstBlock = (0 until 64).maxOf { abs(block.samples[it * 2]) }
        val maxInput = (0 until 64).maxOf { abs(before[it * 2]) }
        assertTrue("first block must not apply full +10 dB instantly", maxFirstBlock < maxInput * 1.35f)
    }
}
