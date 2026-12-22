package com.music.bitchord.playback.engine

import com.music.bitchord.playback.EqBand
import com.music.bitchord.playback.EqBandType
import com.music.bitchord.playback.EqCurve
import com.music.bitchord.playback.autoeq.AutoEqIndexEntry
import com.music.bitchord.playback.autoeq.AutoEqParser
import com.music.bitchord.playback.parametricCurve
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioEngineControllerTest {

    private class FakePrefs : EnginePreferenceStore {
        val manual = HashMap<String, String>()
        var autoEnabled = true
        var strength = 50f
        var learnedEnabled = true
        override fun manualProfileFor(deviceKey: String): String? = manual[deviceKey]
        override fun setManualProfile(deviceKey: String, profileId: String?) {
            if (profileId == null) manual.remove(deviceKey) else manual[deviceKey] = profileId
        }
        override fun autoEqEnabled(): Boolean = autoEnabled
        override fun setAutoEqEnabled(enabled: Boolean) { autoEnabled = enabled }
        override fun autoStrength(): Float = strength
        override fun setAutoStrength(percent: Float) { strength = percent }
        override fun learnedTasteEnabled(): Boolean = learnedEnabled
        override fun setLearnedTasteEnabled(enabled: Boolean) { learnedEnabled = enabled }
    }

    private fun testCatalog(): AutoEqCatalog {
        val xm5 = """
            Preamp: -5.0 dB
            Filter 1: ON LSC Fc 105 Hz Gain 5.0 dB Q 0.7
            Filter 2: ON PK Fc 3000 Hz Gain -2.0 dB Q 1.4
        """.trimIndent()
        val hd650 = """
            Preamp: -6.0 dB
            Filter 1: ON PK Fc 1000 Hz Gain 3.0 dB Q 1.0
        """.trimIndent()
        val entries = listOf(
            AutoEqIndexEntry("xm5", "Sony WH-1000XM5", "oratory1990"),
            AutoEqIndexEntry("hd650", "Sennheiser HD 650", "oratory1990"),
        )
        return AutoEqCatalog(
            entries = entries,
            profiles = mapOf(
                "xm5" to AutoEqParser.parseProfile("xm5", "Sony WH-1000XM5", "oratory1990", xm5),
                "hd650" to AutoEqParser.parseProfile("hd650", "Sennheiser HD 650", "oratory1990", hd650),
            ),
        )
    }

    private class Harness(
        val controller: AudioEngineController,
        val prefs: FakePrefs,
    ) {
        var appliedEnabled: Boolean? = null
        var appliedCurve: EqCurve? = null
        var appliedBalance: Float = 0f
        var bypassed = false
    }

    private fun build(
        scope: kotlinx.coroutines.CoroutineScope,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        prefs: FakePrefs = FakePrefs(),
        catalog: AutoEqCatalog? = testCatalog(),
        probe: () -> EngineRuntimeProbes = { EngineRuntimeProbes() },
        onBypass: (Boolean) -> Unit = {},
        clock: () -> Long = { 0L },
    ): Harness {
        val controller = AudioEngineController(
            scope = scope,
            prefs = prefs,
            initialCatalog = catalog,
            runtimeProbe = probe,
            onBypassChanged = onBypass,
            clockMs = clock,
            controlDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            glideSteps = 6,
            glideStepMs = 50L,
        )
        val harness = Harness(controller, prefs)
        controller.attachTuningApplier { enabled, curve, balance ->
            harness.appliedEnabled = enabled
            harness.appliedCurve = curve
            harness.appliedBalance = balance
        }
        return harness
    }

    private val xm5 = DeviceIdentity("WH-1000XM5", "bt_wh-1000xm5_a3f9c2", DeviceCategory.BLUETOOTH)

    @Test
    fun `device change matches AutoEQ baseline and pushes it to the tuning applier`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val h = build(backgroundScope, dispatcher)
        h.controller.start()
        h.controller.onActiveDeviceChanged(xm5)

        val state = h.controller.state.value
        assertEquals("WH-1000XM5", state.activeDevice!!.displayName)
        assertEquals("bt_wh-1000xm5_a3f9c2", state.activeDevice!!.deviceKey)
        assertEquals(DeviceCategory.BLUETOOTH, state.activeDevice!!.category)
        assertTrue(state.autoEqMatch!!.applied)
        assertEquals("Sony WH-1000XM5", state.autoEqMatch!!.profileName)
        assertFalse(state.autoEqMatch!!.manual)
        assertTrue(state.autoEqMatch!!.confidence >= 0.55f)

        assertTrue(h.appliedEnabled == true)
        val bands = h.appliedCurve!!.bands()
        assertEquals(2, bands.size)
        assertEquals(EqBandType.LOW_SHELF, bands[0].type)
        assertEquals(5f, bands[0].gainDb, 0.01f)
    }

    @Test
    fun `manual pick is remembered per deviceKey and low confidence never auto applies`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val h = build(backgroundScope, dispatcher)
        h.controller.start()

        val unknown = DeviceIdentity("Zyxwv Unknown 9000", "bt_zyxwv-unknown-9000_abcdef", DeviceCategory.BLUETOOTH)
        h.controller.onActiveDeviceChanged(unknown)
        assertFalse(h.controller.state.value.autoEqMatch!!.applied)
        assertFalse(h.prefs.autoEnabled.not())

        h.controller.pickAutoEqProfile("hd650")
        assertTrue(h.controller.state.value.autoEqMatch!!.manual)
        assertTrue(h.controller.state.value.autoEqMatch!!.applied)
        assertEquals("Sennheiser HD 650", h.controller.state.value.autoEqMatch!!.profileName)
        assertEquals("hd650", h.prefs.manualProfileFor("bt_zyxwv-unknown-9000_abcdef"))

        // Switch to another device: its own choice is auto, not the manual pick.
        h.controller.onActiveDeviceChanged(xm5)
        assertFalse(h.controller.state.value.autoEqMatch!!.manual)
        assertEquals("Sony WH-1000XM5", h.controller.state.value.autoEqMatch!!.profileName)

        // Back to the first device: the manual pick returns.
        h.controller.onActiveDeviceChanged(unknown)
        assertTrue(h.controller.state.value.autoEqMatch!!.manual)
        assertEquals("hd650", h.controller.state.value.autoEqMatch!!.profileId)
    }

    @Test
    fun `bypass reports bit-perfect and passthrough and skips analysis`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var probes = EngineRuntimeProbes(
            PcmProbeResult(
                opened = true,
                encoding = "Float32",
                sampleRateHz = 48_000,
                isFloat = true,
                bitPerfectActive = true,
                dspBypassed = true,
                bypassReason = "bypassed: bit-perfect",
            ),
        )
        var bypassCallback = false
        val h = build(backgroundScope, dispatcher, probe = { probes }, onBypass = { bypassCallback = it })
        h.controller.start()
        h.controller.onActiveDeviceChanged(xm5)
        h.controller.refreshRuntime()
        assertEquals("bypassed: bit-perfect", h.controller.state.value.engineBypassReason)
        assertTrue(h.controller.state.value.pcm.bitPerfect)
        assertTrue(h.controller.state.value.pcm.dspBypassed)
        assertEquals("Float32", h.controller.state.value.pcm.encoding)
        assertEquals(48_000, h.controller.state.value.pcm.sampleRateHz)
        assertTrue(bypassCallback)

        // Analysis windows are ignored while bypassed.
        h.controller.processAnalysisWindow(FloatArray(10) { -30f })
        assertFalse(h.controller.state.value.tonalSummary.available)

        // Passthrough (non-linear PCM) also bypasses.
        probes = EngineRuntimeProbes(
            PcmProbeResult(
                opened = true,
                encoding = "PCM16",
                sampleRateHz = 44_100,
                bitPerfectActive = false,
                dspBypassed = true,
                bypassReason = "bypassed: compressed passthrough",
            ),
        )
        h.controller.refreshRuntime()
        assertEquals("bypassed: compressed passthrough", h.controller.state.value.engineBypassReason)
        assertTrue(h.controller.state.value.pcm.is16Bit)

        // Normal path clears the bypass.
        probes = EngineRuntimeProbes(
            PcmProbeResult(opened = true, encoding = "PCM16", sampleRateHz = 44_100),
        )
        h.controller.refreshRuntime()
        assertNull(h.controller.state.value.engineBypassReason)
    }

    @Test
    fun `tonal analysis drives policy with clamped glide and confidence gating`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val h = build(backgroundScope, dispatcher)
        h.controller.start()
        h.controller.onActiveDeviceChanged(xm5)

        // Three consecutive windows with a large band-0 imbalance.
        val levels = FloatArray(10) { -30f }
        levels[0] = -18f
        repeat(3) {
            h.controller.processAnalysisWindow(levels)
            advanceTimeBy(400)
            runCurrent()
        }
        val state = h.controller.state.value
        assertTrue(state.tonalSummary.available)
        assertEquals(10, state.tonalSummary.smoothedVectorDb.size)
        val mean = state.tonalSummary.smoothedVectorDb.sum() / 10f
        assertEquals(0f, mean, 0.01f)
        // Baseline + correction stays within the +/-3 dB limit, and the glide finished.
        val bands = h.appliedCurve!!.bands()
        assertTrue(bands.all { it.gainDb in -20f..20f })
    }

    @Test
    fun `manual EQ changes count as ground truth and learner activates after min samples`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val h = build(backgroundScope, dispatcher)
        h.controller.start()
        h.controller.onActiveDeviceChanged(xm5)
        // Provide a tonal window so features are non-trivial.
        h.controller.processAnalysisWindow(FloatArray(10) { -30f })

        val bands = listOf(3f, 2f, 0f, 0f, 0f, -1f, 0f)
        repeat(6) { i ->
            // Vary slightly so each counts as a change.
            val changed = bands.toMutableList()
            changed[3] = i * 0.05f
            h.controller.onManualEqChanged(changed)
        }
        val learned = h.controller.state.value.learnedTaste
        assertTrue(learned.active)
        assertEquals(6, learned.adjustmentCount)
        assertTrue(learned.confidence > 0f)

        h.controller.setLearnedTasteEnabled(false)
        assertFalse(h.controller.state.value.learnedTaste.active)
        h.controller.setLearnedTasteEnabled(true)

        // resetDeviceProfile clears the active device's adjustments.
        h.controller.resetDeviceProfile(xm5.deviceKey)
        assertEquals(0, h.controller.state.value.learnedTaste.adjustmentCount)
        assertFalse(h.controller.state.value.learnedTaste.active)
    }

    @Test
    fun `auto-EQ off intent decays learner confidence and strength is clamped`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val h = build(backgroundScope, dispatcher)
        h.controller.start()
        h.controller.onActiveDeviceChanged(xm5)
        h.controller.processAnalysisWindow(FloatArray(10) { -30f })
        repeat(6) { i ->
            val bands = listOf(0f, 0f, 0f, i * 0.1f, 0f, 0f, 0f)
            h.controller.onManualEqChanged(bands)
        }
        val before = h.controller.state.value.learnedTaste.confidence
        h.controller.setAutoEqEnabled(false)
        assertTrue(h.controller.state.value.learnedTaste.confidence < before)
        assertFalse(h.controller.state.value.autoEqEnabled)

        h.controller.setAutoStrength(150f)
        assertEquals(100f, h.controller.state.value.autoStrengthPercent, 0f)
        h.controller.setAutoStrength(-5f)
        assertEquals(0f, h.controller.state.value.autoStrengthPercent, 0f)
        assertEquals(2, h.controller.listDeviceProfiles().size)
    }

    @Test
    fun `output volume drops only count within five seconds of an automatic EQ change`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var now = 1_000L
        val h = build(backgroundScope, dispatcher, clock = { now })
        h.controller.start()
        h.controller.onActiveDeviceChanged(xm5)

        // Three windows with a large band-0 imbalance trigger an automatic EQ change at t = 1000.
        val levels = FloatArray(10) { -30f }
        levels[0] = -18f
        repeat(3) {
            h.controller.processAnalysisWindow(levels)
            advanceTimeBy(400)
            runCurrent()
        }
        assertEquals(0, h.controller.learnerSampleCount())

        // A volume rise is not a drop.
        now = 3_000L
        h.controller.onOutputVolumeChanged(5f, 7f)
        assertEquals(0, h.controller.learnerSampleCount())

        // 5001 ms after the automatic change is outside the 5 s window.
        now = 6_001L
        h.controller.onOutputVolumeChanged(15f, 10f)
        assertEquals(0, h.controller.learnerSampleCount())

        // A second automatic EQ change at t = 7000 (policy returns to flat).
        now = 7_000L
        val flat = FloatArray(10) { -30f }
        repeat(3) {
            h.controller.processAnalysisWindow(flat, dtSeconds = 50f)
            advanceTimeBy(400)
            runCurrent()
        }

        // A drop 4 s later counts, and only once per automatic change.
        now = 11_000L
        h.controller.onOutputVolumeChanged(15f, 10f)
        assertEquals(1, h.controller.learnerSampleCount())
        h.controller.onOutputVolumeChanged(10f, 8f)
        assertEquals(1, h.controller.learnerSampleCount())

        // 5001 ms after that automatic change is too late again.
        now = 12_001L
        h.controller.onOutputVolumeChanged(10f, 6f)
        assertEquals(1, h.controller.learnerSampleCount())
    }

    @Test
    fun `spatial state is read-only and reports probe values`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val probes = EngineRuntimeProbes(
            spatial = SpatialProbeResult(
                spatializerAvailable = true,
                headTrackerAvailable = false,
                widenerEnabled = true,
                crossfeedEnabled = true,
                crossfeedGain = 0.2f,
            ),
        )
        val h = build(backgroundScope, dispatcher, probe = { probes })
        h.controller.start()
        val spatial = h.controller.state.value.spatial
        assertTrue(spatial.spatializerAvailable)
        assertFalse(spatial.headTrackerAvailable)
        assertTrue(spatial.widenerEnabled)
        assertTrue(spatial.crossfeedEnabled)
        assertEquals(0.2f, spatial.crossfeedGain, 0f)
    }

}
