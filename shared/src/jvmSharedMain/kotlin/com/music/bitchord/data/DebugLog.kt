package com.music.bitchord.data

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Debug logging for code both applications run.
 *
 * Silent until an application installs a [sink]: the phone routes it to
 * logcat on debug builds only, the desktop to its track log.
 *
 * The canvas tags also keep their last few hundred lines in memory
 * ([canvasLog]), so a phone with no adb at hand can still copy or share what
 * the animated-cover pipeline did. Nothing is written to disk and nothing
 * leaves the process until the user asks for it.
 */
object DebugLog {
    fun interface Sink {
        fun log(level: Char, tag: String, message: String, error: Throwable?)
    }

    @Volatile
    var sink: Sink? = null

    /**
     * The tags worth keeping: the animated-cover sources, the repository that
     * picks between them, and the highlight search underneath.
     */
    private val CANVAS_TAGS = setOf(
        "YoutubeHighlightCanvas",
        "HighlightLoop",
        "CanvasRepository",
        "AppleMusicCanvas",
        "SpotifyCanvas",
        "TidalCanvas",
        "CommunityCanvas",
        "LiveWallpaper",
        "Entrance",
    )

    /** How many canvas lines the buffer holds before the oldest is dropped. */
    const val CANVAS_CAPACITY = 400

    // ArrayDeque only, not a third-party buffer: the app and the desktop both
    // compile this file, and both already run on a JVM.
    private val canvasLines = ArrayDeque<String>(CANVAS_CAPACITY)
    private val canvasLock = Any()
    private val canvasClock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** The buffered canvas lines, oldest first, one per line. Empty when none. */
    fun canvasLog(): String = synchronized(canvasLock) { canvasLines.joinToString("\n") }

    fun d(tag: String, message: String) = emit('D', tag, message, null)

    fun i(tag: String, message: String) = emit('I', tag, message, null)

    fun w(tag: String, message: String) = emit('W', tag, message, null)

    fun w(tag: String, message: String, error: Throwable) = emit('W', tag, message, error)

    fun e(tag: String, message: String) = emit('E', tag, message, null)

    fun e(tag: String, message: String, error: Throwable) = emit('E', tag, message, error)

    private fun emit(level: Char, tag: String, message: String, error: Throwable?) {
        if (tag in CANVAS_TAGS) remember(tag, message)
        sink?.log(level, tag, message, error)
    }

    /** Appends one line, dropping the oldest once [CANVAS_CAPACITY] is reached. */
    private fun remember(tag: String, message: String) = synchronized(canvasLock) {
        if (canvasLines.size >= CANVAS_CAPACITY) canvasLines.removeFirst()
        canvasLines.addLast("${canvasClock.format(Date())} $tag $message")
    }
}
