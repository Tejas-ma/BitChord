package com.music.bitchord.ui.sound

import com.music.bitchord.data.settings.EqualizerMode
import com.music.bitchord.playback.EqualizerPreset
import com.music.bitchord.playback.dsp.CrossfeedPreset
import com.music.bitchord.playback.dsp.DspStatus
import com.music.bitchord.playback.dsp.WarmthModel
import com.music.bitchord.playback.engine.ActiveDeviceState
import com.music.bitchord.playback.engine.AudioEngineController
import com.music.bitchord.playback.engine.AudioEngineState
import com.music.bitchord.playback.engine.AutoEqProfileSummary
import com.music.bitchord.playback.engine.DeviceCategory
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SoundViewModelTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val mainDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestHarness(initial: SoundControls = SoundControls()): Harness {
        val backend = FakeSoundBackend(initial)
        val repo = FakeIrRepository(temp.root)
        val vm = SoundViewModel(
            backend = backend,
            irRepository = repo,
            debounceMs = 100L,
            ioDispatcher = mainDispatcher,
        )
        return Harness(backend, repo, vm)
    }

    private data class Harness(
        val backend: FakeSoundBackend,
        val repo: FakeIrRepository,
        val viewModel: SoundViewModel,
    )

    @Test
    fun profiles_apply_as_batch_and_detect_custom() = runTest(mainDispatcher) {
        val h = TestHarness()
        advanceUntilIdle()
        assertEquals(SoundProfile.FLAT, h.viewModel.state.value.selectedProfile)

        h.viewModel.onIntent(SoundIntent.ApplyProfile(SoundProfile.WARM))
        runCurrent()

        val warmState = h.viewModel.state.value
        assertEquals(SoundProfile.WARM, warmState.selectedProfile)
        assertTrue(warmState.controls.warmthEnabled)
        assertEquals(WarmthModel.TUBE, warmState.controls.warmthModel)
        assertEquals(30f, warmState.controls.warmthDrive)
        assertEquals(40f, warmState.controls.warmthMix)
        assertNotNull(warmState.undo)

        // Any covered control change flips the chip to Custom immediately.
        h.viewModel.onIntent(SoundIntent.SetSubHarmonicEnabled(true))
        runCurrent()
        assertEquals(SoundProfile.CUSTOM, h.viewModel.state.value.selectedProfile)
    }

    @Test
    fun profile_undo_restores_previous_controls() = runTest(mainDispatcher) {
        val h = TestHarness()
        advanceUntilIdle()

        h.viewModel.onIntent(SoundIntent.ApplyProfile(SoundProfile.BASS))
        runCurrent()
        assertEquals(SoundProfile.BASS, h.viewModel.state.value.selectedProfile)

        h.viewModel.onIntent(SoundIntent.UndoProfile)
        runCurrent()
        val restored = h.viewModel.state.value
        assertEquals(SoundProfile.FLAT, restored.selectedProfile)
        assertFalse(restored.controls.subHarmonicEnabled)
        assertFalse(restored.controls.transientEnabled)
        assertFalse(restored.controls.loudnessCompEnabled)
        assertNull(restored.undo)
    }

    @Test
    fun profile_table_stays_within_half_of_every_maximum() {
        SoundProfiles.table.values.forEach { values ->
            assertTrue(values.warmthDrive in 0f..50f)
            assertTrue(values.warmthMix in 0f..50f)
            assertTrue(values.subHarmonicLevel in 0f..50f)
            assertTrue(values.transientAttack in -50f..50f)
            assertTrue(values.transientSustain in -50f..50f)
            assertTrue(values.loudnessCompStrength in 0f..50f)
        }
        // Custom is derivable only, never applied from the table.
        assertFalse(SoundProfiles.table.containsKey(SoundProfile.CUSTOM))
    }

    @Test
    fun bypass_banner_follows_dsp_status_then_engine_fallback() = runTest(mainDispatcher) {
        val h = TestHarness()
        advanceUntilIdle()
        assertNull(h.viewModel.state.value.bypassMode)

        h.backend.dspStatus.value = DspStatus(bypassReason = "bit-perfect")
        runCurrent()
        assertEquals(SoundBypassMode.BIT_PERFECT, h.viewModel.state.value.bypassMode)
        assertTrue(h.viewModel.state.value.isBypassed)

        h.backend.dspStatus.value = DspStatus(bypassReason = "passthrough")
        runCurrent()
        assertEquals(SoundBypassMode.PASSTHROUGH, h.viewModel.state.value.bypassMode)

        // DspStatus says nothing, engine status still reports compressed passthrough.
        h.backend.dspStatus.value = DspStatus()
        h.backend.engineState.update {
            it.copy(engineBypassReason = "bypassed: compressed passthrough")
        }
        runCurrent()
        assertEquals(SoundBypassMode.PASSTHROUGH, h.viewModel.state.value.bypassMode)
    }

    @Test
    fun space_is_unavailable_for_multichannel_and_atmos() = runTest(mainDispatcher) {
        val h = TestHarness()
        advanceUntilIdle()
        assertFalse(h.viewModel.state.value.spaceUnavailable)

        h.backend.streamInfo.value = SoundStreamInfo(multichannel = true)
        runCurrent()
        assertTrue(h.viewModel.state.value.spaceUnavailable)
        assertFalse(h.viewModel.state.value.spaceUnavailableAtmos)

        h.backend.streamInfo.value = SoundStreamInfo(dolbyAtmos = true)
        runCurrent()
        assertTrue(h.viewModel.state.value.spaceUnavailable)
        assertTrue(h.viewModel.state.value.spaceUnavailableAtmos)
    }

    @Test
    fun permission_card_appears_only_for_bluetooth_without_permission() = runTest(mainDispatcher) {
        val h = TestHarness() // FakeSoundBackend defaults to Bluetooth output and no permission.
        advanceUntilIdle()
        assertFalse(h.viewModel.state.value.bluetoothPermissionGranted)
        assertTrue(h.viewModel.state.value.bluetoothPermissionCard)

        h.viewModel.onIntent(SoundIntent.BluetoothPermissionResult(true))
        runCurrent()
        assertTrue(h.viewModel.state.value.bluetoothPermissionGranted)
        assertFalse(h.viewModel.state.value.bluetoothPermissionCard)

        h.viewModel.onIntent(SoundIntent.BluetoothPermissionResult(false))
        h.backend.engineState.update {
            it.copy(activeDevice = ActiveDeviceState("Wired headset", "wired_headset", DeviceCategory.WIRED))
        }
        runCurrent()
        assertFalse(h.viewModel.state.value.bluetoothPermissionCard)

        h.backend.permission = true
        h.backend.engineState.update {
            it.copy(activeDevice = ActiveDeviceState("WH-1000XM5", "bt", DeviceCategory.BLUETOOTH))
        }
        h.viewModel.onIntent(SoundIntent.RefreshBluetoothPermission)
        runCurrent()
        assertTrue(h.viewModel.state.value.bluetoothPermissionGranted)
        assertFalse(h.viewModel.state.value.bluetoothPermissionCard)
    }

    @Test
    fun picking_no_correction_forwards_controller_sentinel() = runTest(mainDispatcher) {
        val h = TestHarness()
        advanceUntilIdle()
        h.viewModel.onIntent(SoundIntent.PickAutoEqProfile(AudioEngineController.NO_CORRECTION_PROFILE))
        assertEquals(
            listOf("pick:${AudioEngineController.NO_CORRECTION_PROFILE}"),
            h.backend.calls.filter { it.startsWith("pick:") },
        )
    }

    @Test
    fun slider_writes_are_debounced_by_100ms() = runTest(mainDispatcher) {
        val h = TestHarness(SoundControls(warmthEnabled = true, warmthDrive = 30f, warmthMix = 40f))
        advanceUntilIdle()

        h.viewModel.onIntent(SoundIntent.SetWarmthDrive(55f))
        advanceTimeBy(60)
        runCurrent()
        assertEquals(30f, h.backend.controls.value.warmthDrive)
        assertEquals(55f, h.viewModel.state.value.controls.warmthDrive)

        advanceTimeBy(60)
        runCurrent()
        assertEquals(55f, h.backend.controls.value.warmthDrive)

        advanceUntilIdle()
        assertEquals(55f, h.viewModel.state.value.controls.warmthDrive)
    }

    @Test
    fun space_modes_are_mutually_exclusive() = runTest(mainDispatcher) {
        val h = TestHarness()
        advanceUntilIdle()

        h.viewModel.onIntent(SoundIntent.SetSpaceMode(SoundSpaceMode.CROSSFEED))
        runCurrent()
        assertEquals(SoundSpaceMode.CROSSFEED, h.viewModel.state.value.spaceMode)
        assertTrue(h.backend.controls.value.crossfeedEnabled)
        assertEquals(CrossfeedPreset.DEFAULT, h.backend.controls.value.crossfeedPreset)
        assertFalse(h.backend.controls.value.spatialAudio)

        h.viewModel.onIntent(SoundIntent.SetSpaceMode(SoundSpaceMode.WIDEN))
        runCurrent()
        assertEquals(SoundSpaceMode.WIDEN, h.viewModel.state.value.spaceMode)
        assertTrue(h.backend.controls.value.spatialAudio)
        assertFalse(h.backend.controls.value.crossfeedEnabled)

        h.viewModel.onIntent(SoundIntent.SetSpaceMode(SoundSpaceMode.ROOM))
        runCurrent()
        assertEquals(SoundSpaceMode.ROOM, h.viewModel.state.value.spaceMode)
        assertTrue(h.backend.controls.value.convolverEnabled)
        assertFalse(h.backend.controls.value.spatialAudio)
    }

    @Test
    fun ir_import_copies_wav_into_private_dir_and_remove_deletes_it() = runTest(mainDispatcher) {
        val h = TestHarness()
        advanceUntilIdle()
        val wav = wavBytes(seconds = 0.25f)
        h.repo.files["content://picker/studio_hall.wav"] = "studio_hall.wav" to wav

        h.viewModel.onIntent(SoundIntent.ImportImpulseResponse("content://picker/studio_hall.wav"))
        advanceUntilIdle()

        val state = h.viewModel.state.value
        val path = state.controls.convolverIrPath
        assertTrue("stored path must be app-private", path.startsWith(temp.root.absolutePath))
        assertEquals("studio_hall.wav", File(path).name)
        assertTrue("picked file must be copied into filesDir", File(path).isFile)
        assertTrue(File(path).readBytes().contentEquals(wav))
        assertTrue(state.controls.convolverEnabled)
        assertEquals(SoundSpaceMode.ROOM, state.spaceMode)
        assertEquals("studio_hall.wav", state.irInfo?.fileName)
        assertEquals(0.25, (state.irInfo?.durationSeconds ?: 0f).toDouble(), 0.01)
        assertNull(state.irError)
        assertEquals(listOf("import:content://picker/studio_hall.wav"), h.repo.calls)

        h.viewModel.onIntent(SoundIntent.RemoveImpulseResponse)
        advanceUntilIdle()
        assertFalse(File(path).exists())
        assertEquals("", h.viewModel.state.value.controls.convolverIrPath)
        assertNull(h.viewModel.state.value.irInfo)
        assertTrue(h.repo.calls.contains("delete:$path"))
    }

    @Test
    fun ir_import_reports_too_long_and_unsupported_files() = runTest(mainDispatcher) {
        val h = TestHarness()
        advanceUntilIdle()

        h.repo.files["content://picker/long.wav"] = "long.wav" to wavBytes(seconds = 2.5f, sampleRate = 8000)
        h.viewModel.onIntent(SoundIntent.ImportImpulseResponse("content://picker/long.wav"))
        advanceUntilIdle()
        assertEquals(IrImportError.TOO_LONG, h.viewModel.state.value.irError)
        assertEquals("", h.viewModel.state.value.controls.convolverIrPath)

        h.repo.files["content://picker/compressed.wav"] = "compressed.wav" to wavBytes(format = 2)
        h.viewModel.onIntent(SoundIntent.ImportImpulseResponse("content://picker/compressed.wav"))
        advanceUntilIdle()
        assertEquals(IrImportError.UNSUPPORTED_FORMAT, h.viewModel.state.value.irError)
        assertEquals("", h.viewModel.state.value.controls.convolverIrPath)
        assertTrue("rejected files must not leave copies", temp.root.listFiles().orEmpty().isEmpty())
    }
}

