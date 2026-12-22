package com.music.bitchord.playback.engine

import com.music.bitchord.playback.EqBand
import com.music.bitchord.playback.EqBandType
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TonalAnalyzerAndPolicyTest {

    @Test
    fun `tonal vector is ten band levels relative to their mean`() {
        val analyzer = TonalAnalyzer()
        val levels = floatArrayOf(-30f, -30f, -30f, -30f, -30f, -20f, -30f, -30f, -30f, -30f)
        assertTrue(analyzer.update(levels, dtSeconds = 2f, paused = false))
        val vector = analyzer.tonalVector()
        assertEquals(10, vector.size)
        var sum = 0f
        for (v in vector) sum += v
        assertEquals(0f, sum, 1e-3f)
        assertEquals(9f, vector[5], 1e-3f)
        assertEquals(-1f, vector[0], 1e-2f)
    }

    @Test
    fun `silence and paused windows are ignored`() {
        val analyzer = TonalAnalyzer()
        val silent = FloatArray(10) { -120f }
        assertFalse(analyzer.update(silent, 2f, paused = false))
        assertFalse(analyzer.available)
        val audible = FloatArray(10) { -30f }
        assertFalse(analyzer.update(audible, 2f, paused = true))
        assertFalse(analyzer.available)
        assertTrue(analyzer.update(audible, 2f, paused = false, silent = false))
        assertTrue(analyzer.available)
        assertEquals(1, analyzer.windowCount)
    }

    @Test
    fun `smoothing is a roughly 12 second EMA and reset clears it`() {
        val analyzer = TonalAnalyzer(emaSeconds = 12f)
        val first = FloatArray(10) { -40f }
        first[0] = -30f
        analyzer.update(first, 2f, paused = false)
        val v1 = analyzer.tonalVector()

        val second = FloatArray(10) { -40f }
        second[0] = -40f + 10f // relative +10 at band 0
        analyzer.update(second, 2f, paused = false)
        val v2 = analyzer.tonalVector()
        val alpha = (1.0 - kotlin.math.exp(-2.0 / 12.0)).toFloat()
        assertEquals(v1[0] + (9f - v1[0]) * alpha, v2[0], 1e-3f)

        // Big move only lands fully after many time constants.
        repeat(60) { analyzer.update(second, 2f, paused = false) }
        val settled = analyzer.tonalVector()
        assertEquals(9f, settled[0], 0.05f)

        analyzer.reset()
        assertFalse(analyzer.available)
        assertTrue(analyzer.tonalVector().all { it == 0f })
    }

    @Test
    fun `policy clamps offsets to 3 dB and requires consecutive windows`() {
        val policy = AutoEqPolicy(strengthPercent = 100f, consecutiveWindows = 3)
        val loudBand = FloatArray(10)
        loudBand[0] = 8f
        // First two windows are not enough.
        assertEquals(0f, policy.update(loudBand)[0], 0f)
        assertEquals(0f, policy.update(loudBand)[0], 0f)
        val third = policy.update(loudBand)[0]
        assertEquals(-3f, third, 1e-4f)
        // Every band is clamped to the hard +/-3 dB limit.
        assertTrue(policy.currentOffsets().all { abs(it) <= 3f + 1e-5f })
    }

    @Test
    fun `policy scales by strength and ignores moves under hysteresis`() {
        val policy = AutoEqPolicy(strengthPercent = 50f, consecutiveWindows = 3)
        val vector = FloatArray(10)
        vector[2] = 4f // desired = -4 * 0.5 = -2 dB
        repeat(3) { policy.update(vector) }
        assertEquals(-2f, policy.currentOffsets()[2], 1e-4f)

        // A 0.3 dB change is under the 0.5 dB hysteresis threshold and never lands.
        val small = FloatArray(10)
        small[2] = 3.4f // desired = -1.7 dB, difference 0.3 dB
        repeat(10) { policy.update(small) }
        assertEquals(-2f, policy.currentOffsets()[2], 1e-4f)

        val zeroStrength = AutoEqPolicy(strengthPercent = 0f)
        val loud = FloatArray(10) { 6f }
        repeat(5) { zeroStrength.update(loud) }
        assertTrue(zeroStrength.currentOffsets().all { it == 0f })
    }

    @Test
    fun `offsets apply on top of baseline bands and zero baseline becomes ten bands`() {
        val baseline = listOf(
            EqBand(EqBandType.LOW_SHELF, 105f, 6f, 0.7f),
            EqBand(EqBandType.PEAK, 1_000f, 0f, 1.4f),
        )
        val offsets = FloatArray(10)
        offsets[4] = 1.5f // 500 Hz
        offsets[5] = 1.5f // 1000 Hz
        val result = EqBandComposer.applyTonalOffsets(baseline, offsets)
        assertEquals(2, result.size)
        assertEquals(6f, result[0].gainDb, 1.6f) // interpolated near 105 Hz between 63 and 125
        assertEquals(1.5f, result[1].gainDb, 1e-4f)

        val fromFlatBaseline = EqBandComposer.applyTonalOffsets(emptyList(), floatArrayOf(0f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f))
        assertEquals(10, fromFlatBaseline.size)
        assertEquals(2f, fromFlatBaseline[5].gainDb, 1e-4f)
        assertEquals(1_000f, fromFlatBaseline[5].freqHz, 0f)
    }
}
