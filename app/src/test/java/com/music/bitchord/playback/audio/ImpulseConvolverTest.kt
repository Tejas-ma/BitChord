package com.music.bitchord.playback.audio

import com.music.bitchord.playback.audio.convolver.ConvolverBackend
import com.music.bitchord.playback.dsp.ConvolverSettings
import com.music.bitchord.playback.dsp.DspSettings
import java.io.File
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImpulseConvolverTest {

    private class FakeBackend(
        private val framesReturned: Int,
        override val latencyFrames: Int = ImpulseConvolverProcessor.BLOCK_FRAMES,
    ) : ConvolverBackend {
        var loads = 0
        var processCalls = 0
        var lastMix = -1f
        var flushes = 0
        var resets = 0
        var sampleRates = ArrayList<Int>()
        private var yaw = 0f
        override val isValid: Boolean = true
        override val irFrames: Int get() = if (loads > 0) framesReturned else 0
        override fun loadWavIr(wav: ByteArray, sampleRate: Int): Int {
            loads++
            sampleRates.add(sampleRate)
            return if (wav.isNotEmpty()) framesReturned else 0
        }
        override fun setYaw(degrees: Float) { yaw = degrees }
        override val yawDegrees: Float get() = yaw
        override fun process(interleaved: FloatArray, offsetFrames: Int, frames: Int, mix: Float) {
            processCalls++
            lastMix = mix
        }
        override fun flush() { flushes++ }
        override fun reset() { resets++ }
        override fun close() {}
    }

    private fun tempFile(bytes: ByteArray = byteArrayOf(1, 2, 3, 4)): File =
        File.createTempFile("bitchord-ir-", ".wav").apply { writeBytes(bytes) }

    private fun blockOf(frames: Int): AudioBlock {
        val block = AudioBlock(2, frames)
        for (i in 0 until frames * 2) block.samples[i] = sin(i * 0.011).toFloat() * 0.4f
        block.reset(frames)
        return block
    }

    @Test
    fun `convolver is off by default and bit-exact when disabled`() {
        val defaults = ConvolverSettings()
        assertFalse(defaults.enabled)
        assertTrue(defaults.irPath.isEmpty())
        assertFalse(defaults.isActive)
        assertEquals(1f, defaults.normalizedMix, 0f)
        assertFalse(DspSettings(convolver = defaults).hasActiveEffect)

        val file = tempFile()
        try {
            val backend = FakeBackend(4)
            val processor = ImpulseConvolverProcessor { backend }
            processor.configure(48_000, 2)
            processor.applySettings(ConvolverSettings(enabled = true, irPath = file.absolutePath, mixPercent = 50f))
            assertTrue(processor.isActive)
            processor.applySettings(ConvolverSettings(enabled = false, irPath = file.absolutePath))
            assertFalse(processor.isActive)
            assertFalse(processor.latencyFrames != 0)
            val block = blockOf(256)
            val before = block.samples.copyOf()
            processor.process(block)
            assertEquals(0, backend.processCalls)
            for (i in before.indices) {
                assertEquals(before[i].toRawBits(), block.samples[i].toRawBits())
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `enabled convolver reaches backend and reports latency and mix`() {
        val file = tempFile()
        try {
            val backend = FakeBackend(12)
            val processor = ImpulseConvolverProcessor { backend }
            processor.applySettings(ConvolverSettings(enabled = true, irPath = file.absolutePath, mixPercent = 50f))
            // No format yet: stereo-only stage stays inactive until configured stereo.
            assertFalse(processor.isActive)
            processor.configure(96_000, 2)
            assertTrue(processor.isActive)
            assertEquals(12, processor.irFrames)
            assertEquals(ImpulseConvolverProcessor.BLOCK_FRAMES, processor.latencyFrames)
            assertEquals(listOf(96_000), backend.sampleRates)

            val block = blockOf(128)
            processor.process(block)
            assertEquals(1, backend.processCalls)
            assertEquals(0.5f, backend.lastMix, 1e-6f)

            processor.setYaw(450f)
            assertEquals(180f, processor.yawDegrees, 0f)
            processor.setYaw(Float.NaN)
            assertEquals(0f, processor.yawDegrees, 0f)
            processor.setYaw(30f)
            assertEquals(30f, processor.yawDegrees, 0f)

            processor.flush()
            assertEquals(1, backend.flushes)
            processor.reset()
            assertEquals(1, backend.resets)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `stage chain reports active convolver, bypass reasons and latency`() {
        val file = tempFile()
        try {
            val backend = FakeBackend(8)
            val processor = ImpulseConvolverProcessor { backend }
            val chain = DspChain(convolver = processor)
            chain.configure(48_000, 2)
            val settings = DspSettings(
                convolver = ConvolverSettings(enabled = true, irPath = file.absolutePath, mixPercent = 100f),
            )
            chain.applySettings(settings)
            assertTrue(chain.isActive)
            val status = chain.statusSnapshot(null, false)
            val stage = status.stage("convolver")
            assertEquals("convolver", stage?.id)
            assertTrue(stage?.active == true)
            assertEquals(ImpulseConvolverProcessor.BLOCK_FRAMES, stage?.latencyFrames)
            assertEquals(ImpulseConvolverProcessor.BLOCK_FRAMES, status.totalLatencyFrames)

            val bitPerfect = chain.statusSnapshot("bit-perfect", false)
            assertFalse(bitPerfect.stage("convolver")?.active ?: true)
            assertEquals("bit-perfect", bitPerfect.stage("convolver")?.bypassReason)

            val passthrough = chain.statusSnapshot("passthrough", false)
            assertEquals("passthrough", passthrough.stage("convolver")?.bypassReason)

            val atmos = DspChain(convolver = ImpulseConvolverProcessor { FakeBackend(8) })
            atmos.configure(48_000, 2)
            atmos.applySettings(settings.copy(bypassStereoOnly = true))
            val atmosStatus = atmos.statusSnapshot(null, false)
            assertFalse(atmosStatus.stage("convolver")?.active ?: true)
            assertEquals("unsupported format", atmosStatus.stage("convolver")?.bypassReason)
            assertEquals(0, atmosStatus.totalLatencyFrames)

            val mono = DspChain(convolver = ImpulseConvolverProcessor { FakeBackend(8) })
            mono.configure(48_000, 1)
            mono.applySettings(settings)
            val monoStatus = mono.statusSnapshot(null, false)
            assertFalse(monoStatus.stage("convolver")?.active ?: true)
            assertEquals("unsupported format", monoStatus.stage("convolver")?.bypassReason)
            assertEquals(0, monoStatus.totalLatencyFrames)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `missing WAV or rejected IR leaves stage inactive and bit-exact`() {
        val missing = File(File(System.getProperty("java.io.tmpdir") ?: "/tmp"), "bitchord-missing-ir-${System.nanoTime()}.wav")
        val missingProcessor = ImpulseConvolverProcessor { FakeBackend(4) }
        missingProcessor.applySettings(ConvolverSettings(enabled = true, irPath = missing.absolutePath))
        missingProcessor.configure(48_000, 2)
        assertFalse(missingProcessor.isActive)
        val block = blockOf(64)
        val before = block.samples.copyOf()
        missingProcessor.process(block)
        for (i in before.indices) assertEquals(before[i].toRawBits(), block.samples[i].toRawBits())

        val file = tempFile()
        try {
            val rejecting = ImpulseConvolverProcessor { FakeBackend(0) }
            rejecting.applySettings(ConvolverSettings(enabled = true, irPath = file.absolutePath))
            rejecting.configure(48_000, 2)
            assertFalse(rejecting.isActive)
            assertEquals(0, rejecting.latencyFrames)
            val block2 = blockOf(64)
            val before2 = block2.samples.copyOf()
            rejecting.process(block2)
            for (i in before2.indices) assertEquals(before2[i].toRawBits(), block2.samples[i].toRawBits())
        } finally {
            file.delete()
        }
    }
}
