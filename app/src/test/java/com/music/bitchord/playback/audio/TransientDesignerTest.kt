package com.music.bitchord.playback.audio

import com.music.bitchord.playback.PeakLimiter
import com.music.bitchord.playback.dsp.DspSettings
import com.music.bitchord.playback.dsp.TransientDesignerSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransientDesignerTest {
    private val sampleRate = 48_000
    private val spacing = 14_400 // 0.3 s between bursts
    private val bursts = 4

    private fun makeBurstTrain(): AudioBlock {
        val frames = spacing * (bursts + 1)
        val block = AudioBlock(2, frames)
        for (f in 0 until frames) {
            val pos = f % spacing
            val burstIndex = f / spacing
            var v = 0f
            if (burstIndex in 0 until bursts && pos < 8_000) {
                // Sharp drum-like onset with a long exponential decay.
                val t = pos.toDouble()
                val env = if (pos < 16) 1.0 else exp(-(t - 16.0) / 2_400.0)
                v = (0.8 * env * sin(2.0 * PI * 95.0 * t / sampleRate)).toFloat()
                if (pos < 4) v += 0.25f * (4 - pos) / 4f
            }
            block.samples[f * 2] = v
            block.samples[f * 2 + 1] = v
        }
        block.reset(frames)
        return block
    }

    private fun run(
        attack: Float,
        sustain: Float,
        source: AudioBlock = makeBurstTrain(),
    ): AudioBlock {
        val p = TransientDesignerProcessor()
        p.configure(sampleRate, 2)
        p.applySettings(TransientDesignerSettings(true, attackPercent = attack, sustainPercent = sustain))
        p.configure(sampleRate, 2)
        val block = AudioBlock(2, source.frameCount)
        source.samples.copyInto(block.samples, endIndex = source.frameCount * 2)
        block.reset(source.frameCount)
        p.process(block)
        return block
    }

    private fun peak(block: AudioBlock, from: Int, to: Int): Float {
        var m = 0f
        for (f in from until to) {
            val v = abs(block.samples[f * 2])
            if (v > m) m = v
        }
        return m
    }

    private fun rms(block: AudioBlock, from: Int, to: Int): Double {
        var s = 0.0
        for (f in from until to) {
            val v = block.samples[f * 2].toDouble()
            s += v * v
        }
        return sqrt(s / (to - from))
    }

    @Test
    fun `attack control enlarges and shrinks the second burst transient`() {
        val off = run(0f, 0f)
        val boosted = run(80f, 0f)
        val softened = run(-80f, 0f)
        val onset = spacing
        val offPeak = peak(off, onset, onset + 600)
        val boostPeak = peak(boosted, onset, onset + 600)
        val softPeak = peak(softened, onset, onset + 600)
        assertTrue("boost ${boostPeak} > off ${offPeak}", boostPeak > offPeak * 1.15f)
        assertTrue("soften ${softPeak} < off ${offPeak}", softPeak < offPeak * 0.95f)
    }

    @Test
    fun `sustain changes the audible decay tail`() {
        val off = run(0f, 0f)
        val up = run(0f, 100f)
        val down = run(0f, -100f)
        val from = spacing + 3_000
        val to = spacing + 6_000
        val offRms = rms(off, from, to)
        val upRms = rms(up, from, to)
        val downRms = rms(down, from, to)
        assertTrue("sustain + ${upRms} > ${offRms}", upRms > offRms * 1.05)
        assertTrue("sustain - ${downRms} < ${offRms}", downRms < offRms * 0.98)
    }

    @Test
    fun `sustain does not raise the noise floor`() {
        val frames = 48_000
        val source = AudioBlock(2, frames)
        var seed = 12345
        for (f in 0 until frames) {
            seed = seed * 1103515245 + 12345
            val v = (((seed shr 16) and 0x7fff) / 32768f - 0.5f) * 2f * 1e-5f
            source.samples[f * 2] = v
            source.samples[f * 2 + 1] = v
        }
        source.reset(frames)
        val out = run(0f, 100f, source)
        val inRms = rms(source, 1000, frames)
        val outRms = rms(out, 1000, frames)
        assertTrue("noise floor must not rise: in $inRms out $outRms", outRms <= inRms * 1.001)
    }

    @Test
    fun `inactive and mono pass through untouched`() {
        val src = makeBurstTrain()
        val block = AudioBlock(2, src.frameCount)
        src.samples.copyInto(block.samples, endIndex = src.frameCount * 2)
        block.reset(src.frameCount)
        val p = TransientDesignerProcessor()
        p.configure(sampleRate, 2)
        p.process(block)
        for (i in 0 until src.frameCount * 2) {
            assertEquals(src.samples[i].toRawBits(), block.samples[i].toRawBits())
        }

        val mono = AudioBlock(1, 2048)
        for (i in 0 until 2048) mono.samples[i] = sin(i * 0.09).toFloat() * 0.5f
        mono.reset(2048)
        val monoCopy = mono.samples.copyOf()
        val pMono = TransientDesignerProcessor()
        pMono.configure(sampleRate, 1)
        pMono.applySettings(TransientDesignerSettings(true, attackPercent = 100f))
        pMono.configure(sampleRate, 1)
        pMono.process(mono)
        for (i in 0 until 2048) assertEquals(monoCopy[i].toRawBits(), mono.samples[i].toRawBits())
    }

    @Test
    fun `no clipping beyond the limiter`() {
        val chain = DspChain()
        chain.configure(sampleRate, 2)
        chain.applySettings(
            DspSettings(
                transientDesigner = TransientDesignerSettings(
                    enabled = true,
                    attackPercent = 100f,
                    sustainPercent = 100f,
                ),
            ),
        )
        val frames = 4096
        val block = AudioBlock(2, frames)
        for (f in 0 until frames) {
            val v = (0.95 * sin(2.0 * PI * 100.0 * f / sampleRate)).toFloat()
            block.samples[f * 2] = v
            block.samples[f * 2 + 1] = v
        }
        block.reset(frames)
        chain.process(block)
        var maxPeak = 0f
        for (i in 0 until frames * 2) maxPeak = maxOf(maxPeak, abs(block.samples[i]))
        assertTrue("peak $maxPeak <= limiter ceiling", maxPeak <= PeakLimiter.CEILING + 1e-5f)
    }
}
