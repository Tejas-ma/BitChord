package com.music.bitchord.desktop

import com.music.bitchord.gestures.HeadGesture
import com.music.bitchord.gestures.HeadGestureEngine
import com.music.bitchord.gestures.HeadPose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

/**
 * Owns the macOS head gesture setting and the polling loop around
 * [HeadGestureEngine].
 *
 * Core Motion is touched only when the app runs from a packaged bundle, because
 * macOS requires NSMotionUsageDescription and crashes a loose run that starts
 * motion updates without it. A development property can override that check.
 */
internal object DesktopHeadGestures {

    enum class Status {
        OFF,
        UNSUPPORTED,
        NEEDS_PACKAGED_APP,
        WAITING_FOR_HEADPHONES,
        PERMISSION_DENIED,
        ACTIVE,
    }

    private const val KEY_ENABLED = "head_gestures_enabled"
    private const val STALE_AFTER_MS = 1_500L
    private const val POLL_MS = 33L
    private const val DEV_PROPERTY = "bitchord.headGestures.dev"
    private const val DEBUG_PROPERTY = "bitchord.headGestures.debug"

    private val persistence = DesktopPersistence()

    private val _enabled = MutableStateFlow(persistence.boolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled

    private val _status = MutableStateFlow(Status.OFF)
    val status: StateFlow<Status> = _status

    private val _lastGesture = MutableStateFlow<HeadGesture?>(null)
    val lastGesture: StateFlow<HeadGesture?> = _lastGesture

    fun setEnabled(value: Boolean) {
        _enabled.value = value
        persistence.saveBoolean(KEY_ENABLED, value)
        if (!value) {
            _status.value = Status.OFF
        } else if (!DesktopPlatform.isMac) {
            _status.value = Status.UNSUPPORTED
        }
    }

    /** A short line that describes what the gesture listener is doing now. */
    fun subtitle(status: Status = _status.value): String = when (status) {
        Status.OFF -> "Off"
        Status.UNSUPPORTED -> "Not available on this Mac"
        Status.NEEDS_PACKAGED_APP -> "Available only in the packaged app"
        Status.WAITING_FOR_HEADPHONES -> "Waiting for AirPods..."
        Status.PERMISSION_DENIED -> "Motion permission denied. Allow it in System Settings."
        Status.ACTIVE -> {
            val gesture = _lastGesture.value
            if (gesture == null) "Connected" else "Connected - last gesture: ${gestureLabel(gesture)}"
        }
    }

    private fun gestureLabel(gesture: HeadGesture): String = when (gesture) {
        HeadGesture.NEXT -> "Next track"
        HeadGesture.PREVIOUS -> "Previous track"
        HeadGesture.TOGGLE_PLAY -> "Play/Pause"
        HeadGesture.VOLUME_UP -> "Volume up"
        HeadGesture.VOLUME_DOWN -> "Volume down"
    }

    private fun isPackagedApp(): Boolean {
        if (System.getProperty(DEV_PROPERTY) == "true") return true
        if (!System.getProperty("jpackage.app-path").orEmpty().isBlank()) return true
        return System.getProperty("java.home").orEmpty().contains(".app/Contents/")
    }

    /**
     * Polls head motion while the setting is on and sends gestures to [onGesture].
     *
     * Cancel this coroutine when the app exits. It stops Core Motion in all exit paths.
     */
    suspend fun run(onGesture: (HeadGesture) -> Unit) {
        val engine = HeadGestureEngine()
        val debug = System.getProperty(DEBUG_PROPERTY) == "true"
        var updatesStarted = false
        var lastTimestamp = Double.NaN
        var lastFreshWallMs = 0L
        var staleHandled = false
        var lastDebugLogMs = 0L
        var lastLoggedStatus: Status? = null

        fun setStatus(value: Status) {
            if (lastLoggedStatus == value) return
            lastLoggedStatus = value
            _status.value = value
            if (value != Status.OFF) DesktopTrackLog.log("HeadGesture: status=$value")
        }

        fun stopUpdates() {
            if (updatesStarted) {
                DesktopHeadphoneMotion.stop()
                updatesStarted = false
            }
            engine.reset()
            lastTimestamp = Double.NaN
            lastFreshWallMs = 0L
            staleHandled = false
        }

        try {
            while (currentCoroutineContext().isActive) {
                if (!_enabled.value) {
                    stopUpdates()
                    setStatus(Status.OFF)
                    delay(80L)
                    continue
                }
                if (!DesktopPlatform.isMac) {
                    stopUpdates()
                    setStatus(Status.UNSUPPORTED)
                    delay(500L)
                    continue
                }
                if (!isPackagedApp()) {
                    stopUpdates()
                    setStatus(Status.NEEDS_PACKAGED_APP)
                    delay(500L)
                    continue
                }
                if (!DesktopHeadphoneMotion.isSupported()) {
                    stopUpdates()
                    setStatus(Status.UNSUPPORTED)
                    delay(500L)
                    continue
                }
                val auth = DesktopHeadphoneMotion.authorizationStatus()
                if (auth == DesktopHeadphoneMotion.RESTRICTED || auth == DesktopHeadphoneMotion.DENIED) {
                    stopUpdates()
                    setStatus(Status.PERMISSION_DENIED)
                    delay(500L)
                    continue
                }
                if (!DesktopHeadphoneMotion.isDeviceMotionAvailable()) {
                    stopUpdates()
                    setStatus(Status.WAITING_FOR_HEADPHONES)
                    delay(300L)
                    continue
                }
                if (!updatesStarted) {
                    if (!DesktopHeadphoneMotion.start()) {
                        stopUpdates()
                        setStatus(Status.WAITING_FOR_HEADPHONES)
                        delay(300L)
                        continue
                    }
                    updatesStarted = true
                    engine.reset()
                    lastTimestamp = Double.NaN
                    lastFreshWallMs = 0L
                    staleHandled = false
                }

                val sample = DesktopHeadphoneMotion.latest()
                val nowMs = System.nanoTime() / 1_000_000L
                if (sample != null && sample.timestampSeconds != lastTimestamp) {
                    lastTimestamp = sample.timestampSeconds
                    lastFreshWallMs = nowMs
                    staleHandled = false
                    if (debug && nowMs - lastDebugLogMs >= 500L) {
                        lastDebugLogMs = nowMs
                        DesktopTrackLog.log(
                            "HeadGesture: pose yaw=${sample.yawDeg} pitch=${sample.pitchDeg} roll=${sample.rollDeg}",
                        )
                    }
                    val gesture = engine.onPose(
                        HeadPose(
                            timestampMs = (sample.timestampSeconds * 1000.0).toLong(),
                            pitchDeg = sample.pitchDeg,
                            yawDeg = sample.yawDeg,
                            rollDeg = sample.rollDeg,
                        ),
                    )
                    setStatus(Status.ACTIVE)
                    if (gesture != null) {
                        _lastGesture.value = gesture
                        runCatching { onGesture(gesture) }
                            .onFailure { DesktopTrackLog.log("HeadGesture: action failed: ${it.message}") }
                    }
                } else if (lastFreshWallMs != 0L && nowMs - lastFreshWallMs > STALE_AFTER_MS) {
                    if (!staleHandled) {
                        staleHandled = true
                        engine.reset()
                    }
                    setStatus(Status.WAITING_FOR_HEADPHONES)
                } else if (lastFreshWallMs != 0L) {
                    setStatus(Status.ACTIVE)
                } else {
                    setStatus(Status.WAITING_FOR_HEADPHONES)
                }
                delay(POLL_MS)
            }
        } finally {
            stopUpdates()
            _status.value = Status.OFF
        }
    }
}