private class FakeSoundBackend(
    initial: SoundControls = SoundControls(),
    activeDevice: ActiveDeviceState? = ActiveDeviceState("WH-1000XM5", "bluetooth_wh", DeviceCategory.BLUETOOTH),
) : SoundBackend {
    override val engineState = MutableStateFlow(AudioEngineState(activeDevice = activeDevice))
    override val dspStatus = MutableStateFlow(DspStatus())
    override val streamInfo = MutableStateFlow(SoundStreamInfo())
    override val controls = MutableStateFlow(initial)

    val calls = mutableListOf<String>()
    var permission = false
    var profileList: List<AutoEqProfileSummary> = listOf(
        AutoEqProfileSummary("sony_wh_1000xm5", "Sony WH-1000XM5", "oratory1990", 10),
    )

    override fun hasBluetoothPermission(): Boolean = permission

    override fun setAutoEqEnabled(enabled: Boolean) {
        calls += "autoEq:$enabled"
        engineState.update { it.copy(autoEqEnabled = enabled) }
    }

    override fun setAutoStrength(percent: Float) {
        calls += "autoStrength:$percent"
        engineState.update { it.copy(autoStrengthPercent = percent) }
    }

    override fun pickAutoEqProfile(profileId: String?) {
        calls += "pick:$profileId"
    }

    override fun setLearnedTasteEnabled(enabled: Boolean) {
        calls += "learned:$enabled"
        engineState.update { it.copy(learnedTasteEnabled = enabled) }
    }

    override fun resetDeviceProfile(deviceKey: String) {
        calls += "reset:$deviceKey"
    }

    override fun listDeviceProfiles(): List<AutoEqProfileSummary> = profileList

    override fun setSpatialAudio(value: Boolean) {
        calls += "spatial:$value"
        controls.update { it.copy(spatialAudio = value) }
    }

    override fun setCrossfeedEnabled(value: Boolean) {
        calls += "crossfeedEnabled:$value"
        controls.update { it.copy(crossfeedEnabled = value) }
    }

    override fun setCrossfeedPreset(value: CrossfeedPreset) {
        calls += "crossfeedPreset:${value.name}"
        controls.update { it.copy(crossfeedPreset = value) }
    }

    override fun setCrossfeedCutoffHz(value: Float) {
        calls += "crossfeedCutoff:$value"
        controls.update { it.copy(crossfeedCutoffHz = value) }
    }

    override fun setCrossfeedLevelDb(value: Float) {
        calls += "crossfeedLevel:$value"
        controls.update { it.copy(crossfeedLevelDb = value) }
    }

    override fun setConvolverEnabled(value: Boolean) {
        calls += "convolverEnabled:$value"
        controls.update { it.copy(convolverEnabled = value) }
    }

    override fun setConvolverIrPath(value: String) {
        calls += "convolverPath:$value"
        controls.update { it.copy(convolverIrPath = value) }
    }

    override fun setConvolverMix(value: Float) {
        calls += "convolverMix:$value"
        controls.update { it.copy(convolverMix = value) }
    }

    override fun setWarmthEnabled(value: Boolean) {
        calls += "warmthEnabled:$value"
        controls.update { it.copy(warmthEnabled = value) }
    }

    override fun setWarmthModel(value: WarmthModel) {
        calls += "warmthModel:${value.name}"
        controls.update { it.copy(warmthModel = value) }
    }

    override fun setWarmthDrive(value: Float) {
        calls += "warmthDrive:$value"
        controls.update { it.copy(warmthDrive = value) }
    }

    override fun setWarmthTone(value: Float) {
        calls += "warmthTone:$value"
        controls.update { it.copy(warmthTone = value) }
    }

    override fun setWarmthMix(value: Float) {
        calls += "warmthMix:$value"
        controls.update { it.copy(warmthMix = value) }
    }

    override fun setSubHarmonicEnabled(value: Boolean) {
        calls += "subEnabled:$value"
        controls.update { it.copy(subHarmonicEnabled = value) }
    }

    override fun setSubHarmonicLevel(value: Float) {
        calls += "subLevel:$value"
        controls.update { it.copy(subHarmonicLevel = value) }
    }

    override fun setTransientEnabled(value: Boolean) {
        calls += "transientEnabled:$value"
        controls.update { it.copy(transientEnabled = value) }
    }

    override fun setTransientAttack(value: Float) {
        calls += "transientAttack:$value"
        controls.update { it.copy(transientAttack = value) }
    }

    override fun setTransientSustain(value: Float) {
        calls += "transientSustain:$value"
        controls.update { it.copy(transientSustain = value) }
    }

    override fun setLoudnessCompEnabled(value: Boolean) {
        calls += "loudnessEnabled:$value"
        controls.update { it.copy(loudnessCompEnabled = value) }
    }

    override fun setLoudnessCompStrength(value: Float) {
        calls += "loudnessStrength:$value"
        controls.update { it.copy(loudnessCompStrength = value) }
    }

    override fun setLoudnessCompReference(value: Float) {
        calls += "loudnessReference:$value"
        controls.update { it.copy(loudnessCompReference = value) }
    }

    override fun setEqualizerEnabled(value: Boolean) {
        calls += "eqEnabled:$value"
        controls.update { it.copy(equalizerEnabled = value) }
    }

    override fun setEqualizerMode(value: EqualizerMode) {
        calls += "eqMode:${value.name}"
        controls.update { it.copy(equalizerMode = value) }
    }

    override fun setEqualizerTone(x: Int, y: Int) {
        calls += "eqTone:$x,$y"
        controls.update { it.copy(equalizerToneX = x, equalizerToneY = y) }
    }

    override fun setEqualizerFocused(value: Boolean) {
        calls += "eqFocused:$value"
        controls.update { it.copy(equalizerFocused = value) }
    }

    override fun setEqualizerBands(values: List<Float>) {
        calls += "eqBands:$values"
        controls.update {
            it.copy(equalizerBands = values, equalizerPreset = EqualizerPreset.matching(values))
        }
    }

    override fun setEqualizerPreset(preset: EqualizerPreset) {
        calls += "eqPreset:${preset.name}"
        if (preset != EqualizerPreset.CUSTOM) {
            controls.update {
                it.copy(equalizerBands = preset.bands, equalizerPreset = preset)
            }
        }
    }
}

