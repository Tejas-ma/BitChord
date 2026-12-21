package com.music.bitchord.playback.engine

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTasteModelTest {

    private fun vector(seed: Float): FloatArray = FloatArray(10) { i -> ((i % 3) - 1) * 2f + seed * 0.1f }

    private fun targets(v: Float): FloatArray = FloatArray(10) { i -> if (i == 0) v else 0f }

    @Test
    fun `updating one device never changes another device`() {
        val registry = DeviceTasteRegistry()
        val a = registry.modelFor("usb_first")
        val b = registry.modelFor("bt_second")
        val bBefore = b.weightsCopy()

        repeat(8) { a.onManualEqChange(vector(it.toFloat()), targets(1.5f)) }

        assertTrue(a.adjustmentCount == 8)
        assertEquals(0, b.adjustmentCount)
        assertTrue(bBefore.contentEquals(b.weightsCopy()))
        assertFalse(b.predictOffsets(vector(1f)).active)

        val aBefore = a.weightsCopy()
        repeat(8) { b.onManualEqChange(vector(it.toFloat()), targets(-2f)) }
        assertTrue(aBefore.contentEquals(a.weightsCopy()))
        assertEquals(8, b.adjustmentCount)
    }

    @Test
    fun `learned offsets wait for the minimum sample count and stay within 3 dB`() {
        val model = DeviceTasteModel("usb_first")
        repeat(DeviceTasteModel.MIN_SAMPLES_FOR_APPLY - 1) {
            model.onManualEqChange(vector(it.toFloat()), targets(1f))
        }
        val early = model.predictOffsets(vector(0f))
        assertFalse(early.active)
        assertTrue(early.offsetsDb.all { it == 0f })

        repeat(20) {
            model.onManualEqChange(vector(it.toFloat()), targets(10f))
        }
        val learned = model.predictOffsets(vector(0f))
        assertTrue(learned.active)
        assertTrue(learned.offsetsDb.all { abs(it) <= 3f + 1e-5f })
        assertEquals(24, learned.adjustmentCount)
        assertTrue(learned.confidence > 0f && learned.confidence <= 1f)
    }

    @Test
    fun `finishing a track does not move weights beyond a tiny epsilon but can raise confidence`() {
        val model = DeviceTasteModel("usb_first")
        repeat(6) { model.onManualEqChange(vector(it.toFloat()), targets(1f)) }
        val before = model.weightsCopy()
        val confidenceBefore = model.confidence
        model.onTrackCompleted(vector(2f))
        val after = model.weightsCopy()
        var maxDelta = 0f
        for (i in before.indices) {
            val d = abs(after[i] - before[i])
            if (d > maxDelta) maxDelta = d
        }
        assertTrue("weight delta was $maxDelta", maxDelta <= 1e-4f)
        assertTrue(model.confidence >= confidenceBefore)
    }

    @Test
    fun `turning auto-EQ off decays learned intensity`() {
        val model = DeviceTasteModel("usb_first")
        repeat(8) { model.onManualEqChange(vector(it.toFloat()), targets(1f)) }
        val before = model.confidence
        val offsetsBefore = model.predictOffsets(vector(0f)).offsetsDb.copyOf()
        model.onAutoEqDisabled()
        assertTrue(model.confidence < before)
        val after = model.predictOffsets(vector(0f))
        assertTrue(abs(after.offsetsDb[0]) < abs(offsetsBefore[0]) + 1e-6f)
    }

    @Test
    fun `volume drop only counts within 5 seconds of an automatic EQ change`() {
        val model = DeviceTasteModel("usb_first")
        repeat(6) { model.onManualEqChange(vector(it.toFloat()), targets(1f)) }
        val v = vector(0f)
        assertFalse("no automatic change yet", model.onVolumeDrop(1_000L, v))

        model.onAutomaticEqChange(10_000L)
        assertFalse("6 seconds later is too late", model.onVolumeDrop(16_001L, v))
        assertTrue("within 5 seconds counts", model.onVolumeDrop(12_000L, v))
        assertFalse("same automatic change counts once", model.onVolumeDrop(12_500L, v))

        model.onAutomaticEqChange(20_000L)
        assertTrue(model.onVolumeDrop(20_100L, v))
        assertFalse(model.onVolumeDrop(20_200L, v))
    }

    @Test
    fun `state round-trips with schema version and rejects other devices`() {
        val model = DeviceTasteModel("bt_headphones")
        repeat(7) { model.onManualEqChange(vector(it.toFloat()), targets(1.2f)) }
        val state = model.exportState()
        assertEquals(DeviceTasteState.SCHEMA_VERSION, state.schemaVersion)
        assertEquals("bt_headphones", state.deviceKey)
        assertTrue(model.estimatedBytes < DeviceTasteModel.MAX_STORAGE_BYTES)

        val restored = DeviceTasteModel("bt_headphones")
        assertTrue(restored.restore(state))
        assertEquals(model.adjustmentCount, restored.adjustmentCount)
        assertEquals(model.sampleCount, restored.sampleCount)
        assertTrue(model.weightsCopy().contentEquals(restored.weightsCopy()))

        val other = DeviceTasteModel("usb_dac")
        assertFalse(other.restore(state))
        val wrongSchema = state.copy(schemaVersion = 99)
        assertFalse(restored.restore(wrongSchema))
    }

    @Test
    fun `reset clears adjustments for one device`() {
        val registry = DeviceTasteRegistry()
        val a = registry.modelFor("a")
        val b = registry.modelFor("b")
        repeat(6) {
            a.onManualEqChange(vector(it.toFloat()), targets(1f))
            b.onManualEqChange(vector(it.toFloat()), targets(1f))
        }
        registry.resetDevice("a")
        assertEquals(0, registry.modelFor("a").adjustmentCount)
        assertEquals(6, registry.modelFor("b").adjustmentCount)
    }
}
