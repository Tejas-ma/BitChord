package com.music.bitchord.playback

import android.content.Context
import android.graphics.Bitmap
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Everything [BitChordLiveWallpaperService] draws, published by the player.
 *
 * The wallpaper engine cannot reach Compose state, and the player must not have
 * to know a wallpaper is on screen: the effect beside the player writes the
 * track, its cover and its lyric line here, and the service reads the latest
 * values on the frame it is already drawing. Nothing here writes back, so a
 * wallpaper that is not selected costs a few small state writes and no frames.
 *
 * Publishing is keyed on the artwork, so a re-render of the same track is a
 * no-op and the cover is decoded once. Empty config switches every field off
 * without stopping playback, which is what lets the service go quiet when the
 * setting is turned off.
 */
/** Why the animated live cover is or is not showing, for the in-app status row. */
enum class LiveCoverStatus {
    OFF,
    MOBILE_BLOCKED,
    LOADING,
    PLAYING,
    LYRICS,
    NO_CLIP,
    PLAYER_ERROR,
}

object LiveWallpaperBridge {

    /** "Live media cover" is on. */
    val enabled = MutableStateFlow(false)

    /** The animated cover sub-option is on (and live lyrics is not). */
    val animated = MutableStateFlow(false)

    /** The live lyrics sub-option is on. */
    val lyrics = MutableStateFlow(false)

    /** Playback is actually running, so the engine may animate. */
    val playing = MutableStateFlow(false)

    /** The current lyric line, or a quiet "Track — Artist" fallback; null in a gap. */
    val line = MutableStateFlow<String?>(null)

    /** The synced lines for the current track; null or empty means no timing. */
    val lyricsLines = MutableStateFlow<List<LyricLine>?>(null)

    /** The last reported playhead, in milliseconds. */
    val positionMs = MutableStateFlow(0L)

    /** When [positionMs] was read, on the [System.nanoTime] clock. */
    val sampledAtNanos = MutableStateFlow(0L)

    /** The rate playback is running at, so the clock follows a speed change. */
    val speed = MutableStateFlow(1f)

    /** Positive values delay the words; negative bring them forward. */
    val offsetMs = MutableStateFlow(0)

    /** The track on screen, for its title while an artwork is loading. */
    val song = MutableStateFlow<Song?>(null)

    /** The decoded sleeve; never recycled here, so a frame being drawn can't lose it. */
    val artwork = MutableStateFlow<Bitmap?>(null)

    /**
     * The looping clip for the current track, when Animated live cover has one.
     *
     * Published by the same effect that publishes the sleeve; null when the
     * option is off or the track has no animated source, which is what keeps
     * the wallpaper on its still cover instead of starting a video player.
     */
    val canvasUrl = MutableStateFlow<String?>(null)

    /** The latest reason the animated cover is or is not playing. */
    val coverStatus = MutableStateFlow<LiveCoverStatus?>(null)

    private val canvasRequestFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val canvasFailureFlow = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** A clip URL the wallpaper player failed on twice, so the next source can be tried. */
    val canvasFailures: SharedFlow<String> = canvasFailureFlow.asSharedFlow()

    /** Reports a clip that still failed after its one retry. */
    fun reportCanvasFailure(url: String) {
        canvasFailureFlow.tryEmit(url)
    }

    /**
     * The engine asking for the clip again, when it is shown and has none.
     *
     * The player owns the lookup, but only the engine knows it has just become
     * visible: on a phone that keeps the engine stopped while the app is open,
     * that moment is when the clip is first needed.
     */
    val canvasRequests: SharedFlow<Unit> = canvasRequestFlow.asSharedFlow()

    /** Asks [PlaybackService] to look the current song's clip up again. */
    fun requestCanvas() {
        canvasRequestFlow.tryEmit(Unit)
    }

    /**
     * How early a line is shown, so it is fully there on its own timestamp.
     *
     * A line that starts fading in at its timestamp is unreadable for the
     * first tenth of a second, which is exactly the moment a listener is
     * waiting for it. Starting the fade this much earlier puts the settled
     * line on screen when the words are actually sung; [offsetMs] still moves
     * everything on top of it.
     */
    const val LINE_LEAD_MS = 100L

    /**
     * A report this close to the clock's own reading is the player's 50 ms tick
     * jittering, not the playhead moving: re-anchoring on it would make the
     * lyric line wobble between two readings of the same moment.
     */
    private const val REANCHOR_MS = 40L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The clock's anchor: a playhead reading, when it was taken, whether the
     * player was running and how fast. Kept apart from the published sample so
     * that a report which merely agrees with the clock leaves it alone.
     */
    @Volatile
    private var anchorMs = 0L

