package com.music.bitchord.playback.dsp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoudnessCompensationMathTest {
    private fun settings(strength: Float = 100f, ref: Float = 70f) =
        LoudnessCompensationSettings(enabled = true, strengthPercent = strength, referenceLevelPercent = ref)

    @Test
    fun gainsAreZeroAtOrAboveReference() {
        val s = settings()
        val at = LoudnessCompensationMath.shelfGains(0.7f, 1f, s)
        assertEquals(0f, at.bassDb)
        assertEquals(0f, at.trebleDb)
        val above = LoudnessCompensationMath.shelfGains(0.9f, 1f, s)
        assertEquals(0f, above.bassDb)
        assertEquals(0f, above.trebleDb)
    }

    @Test
    fun gainsGrowAsLevelFallsAndMonotonically() {
        val s = settings()
        val levels = listOf(0.70f, 0.60f, 0.45f, 0.30f, 0.15f, 0.05f)
        var lastBass = -1f
        var lastTreble = -1f
        for (lv in levels) {
            val g = LoudnessCompensationMath.shelfGains(lv, 1f, s)
            assertTrue(g.bassDb >= lastBass, "bass monotonic at $lv")
            assertTrue(g.trebleDb >= lastTreble, "treble monotonic at $lv")
            assertTrue(g.bassDb >= g.trebleDb)
            lastBass = g.bassDb
            lastTreble = g.trebleDb
        }
        val lower = LoudnessCompensationMath.shelfGains(0.2f, 1f, s)
        val higher = LoudnessCompensationMath.shelfGains(0.5f, 1f, s)
        assertTrue(lower.bassDb > higher.bassDb)
        assertTrue(lower.trebleDb > higher.trebleDb)
    }

    @Test
    fun playerVolumeCombinesWithStreamVolume() {
        val s = settings()
        val a = LoudnessCompensationMath.shelfGains(0.7f, 0.5f, s)
        val b = LoudnessCompensationMath.shelfGains(0.35f, 1f, s)
        assertEquals(a.bassDb, b.bassDb, 1e-4f)
        assertEquals(a.trebleDb, b.trebleDb, 1e-4f)
    }

    @Test
    fun gainsRespectCapsAndStrength() {
        val full = LoudnessCompensationMath.shelfGains(0f, 1f, settings(100f, 100f))
        assertEquals(10f, full.bassDb)
        assertEquals(6f, full.trebleDb)
        val half = LoudnessCompensationMath.shelfGains(0f, 1f, settings(50f, 100f))
        assertEquals(5f, half.bassDb)
        assertEquals(3f, half.trebleDb)
        val disabled = LoudnessCompensationMath.shelfGains(
            0f, 1f, LoudnessCompensationSettings(enabled = false, strengthPercent = 100f),
        )
        assertEquals(0f, disabled.bassDb)
        assertEquals(0f, disabled.trebleDb)
    }
}
