package com.music.bitchord.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceWaveDynamicsTest {

    @Test
    fun layerAttackIsFasterThanRelease() {
        for (layer in 0..2) {
            val attack = WaveDynamics.smooth(
                current = 0f,
                target = 1f,
                dtSeconds = 0.05f,
                attackMs = WaveDynamics.attackMs(layer),
                releaseMs = WaveDynamics.releaseMs(layer),
            )
            val releaseRemain = WaveDynamics.smooth(
                current = 1f,
                target = 0f,
                dtSeconds = 0.05f,
                attackMs = WaveDynamics.attackMs(layer),
                releaseMs = WaveDynamics.releaseMs(layer),
            )
            assertTrue("layer $layer attack $attack did not beat release drop ${1f - releaseRemain}", attack > 1f - releaseRemain)
        }
    }

    @Test
    fun smoothingIsIndependentOfStepSize() {
        val oneStep = WaveDynamics.smooth(0.2f, 0.9f, 0.064f, 25f, 140f)
        var manySteps = 0.2f
        repeat(64) { manySteps = WaveDynamics.smooth(manySteps, 0.9f, 0.001f, 25f, 140f) }
        assertEquals(oneStep, manySteps, 1e-4f)
    }

    @Test
    fun smoothingStaysBounded() {
        val values = listOf(
            WaveDynamics.smooth(-1f, 2f, 0.016f, 25f, 140f),
            WaveDynamics.smooth(2f, -1f, 0.016f, 25f, 140f),
            WaveDynamics.smooth(Float.NaN, Float.POSITIVE_INFINITY, 0.016f, 25f, 140f),
            WaveDynamics.smooth(0.5f, 0.5f, 0f, 25f, 140f),
        )
        for (value in values) {
            assertTrue("value $value outside 0..1", value.isFinite() && value in 0f..1f)
        }
    }

    @Test
    fun reduceAnimationUsesSlowReleaseAndNoSpeedUp() {
        val normal = WaveDynamics.smooth(1f, 0f, 0.05f, 25f, 140f)
        val reduced = WaveDynamics.smoothLayer(0, 1f, 0f, 0.05f, reduceAnimation = true)
        val expected = WaveDynamics.smooth(1f, 0f, 0.05f, 25f, WaveDynamics.REDUCE_RELEASE_MS)
        assertEquals(expected, reduced, 0.0001f)
        assertTrue("reduce release should be slower than normal release", reduced > normal)
        assertEquals(
            WaveDynamics.phaseSpeed(0f, reduceAnimation = true),
            WaveDynamics.phaseSpeed(1f, reduceAnimation = true),
            0f,
        )
    }

    @Test
    fun amplitudeCurveIsMonotonicAndLiftsQuietSpeech() {
        val levels = floatArrayOf(0f, 0.005f, 0.02f, 0.1f, 0.25f, 0.5f, 0.75f, 1f)
        var previous = -1f
        for (level in levels) {
            val value = WaveDynamics.amplitudeCurve(level)
            assertTrue("amplitude $value outside 0..1 for $level", value in 0f..1f)
            assertTrue("amplitude fell at $level: $value < $previous", value >= previous)
            previous = value
        }
        assertTrue("quiet speech was not lifted", WaveDynamics.amplitudeCurve(0.1f) > 0.2f)
        assertEquals(0f, WaveDynamics.amplitudeCurve(0f), 0f)
        assertEquals(1f, WaveDynamics.amplitudeCurve(1f), 0.0001f)
        assertEquals(WaveDynamics.FLOOR_DRIVE, WaveDynamics.driveFor(0f, 0f, reduceAnimation = true), 0.0001f)
    }

    @Test
    fun phaseSpeedMappingIsBoundedAndSlowerWhenReduced() {
        val base = WaveDynamics.phaseSpeed(0f)
        val loud = WaveDynamics.phaseSpeed(0.5f)
        assertTrue(loud > base)
        assertTrue(WaveDynamics.phaseSpeed(1f) <= WaveDynamics.MAX_PHASE_SPEED)
        assertEquals(WaveDynamics.MAX_PHASE_SPEED, WaveDynamics.phaseSpeed(1f), 0.0001f)
        assertEquals(base, WaveDynamics.phaseSpeed(-10f), 0f)
        assertEquals(WaveDynamics.phaseSpeed(1f), WaveDynamics.phaseSpeed(10f), 0.0001f)
        assertEquals(base, WaveDynamics.phaseSpeed(Float.NaN), 0f)
        assertTrue(WaveDynamics.phaseAdvance(1f, 10f) <= WaveDynamics.MAX_PHASE_STEP)
        assertEquals(0f, WaveDynamics.phaseAdvance(1f, Float.NaN), 0f)
    }

    @Test
    fun lobeCountRisesSlightlyWithLevel() {
        assertEquals(WaveDynamics.MIN_LOBES, WaveDynamics.lobeCount(0f), 0f)
        assertEquals(WaveDynamics.MAX_LOBES, WaveDynamics.lobeCount(1f), 0.0001f)
        assertTrue(WaveDynamics.lobeCount(0.6f) > WaveDynamics.lobeCount(0.2f))
        assertEquals(
            WaveDynamics.MIN_LOBES,
            WaveDynamics.lobeCount(1f, reduceAnimation = true),
            0f,
        )
    }

    @Test
    fun stageToPaletteMappingIsDeterministic() {
        assertEquals(paletteFor(WaveStage.LISTENING), paletteFor(WaveStage.LISTENING))
        assertEquals(paletteFor(WaveStage.MATCHING), paletteFor(WaveStage.MATCHING))
        assertEquals(paletteFor(WaveStage.PROBLEM), paletteFor(WaveStage.PROBLEM))

        val aurora = paletteFor(WaveStage.LISTENING)
        assertEquals(0xFFFF4D8DL, aurora.startArgb)
        assertEquals(0xFF8B5CF6L, aurora.middleArgb)
        assertEquals(0xFF22D3EEL, aurora.endArgb)

        val matching = paletteFor(WaveStage.MATCHING)
        assertEquals(0xFFF59E0BL, matching.startArgb)
        assertEquals(0xFFFB923CL, matching.endArgb)

        val problem = paletteFor(WaveStage.PROBLEM)
        assertEquals(0xFFD89A9AL, problem.startArgb)
        assertEquals(0xFFD89A9AL, problem.middleArgb)
        assertEquals(0xFFD89A9AL, problem.endArgb)
        assertTrue(problem.amplitudeScale < aurora.amplitudeScale)
    }

    @Test
    fun ringScaleStaysInItsRange() {
        assertEquals(1f, WaveDynamics.ringScale(0f), 0f)
        assertEquals(1.08f, WaveDynamics.ringScale(1f), 0.0001f)
        assertEquals(1f, WaveDynamics.ringScale(-5f), 0f)
        assertEquals(1.08f, WaveDynamics.ringScale(5f), 0.0001f)
    }
}