    @Volatile
    private var anchorNanos = 0L

    @Volatile
    private var anchorPlaying = false

    @Volatile
    private var anchorSpeed = 1f

    @Volatile
    private var loadedKey: String? = null

    /** Bumped per request; an older decode that finishes late is dropped. */
    @Volatile
    private var generation = 0

    /**
     * A fresh playhead reading from the player, taken off its own clock. The
     * engine interpolates from here rather than waiting for the next report,
     * which is what lets a line land on its timestamp instead of its tick.
     */
    fun publishPlayback(
        positionMs: Long,
        sampledAtNanos: Long,
        playing: Boolean,
        speed: Float = 1f,
    ) {
        val sample = positionMs.coerceAtLeast(0L)
        val rate = if (speed.isFinite() && speed > 0f) speed else 1f
        this.positionMs.value = sample
        this.sampledAtNanos.value = sampledAtNanos
        this.speed.value = rate
        // Re-anchor only when the clock and the player actually disagree: the
        // player reports every 50 ms and every one of those reports is a
        // fraction of a frame off, so anchoring on each of them would saw the
        // playhead back and forth by a few tens of milliseconds.
        val expected = anchoredMs(sampledAtNanos)
        val reanchor = anchorNanos == 0L ||
            !playing ||
            playing != anchorPlaying ||
            rate != anchorSpeed ||
            kotlin.math.abs(sample - expected) > REANCHOR_MS
        if (reanchor) {
            anchorMs = sample
            anchorNanos = sampledAtNanos
            anchorPlaying = playing
            anchorSpeed = rate
        }
        this.playing.value = playing
    }

    /**
     * The playhead as it should be read at [nowNanos]: the last report plus
     * however long playback has actually run since, shifted by the listener's
     * lyric offset. A paused player keeps the last position. Always >= 0.
     */
    fun interpolatedPositionMs(nowNanos: Long = System.nanoTime()): Long =
        (anchoredMs(nowNanos) - offsetMs.value).coerceAtLeast(0L)

    /**
     * The anchored playhead without the listener's lyric offset, at [nowNanos].
     *
     * Elapsed wall time is scaled by the anchor's speed, so a track played at
     * 1.25x keeps its words on the voice instead of falling behind it by a
     * quarter of a second per second.
     */
    private fun anchoredMs(nowNanos: Long): Long {
        val anchor = anchorNanos
        if (anchor == 0L) return positionMs.value
        val elapsed = if (anchorPlaying && nowNanos > anchor) {
            ((nowNanos - anchor).toDouble() * anchorSpeed / 1_000_000.0).toLong()
        } else {
            0L
        }
        return anchorMs + elapsed
    }

    /**
     * The line due at [nowNanos], with the track's own credits as the fallback.
     *
     * The playhead is read [LINE_LEAD_MS] ahead of where it is, so the line is
     * already arriving over its timestamp rather than starting there.
     */
    fun lineAt(nowNanos: Long = System.nanoTime()): String? {
        val track = song.value ?: return null
        return displayedLiveLine(
            track,
            lyricsLines.value,
            interpolatedPositionMs(nowNanos) + LINE_LEAD_MS,
        )
    }

    fun publishSong(context: Context, value: Song?) {
        song.value = value
        val url = (value?.thumbnailUrl ?: value?.localUri)?.takeIf { it.isNotBlank() }
        if (url == null) {
            loadedKey = null
            artwork.value = null
            return
        }
        if (url == loadedKey) return
        val token = ++generation
        val app = context.applicationContext
        scope.launch {
            val edge = min(
                app.resources.displayMetrics.widthPixels.coerceAtLeast(1),
                MAX_EDGE_PX,
            )
            val request = ImageRequest.Builder(app)
                .data(url)
                .size(edge)
                // A hardware bitmap can't be drawn onto the software canvas
                // the wallpaper engine locks.
                .allowHardware(false)
                .build()
            val bitmap = runCatching { SingletonImageLoader.get(app).execute(request) }
                .getOrNull()
                ?.let { it as? SuccessResult }
                ?.image
                ?.toBitmap()
            if (token != generation) return@launch
            loadedKey = url
            artwork.value = bitmap
        }
    }

    private const val MAX_EDGE_PX = 1_600
}