private class FakeIrRepository(private val root: File) : SoundIrRepository {
    private val store = ImpulseResponseStore(root)
    val files = mutableMapOf<String, Pair<String, ByteArray>>()
    val calls = mutableListOf<String>()

    override suspend fun import(uri: String): IrImportOutcome {
        calls += "import:$uri"
        val entry = files[uri] ?: return IrImportOutcome.Error(IrImportError.IO)
        return store.importStream(ByteArrayInputStream(entry.second), entry.first)
    }

    override suspend fun info(path: String): SoundIrInfo? = store.infoFor(path)

    override suspend fun delete(path: String) {
        calls += "delete:$path"
        store.delete(path)
    }
}

private fun wavBytes(
    sampleRate: Int = 48_000,
    channels: Int = 1,
    bits: Int = 16,
    format: Int = 1,
    seconds: Float = 0.25f,
): ByteArray {
    val bytesPerSample = bits / 8
    val frames = (sampleRate * seconds).toInt()
    val dataSize = frames * channels * bytesPerSample
    val out = ByteArray(44 + dataSize)
    val buffer = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put("RIFF".toByteArray())
    buffer.putInt(36 + dataSize)
    buffer.put("WAVE".toByteArray())
    buffer.put("fmt ".toByteArray())
    buffer.putInt(16)
    buffer.putShort(format.toShort())
    buffer.putShort(channels.toShort())
    buffer.putInt(sampleRate)
    buffer.putInt(sampleRate * channels * bytesPerSample)
    buffer.putShort((channels * bytesPerSample).toShort())
    buffer.putShort(bits.toShort())
    buffer.put("data".toByteArray())
    buffer.putInt(dataSize)
    return out
}
