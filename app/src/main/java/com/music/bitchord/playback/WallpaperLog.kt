package com.music.bitchord.playback

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer for the live wallpaper: song changes, clip lookup
 * results, visibility, surface events and errors. The settings screen exports
 * this text so a lock-screen problem can be diagnosed without logcat.
 */
object WallpaperLog {
    private const val MAX_LINES = 500
    private val lines = ArrayDeque<String>()
    private val format = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun add(message: String) {
        val line = "${format.format(Date())} $message"
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    @Synchronized
    fun clear() = lines.clear()
}
