package com.music.bitchord.desktop

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer

/**
 * Small JNA bridge to Core Motion's CMHeadphoneMotionManager.
 *
 * The manager exists only on macOS 14 and later. It reports the attitude of
 * connected motion-capable Apple headphones. No other camera or microphone
 * fallback is used here.
 *
 * Callers must check that the process runs from a packaged app bundle before
 * they touch this object, because the system requires NSMotionUsageDescription
 * in the app's Info.plist.
 */
internal object DesktopHeadphoneMotion {

    data class Sample(
        val timestampSeconds: Double,
        val pitchDeg: Float,
        val yawDeg: Float,
        val rollDeg: Float,
    )

    const val NOT_DETERMINED = 0L
    const val RESTRICTED = 1L
    const val DENIED = 2L
    const val AUTHORIZED = 3L

    private interface LibObjC : Library {
        fun objc_getClass(name: String): Pointer?
        fun sel_registerName(name: String): Pointer
    }

    private val objc: LibObjC? by lazy {
        if (!DesktopPlatform.isMac) null
        else runCatching { Native.load("objc", LibObjC::class.java) }.getOrNull()
    }

    private val msgSend: Function? by lazy {
        if (!DesktopPlatform.isMac) null
        else runCatching { NativeLibrary.getInstance("objc").getFunction("objc_msgSend") }.getOrNull()
    }

    private val managerClass: Pointer? by lazy {
        objc?.objc_getClass("CMHeadphoneMotionManager")
    }

    private var manager: Pointer? = null
    private var updatesStarted = false

    /** True when the OS has the headphone motion class and the ObjC bridge loaded. */
    fun isSupported(): Boolean =
        DesktopPlatform.isMac && objc != null && msgSend != null && managerClass != null

    /** Current authorization state: 0 not asked, 1 restricted, 2 denied, 3 allowed. */
    fun authorizationStatus(): Long {
        val o = objc ?: return NOT_DETERMINED
        val send = msgSend ?: return NOT_DETERMINED
        val cls = managerClass ?: return NOT_DETERMINED
        val sel = o.sel_registerName("authorizationStatus")
        return runCatching {
            (send.invoke(Long::class.java, arrayOf(cls, sel)) as? Number)?.toLong()
        }.getOrNull() ?: NOT_DETERMINED
    }

    private fun ensureManager(): Pointer? {
        manager?.let { return it }
        val o = objc ?: return null
        val send = msgSend ?: return null
        val cls = managerClass ?: return null
        val allocSel = o.sel_registerName("alloc")
        val initSel = o.sel_registerName("init")
        val alloc = send.invokePointer(arrayOf(cls, allocSel)) ?: return null
        val instance = send.invokePointer(arrayOf(alloc, initSel)) ?: return null
        manager = instance
        return instance
    }

    /** Whether the Mac reports headphone motion hardware as available. */
    fun isDeviceMotionAvailable(): Boolean {
        val instance = ensureManager() ?: return false
        val o = objc ?: return false
        val send = msgSend ?: return false
        val sel = o.sel_registerName("isDeviceMotionAvailable")
        return runCatching {
            send.invoke(Boolean::class.java, arrayOf(instance, sel)) as? Boolean
        }.getOrNull() ?: false
    }

    /** Starts motion updates. The first call may show the system permission prompt. */
    fun start(): Boolean {
        if (updatesStarted) return true
        val instance = ensureManager() ?: return false
        val o = objc ?: return false
        val send = msgSend ?: return false
        val sel = o.sel_registerName("startDeviceMotionUpdates")
        return runCatching {
            send.invoke(arrayOf(instance, sel))
            updatesStarted = true
            true
        }.getOrElse { error ->
            DesktopTrackLog.log("HeadGesture: start updates failed: ${error.message}")
            false
        }
    }

    /** Stops motion updates and keeps the manager for a later start. */
    fun stop() {
        if (!updatesStarted) return
        updatesStarted = false
        val instance = manager ?: return
        val o = objc ?: return
        val send = msgSend ?: return
        val sel = o.sel_registerName("stopDeviceMotionUpdates")
        runCatching { send.invoke(arrayOf(instance, sel)) }
    }

    /** Reads the latest sample, or null when no headphones are sending motion. */
    fun latest(): Sample? {
        val instance = manager ?: return null
        val o = objc ?: return null
        val send = msgSend ?: return null
        return runCatching {
            val motionSel = o.sel_registerName("deviceMotion")
            val motion = send.invokePointer(arrayOf(instance, motionSel))
            if (motion == null || motion == Pointer.NULL) return@runCatching null
            val attitudeSel = o.sel_registerName("attitude")
            val attitude = send.invokePointer(arrayOf(motion, attitudeSel))
            if (attitude == null || attitude == Pointer.NULL) return@runCatching null
            val timestampSel = o.sel_registerName("timestamp")
            val rollSel = o.sel_registerName("roll")
            val pitchSel = o.sel_registerName("pitch")
            val yawSel = o.sel_registerName("yaw")
            val timestamp = readDouble(send, motion, timestampSel)
            val roll = readDouble(send, attitude, rollSel)
            val pitch = readDouble(send, attitude, pitchSel)
            val yaw = readDouble(send, attitude, yawSel)
            Sample(
                timestampSeconds = timestamp,
                pitchDeg = Math.toDegrees(pitch).toFloat(),
                yawDeg = Math.toDegrees(yaw).toFloat(),
                rollDeg = Math.toDegrees(roll).toFloat(),
            )
        }.getOrNull()
    }

    private fun readDouble(send: Function, obj: Pointer, sel: Pointer): Double =
        (send.invoke(Double::class.java, arrayOf(obj, sel)) as? Number)?.toDouble() ?: 0.0
}
