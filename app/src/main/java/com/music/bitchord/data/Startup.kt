package com.music.bitchord.data

import android.os.Process
import android.os.SystemClock

/**
 * Marks on the launch timeline, written under the entrance's own tag so one
 * `adb logcat -s Entrance` shows the clip and the startup work around it on
 * the same clock.
 *
 * The offset is milliseconds since this process started, which is the number
 * that matters: the system splash stays up until the app draws its first
 * frame, so a mark that lands seconds in is time the listener spent looking at
 * the splash rather than at the entrance.
 */
internal object Startup {
    fun mark(message: String) {
        val sinceStart = SystemClock.uptimeMillis() - Process.getStartUptimeMillis()
        DebugLog.i("Entrance", "entrance: $message at +$sinceStart ms")
    }
}
