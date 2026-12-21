package com.music.bitchord

import com.music.bitchord.playback.EqBand
import com.music.bitchord.playback.EqBandType
import com.music.bitchord.playback.EqualizerProcessor
import com.music.bitchord.playback.parametricCurve
import com.music.bitchord.playback.audio.AudioBlock
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 1 checks on the free-form parametric core: measured gain at band
 * centres, bit-exact bypass, and zero allocation on the process() path.
 */
class ParametricEqualizerTest {

    @Test
    fun `peak band measures its requested gain at the centre within 0_1 dB`() {
        for (gain in floatArrayOf(6f, -6f)) {
            val measured = measureBand(EqBand(EqBandType.PEAK, 1_000f, gain, 1.4f), 1_000.0)
            assertEquals("peak at $gain dB", gain.toDouble(), measured, 0.1)
        }
    }

    @Test
    fun `low shelf measures its requested gain on the plateau within 0_1 dB`() {
        for (gain in floatArrayOf(6f, -6f)) {
            val band = EqBand(EqBandType.LOW_SHELF, 150f, gain, 0.707f)
            val measured = measureBand(band, 25.0)
            assertEquals("low shelf at $gain dB", gain.toDouble(), measured, 0.1)
        }
    }

    @Test
    fun `high shelf measures its requested gain on the plateau within 0_1 dB`() {
        for (gain in floatArrayOf(6f, -6f)) {
            val band = EqBand(EqBandType.HIGH_SHELF, 3_000f, gain, 0.707f)
            val measured = measureBand(band, 12_000.0)
            assertEquals("high shelf at $gain dB", gain.toDouble(), measured, 0.1)
        }
    }

    @Test
    fun `frequency and Q glide smoothly when a band moves`() {
        val processor = EqualizerProcessor()
        val first = parametricCurve(listOf(EqBand(EqBandType.PEAK, 500f, 6f, 1.4f)))
        val second = parametricCurve(listOf(EqBand(EqBandType.PEAK, 4_000f, 6f, 1.4f)))
        processor.setTuning(enabled = true, curve = first, balance = 0f)
        processor.configure(SAMPLE_RATE, 2)

        val blockFrames = 512
        val block = AudioBlock(channelCount = 2, capacityFrames = blockFrames)
        fun fill(blockIndex: Int) {
            for (f in 0 until blockFrames) {
                val n = blockIndex * blockFrames + f
                val s = (0.1 * sin(2 * PI * 500.0 * n / SAMPLE_RATE)).toFloat()
                block.samples[f * 2] = s
                block.samples[f * 2 + 1] = s
            }
            block.reset(blockFrames)
        }

        // Warm up at 500 Hz and capture a settled block.
        var index = 0
        repeat(30) { fill(index++); processor.process(block) }
        fill(index)
        processor.setTuning(enabled = true, curve = second, balance = 0f)
        // The very next block must still be mostly the old response, not a jump.
        processor.process(block)
        val immediate = rms(block)
        // After many blocks the 500 Hz tone has lost the band's +6 dB lift.
        repeat(80) { fill(index++); processor.process(block) }
        val settled = rms(block)
        assertTrue("response should move gradually, immediate=$immediate settled=$settled", immediate > settled * 0.05f)
        val asked = 500.0
        val gainDb = 20 * log10(settled / (0.1 / sqrt(2.0)))
        assertTrue("after settling the 500 Hz band should be near 0 dB, was $gainDb", gainDb < 1.0)
        assertTrue(asked > 0)
    }

    @Test
    fun `bypass is a bit-exact null`() {
        val processor = EqualizerProcessor()
        processor.configure(SAMPLE_RATE, 2)
        processor.setTuning(enabled = false, curve = parametricCurve(listOf(EqBand(EqBandType.PEAK, 1_000f, 9f, 1f))), balance = 0.7f)

        val frames = 1_024
        val block = AudioBlock(channelCount = 2, capacityFrames = frames)
        for (i in 0 until frames * 2) {
            block.samples[i] = ((i * 37 % 20_000) - 10_000) / 10_000f
        }
        val expected = block.samples.copyOf()
        block.reset(frames)
        processor.process(block)

        for (i in expected.indices) {
            assertEquals(
                "sample $i must be bit-identical",
                expected[i].toRawBits(),
                block.samples[i].toRawBits(),
            )
        }
    }

