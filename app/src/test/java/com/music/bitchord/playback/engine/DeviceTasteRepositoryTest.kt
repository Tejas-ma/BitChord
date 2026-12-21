package com.music.bitchord.playback.engine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceTasteRepositoryTest {

    @Test
    fun `saves atomically with schema version, debounced on IO dispatcher`() = runTest {
        val filesDir = Files.createTempDirectory("bitchord_taste").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repo = DeviceTasteRepository(filesDir, ioDispatcher = dispatcher, debounceMs = 400)
        val key = "bt_wh-1000xm5_a3f9c2"
        val modelA = DeviceTasteModel(key)
        repeat(6) { modelA.onManualEqChange(FloatArray(10), FloatArray(10)) }
        val first = modelA.exportState()
        val modelB = DeviceTasteModel(key)
        repeat(8) { modelB.onManualEqChange(FloatArray(10), FloatArray(10)) }
        val second = modelB.exportState()

        repo.saveDebounced(key, first)
        advanceTimeBy(200)
        runCurrent()
        repo.saveDebounced(key, second)
        advanceTimeBy(399)
        runCurrent()
        val file = java.io.File(filesDir, "eq_profiles/$key.json")
        assertFalse("debounced write must not land early", file.exists())

        advanceTimeBy(2)
        runCurrent()
        assertTrue(file.isFile)
        assertFalse("temp file must be renamed away", java.io.File(filesDir, "eq_profiles/$key.json.tmp").exists())
        val text = file.readText()
        assertTrue(text.contains("\"schemaVersion\":1"))
        assertFalse("raw MAC-like address must never be in the file name", file.name.contains("A4"))

        val loaded = repo.load(key)
        assertNotNull(loaded)
        assertEquals(key, loaded!!.deviceKey)
        assertEquals(DeviceTasteState.SCHEMA_VERSION, loaded.schemaVersion)
        assertEquals(second.adjustmentCount, loaded.adjustmentCount)
        assertEquals(second.sampleCount, loaded.sampleCount)

        repo.resetDevice(key)
        advanceUntilIdle()
        assertNull(repo.load(key))
        repo.close()
    }

    @Test
    fun `load rejects a state saved for another device`() {
        val filesDir = Files.createTempDirectory("bitchord_taste2").toFile()
        val repo = DeviceTasteRepository(filesDir)
        val model = DeviceTasteModel("usb_a")
        repo.saveNow("usb_a", model.exportState().copy(deviceKey = "usb_b"))
        assertNull(repo.load("usb_a"))
        repo.close()
    }
}
