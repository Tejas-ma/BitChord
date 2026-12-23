package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.AnalogWarmthSettings
import com.music.bitchord.playback.dsp.CrossfeedPreset
import com.music.bitchord.playback.dsp.CrossfeedSettings
import com.music.bitchord.playback.dsp.DspSettings
import com.music.bitchord.playback.dsp.LoudnessCompensationSettings
import com.music.bitchord.playback.dsp.SubHarmonicSettings
import com.music.bitchord.playback.dsp.TransientDesignerSettings
import com.music.bitchord.playback.dsp.WarmthModel
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DspStatusAndBenchmarkTest {
    private val sampleRate = 48_000
    private val blockFrames = 4096

    private fun allOn(bypassAll: Boolean = false, bypassStereoOnly: Boolean = false) = DspSettings(
        crossfeed = CrossfeedSettings(enabled = true, preset = CrossfeedPreset.DEFAULT),
        loudnessCompensation = LoudnessCompensationSettings(
            enabled = true,
            strengthPercent = 100f,
            referenceLevelPercent = 70f,
        ),
        transientDesigner = TransientDesignerSettings(true, attackPercent = 50f, sustainPercent = 30f),
        subHarmonic = SubHarmonicSettings(enabled = true, levelPercent = 50f),
        analogWarmth = AnalogWarmthSettings(
            enabled = true,
            model = WarmthModel.TUBE,
            drivePercent = 70f,
            tonePercent = 50f,
            mixPercent = 100f,
        ),
        bypassAll = bypassAll,
        bypassStereoOnly = bypassStereoOnly,
    )

    @Test
    fun `status reports active stages, bypass reasons and latency`() {
        val stereo = DspChain()
        stereo.configure(sampleRate, 2)
        stereo.applySettings(allOn(), musicStreamVolume = 0.2f, playerVolume = 1f)
        val on = stereo.statusSnapshot(null, true)
        assertFalse(on.anyStageActive.not())
        assertEquals("crossfeed", on.stage("crossfeed")?.id)
        assertTrue(on.stage("crossfeed")?.active == true)
        assertTrue(on.stage("loudness_compensation")?.active == true)
        assertTrue(on.stage("transient_designer")?.active == true)
        assertTrue(on.stage("sub_harmonic")?.active == true)
        assertTrue(on.stage("analog_warmth")?.active == true)
        assertEquals(AnalogWarmthProcessor.LATENCY_FRAMES, on.stage("analog_warmth")?.latencyFrames)
        assertEquals(AnalogWarmthProcessor.LATENCY_FRAMES, on.totalLatencyFrames)
        assertTrue(on.loudnessBassGainDb > 0f)
        assertTrue(on.subBassRouteHint)

        val bitPerfect = stereo.statusSnapshot("bit-perfect", false)
        assertEquals("bit-perfect", bitPerfect.bypassReason)
        assertFalse(bitPerfect.anyStageActive)
        assertTrue(bitPerfect.stages.all { it.bypassed && it.bypassReason == "bit-perfect" })

        val passthrough = stereo.statusSnapshot("passthrough", false)
        assertEquals("passthrough", passthrough.bypassReason)
        assertTrue(passthrough.stages.all { it.bypassed })

        // Mono/unsupported format: stereo-only stages report why they are bypassed.
        val mono = DspChain()
        mono.configure(sampleRate, 1)
        mono.applySettings(allOn(), musicStreamVolume = 0.2f, playerVolume = 1f)
        val monoStatus = mono.statusSnapshot(null, false)
        assertEquals("unsupported format", monoStatus.stage("crossfeed")?.bypassReason)
        assertFalse(monoStatus.stage("crossfeed")?.active ?: true)
        assertEquals("unsupported format", monoStatus.stage("transient_designer")?.bypassReason)
        assertEquals("unsupported format", monoStatus.stage("sub_harmonic")?.bypassReason)
        assertEquals("unsupported format", monoStatus.stage("analog_warmth")?.bypassReason)
        // Loudness compensation is not stereo-only and still runs.
        assertTrue(monoStatus.stage("loudness_compensation")?.active == true)
        assertEquals(0, monoStatus.totalLatencyFrames)

        // Dolby Atmos bypasses stereo-only stages even if the decoder outputs stereo.
        val atmos = DspChain()
        atmos.configure(sampleRate, 2)
        atmos.applySettings(allOn(bypassStereoOnly = true), musicStreamVolume = 0.2f, playerVolume = 1f)
        val atmosStatus = atmos.statusSnapshot(null, true)
        assertEquals("unsupported format", atmosStatus.stage("crossfeed")?.bypassReason)
        assertEquals("unsupported format", atmosStatus.stage("analog_warmth")?.bypassReason)
        assertTrue(atmosStatus.stage("loudness_compensation")?.active == true)
        assertEquals(0, atmosStatus.totalLatencyFrames)
    }

    @Test
    fun `jvm microbenchmark of new stages per 4096 frame block`() {
        println("=== DSP CPU microbenchmark (JVM host, NOT an on-device figure) ===")
        val source = FloatArray(blockFrames * 2)
        for (f in 0 until blockFrames) {
            val t = f.toDouble()
            val v = (
                0.25 * sin(2.0 * PI * 80.0 * t / sampleRate) +
                    0.20 * sin(2.0 * PI * 440.0 * t / sampleRate) +
                    0.12 * sin(2.0 * PI * 2_000.0 * t / sampleRate) +
                    0.06 * sin(2.0 * PI * 9_000.0 * t / sampleRate)
                ).toFloat()
            source[f * 2] = v
            source[f * 2 + 1] = v * 0.8f
        }
        val block = AudioBlock(2, blockFrames)

        fun bench(name: String, iterations: Int, setup: () -> (AudioBlock) -> Unit) {
            val process = setup()
            repeat(10) {
                source.copyInto(block.samples)
                block.reset(blockFrames)
                process(block)
            }
            var total = 0L
            for (i in 0 until iterations) {
                source.copyInto(block.samples)
                block.reset(blockFrames)
                val t0 = System.nanoTime()
                process(block)
                total += System.nanoTime() - t0
            }
            val avgUs = total / iterations / 1000.0
            val avgMs = avgUs / 1000.0
            val blockMs = blockFrames * 1000.0 / sampleRate
            println(
                "stage=%-20s avg_block=%8.1f us (%6.3f ms) realtime_cost=%5.2f%%".format(
                    name, avgUs, avgMs, avgMs / blockMs * 100.0,
                ),
            )
        }

        bench("crossfeed", 500) {
            val p = CrossfeedProcessor()
            p.configure(sampleRate, 2)
            p.applySettings(CrossfeedSettings(enabled = true, preset = CrossfeedPreset.DEFAULT))
            p.configure(sampleRate, 2)
            val proc: (AudioBlock) -> Unit = { b -> p.process(b) }
            proc
        }
        bench("loudness_comp", 500) {
            val p = LoudnessCompensationProcessor()
            p.configure(sampleRate, 2)
            p.applySettings(LoudnessCompensationSettings(enabled = true, strengthPercent = 100f, referenceLevelPercent = 70f))
            p.setPlaybackLevels(0.2f, 1f)
            val proc: (AudioBlock) -> Unit = { b -> p.process(b) }
            proc
        }
        bench("transient_designer", 500) {
            val p = TransientDesignerProcessor()
            p.configure(sampleRate, 2)
            p.applySettings(TransientDesignerSettings(true, attackPercent = 50f, sustainPercent = 30f))
            p.configure(sampleRate, 2)
            val proc: (AudioBlock) -> Unit = { b -> p.process(b) }
            proc
        }
        bench("sub_harmonic", 500) {
            val p = SubHarmonicProcessor()
            p.configure(sampleRate, 2)
            p.applySettings(SubHarmonicSettings(enabled = true, levelPercent = 50f))
            p.configure(sampleRate, 2)
            val proc: (AudioBlock) -> Unit = { b -> p.process(b) }
            proc
        }
        bench("analog_warmth", 100) {
            val p = AnalogWarmthProcessor()
            p.configure(sampleRate, 2)
            p.applySettings(
                AnalogWarmthSettings(enabled = true, model = WarmthModel.TUBE, drivePercent = 70f, mixPercent = 100f),
            )
            p.configure(sampleRate, 2)
            val proc: (AudioBlock) -> Unit = { b -> p.process(b) }
            proc
        }
        bench("analog_warmth_tape", 100) {
            val p = AnalogWarmthProcessor()
            p.configure(sampleRate, 2)
            p.applySettings(
                AnalogWarmthSettings(enabled = true, model = WarmthModel.TAPE, drivePercent = 70f, mixPercent = 100f),
            )
            p.configure(sampleRate, 2)
            val proc: (AudioBlock) -> Unit = { b -> p.process(b) }
            proc
        }
        bench("chain_inactive", 500) {
            val c = DspChain()
            c.configure(sampleRate, 2)
            val proc: (AudioBlock) -> Unit = { b -> c.process(b) }
            proc
        }
        bench("chain_all_new_on", 100) {
            val c = DspChain()
            c.configure(sampleRate, 2)
            c.applySettings(allOn(), musicStreamVolume = 0.2f, playerVolume = 1f)
            val proc: (AudioBlock) -> Unit = { b -> c.process(b) }
            proc
        }
    }
}
