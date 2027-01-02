package com.music.bitchord.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class VoiceWaveDynamicsTest {

    @Test
    fun ribbonsUseFiveLayersWithFasterAttackThanRelease() {
        assertEquals(5, WaveDynamics.RIBBONS)
        for (layer in 0 until WaveDynamics.RIBBONS) {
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
            assertTrue("layer $layer attack did not rise", attack > 0f)
            assertTrue("layer $layer release did not fall", releaseRemain < 1f)
            assertTrue("layer $layer attack slower than release", attack > 1f - releaseRemain)
        }
        assertTrue(WaveDynamics.attackMs(4) > WaveDynamics.attackMs(0))
        assertTrue(WaveDynamics.releaseMs(4) > WaveDynamics.releaseMs(0))
    }

    @Test
    fun ribbonHeightMatchesTheFormulaAndTapersAtEdges() {
        val layer = 2
        val p = 0.31f
        val t = 1.4f
        val level = 0.7f
        val halfHeight = 50f
        val expected = sin(PI * p).pow(2) *
            level * halfHeight * (1 - 0.12 * layer) *
            abs(sin(p * (7 + 1.7 * layer) - t * (3 + 0.6 * layer) + layer))
        assertEquals(expected.toFloat(), WaveDynamics.ribbonHeight(p, layer, t, level, halfHeight), 0.001f)
        assertEquals(0f, WaveDynamics.ribbonHeight(0f, layer, t, level, halfHeight), 0.0001f)
        assertEquals(0f, WaveDynamics.ribbonHeight(1f, layer, t, level, halfHeight), 0.0001f)
        // Higher layers are folded smaller.
        val inner = WaveDynamics.ribbonHeight(p, 0, t, level, halfHeight)
        val outer = WaveDynamics.ribbonHeight(p, 4, t, level, halfHeight)
        assertTrue(outer < inner || inner == 0f)
    }

    @Test
    fun ribbonTimeGrowsAtPointNineSixPerSecondAndSlowsWhenReduced() {
        assertEquals(0.096f, WaveDynamics.ribbonTimeAdvance(1f), 0.0001f)
        assertEquals(0.096f, WaveDynamics.ribbonTimeAdvance(0.5f), 0.0001f)
        assertTrue(WaveDynamics.ribbonTimeAdvance(1f, reduceAnimation = true) < 0.96f)
        assertEquals(0f, WaveDynamics.ribbonTimeAdvance(Float.NaN), 0f)
        assertEquals(0f, WaveDynamics.ribbonTimeAdvance(0f), 0f)
    }

    @Test
    fun idleLevelKeepsTheFloorAndErrorStaysLow() {
        assertEquals(0.08f, WaveDynamics.ribbonLevel(0f), 0.0001f)
        assertEquals(1f, WaveDynamics.ribbonLevel(1f), 0.0001f)
        assertTrue(WaveDynamics.ribbonLevel(0.5f) > 0.08f)
        assertTrue(
            WaveDynamics.ribbonLevel(0.9f, WaveDynamics.errorAmplitudeScale()) <
                WaveDynamics.ribbonLevel(0.9f),
        )
    }

    @Test
    fun ribbonFillAlphaMatchesDarkAndLight() {
        assertEquals(0.22f, WaveDynamics.ribbonFillAlpha(isDark = true), 0.0001f)
        assertEquals(0.28f, WaveDynamics.ribbonFillAlpha(isDark = false), 0.0001f)
    }

    @Test
    fun roomNoiseStaysLowAndSpeechGoesHigh() {
        var floor = WaveDynamics.VOICE_DB_FLOOR
        // Five seconds of a quiet room: the recogniser reports near-silence.
        repeat(100) {
            floor = WaveDynamics.nextNoiseFloor(floor, db = -1f, dtSeconds = 0.05f)
        }
        val room = WaveDynamics.voiceLevel(db = -1f, noiseFloorDb = floor)
        assertTrue("room noise drew too high at $room (floor $floor)", room < 0.15f)
        // A spoken word jumps to the upper part of the waveform.
        val speech = WaveDynamics.voiceLevel(db = 7f, noiseFloorDb = floor)
        assertTrue("speech drew too low at $speech (floor $floor)", speech > 0.6f)
        assertTrue(speech > room + 0.5f)
    }

    @Test
    fun songLevelUsesAbsoluteRmsTimesFour() {
        assertEquals(0f, WaveDynamics.songLevel(0f), 0.0001f)
        assertEquals(0.08f, WaveDynamics.songLevel(0.02f), 0.0001f)
        assertEquals(0.8f, WaveDynamics.songLevel(0.2f), 0.0001f)
        assertEquals(1f, WaveDynamics.songLevel(0.9f), 0.0001f)
    }

    @Test
    fun smoothingIsPointEighteenPerSixtyHzFrameAndFallsInAboutPointThreeSeconds() {
        assertEquals(0.18f, WaveDynamics.smoothInput(0f, 1f, 1f / 60f), 0.001f)
        assertEquals(0.18f, WaveDynamics.smoothInput(0f, 1f, 2f / 120f), 0.001f)
        var level = 1f
        repeat(18) { level = WaveDynamics.smoothInput(level, 0f, 1f / 60f) }
        assertTrue("after 0.3s down from 1 the level is $level", level < 0.05f)
    }

    @Test
    fun ribbonsMoveSlowerWhenQuietAndFasterWhenLoud() {
        val quiet = WaveDynamics.ribbonPhaseAdvance(0f, 1f / 60f)
        val loud = WaveDynamics.ribbonPhaseAdvance(1f, 1f / 60f)
        assertTrue(quiet > 0f)
        assertTrue(loud > quiet)
    }
}
