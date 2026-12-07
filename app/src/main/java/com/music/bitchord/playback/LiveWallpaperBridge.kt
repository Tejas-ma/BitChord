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
import kotlinx.coroutines.flow.MutableStateFlow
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
    fun publishPlayback(positionMs: Long, sampledAtNanos: Long, playing: Boolean) {
        this.positionMs.value = positionMs.coerceAtLeast(0L)
        this.sampledAtNanos.value = sampledAtNanos
        this.playing.value = playing
    }

    /**
     * The playhead as it should be read at [nowNanos]: the last report plus
     * however long playback has actually run since, shifted by the listener's
     * lyric offset. A paused player keeps the last position. Always >= 0.
     */
    fun interpolatedPositionMs(nowNanos: Long = System.nanoTime()): Long {
        val sampled = sampledAtNanos.value
        val elapsed = if (playing.value && sampled > 0L && nowNanos > sampled) {
            (nowNanos - sampled) / 1_000_000L
        } else {
            0L
        }
        return (positionMs.value + elapsed - offsetMs.value).coerceAtLeast(0L)
    }

    /** The line due at [nowNanos], with the track's own credits as the fallback. */
    fun lineAt(nowNanos: Long = System.nanoTime()): String? {
        val track = song.value ?: return null
        return displayedLiveLine(track, lyricsLines.value, interpolatedPositionMs(nowNanos))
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