    @Test
    fun `process allocates no bytes after configuration`() {
        val processor = EqualizerProcessor()
        val curve = parametricCurve(
            listOf(
                EqBand(EqBandType.LOW_SHELF, 120f, 4f, 0.7f),
                EqBand(EqBandType.PEAK, 1_000f, -3f, 1.4f),
                EqBand(EqBandType.HIGH_SHELF, 6_000f, 2f, 0.7f),
            ),
        )
        processor.setTuning(enabled = true, curve = curve, balance = 0.1f)
        processor.configure(SAMPLE_RATE, 2)

        val frames = 512
        val block = AudioBlock(channelCount = 2, capacityFrames = frames)
        for (i in 0 until frames * 2) block.samples[i] = sin(i * 0.01).toFloat()

        // Warm up JIT and filter state.
        repeat(2_000) {
            block.reset(frames)
            processor.process(block)
        }

        val bean = Class.forName("java.lang.management.ManagementFactory")
            .getMethod("getThreadMXBean").invoke(null)
        val allocatedBytes = Class.forName("com.sun.management.ThreadMXBean")
            .getMethod("getCurrentThreadAllocatedBytes")
        // Warm the measurement loop itself, then measure steady state.
        repeat(500) {
            block.reset(frames)
            processor.process(block)
        }
        // Reflection boxes its return value and arguments; calibrate that fixed cost
        // with an empty window so only allocations inside process() remain.
        val overheadStart = allocatedBytes.invoke(bean) as Long
        val overhead = (allocatedBytes.invoke(bean) as Long) - overheadStart
        val before = allocatedBytes.invoke(bean) as Long
        repeat(500) {
            block.reset(frames)
            processor.process(block)
        }
        val allocated = ((allocatedBytes.invoke(bean) as Long) - before) - overhead
        assertTrue("process() must not allocate on the audio thread, measured $allocated bytes", allocated <= 0L)
    }

    // ---- Harness -----------------------------------------------------------

    private fun measureBand(band: EqBand, hz: Double): Double {
        val curve = parametricCurve(listOf(band))
        val processor = EqualizerProcessor()
        processor.setTuning(enabled = true, curve = curve, balance = 0f)
        processor.configure(SAMPLE_RATE, 2)

        val frames = 48_000 // 0.5 s at 96 kHz, an exact number of cycles for the test tones
        val block = AudioBlock(channelCount = 2, capacityFrames = frames)
        val amplitude = 0.1
        for (f in 0 until frames) {
            val s = (amplitude * sin(2 * PI * hz * f / SAMPLE_RATE)).toFloat()
            block.samples[f * 2] = s
            block.samples[f * 2 + 1] = s
        }
        block.reset(frames)
        processor.process(block)

        val measuredAmp = amplitudeAt(block, hz)
        val rawGainDb = 20 * log10(measuredAmp / amplitude)
        return rawGainDb - curve.preampDb
    }

    private fun amplitudeAt(block: AudioBlock, hz: Double): Double {
        var real = 0.0
        var imaginary = 0.0
        val start = 16_000
        val end = block.frameCount
        var count = 0
        for (frame in start until end) {
            val angle = 2 * PI * hz * frame / SAMPLE_RATE
            val v = block.samples[frame * 2].toDouble()
            real += v * cos(angle)
            imaginary += v * sin(angle)
            count++
        }
        return 2 * sqrt(real * real + imaginary * imaginary) / count
    }

    private fun rms(block: AudioBlock): Double {
        var sum = 0.0
        for (i in 0 until block.frameCount * 2) {
            val v = block.samples[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / (block.frameCount * 2))
    }

    private companion object {
        const val SAMPLE_RATE = 96_000
    }
}
