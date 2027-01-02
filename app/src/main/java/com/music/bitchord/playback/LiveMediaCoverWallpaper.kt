package com.music.bitchord.playback

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.min

/**
 * Paints the playing cover onto the lock screen while "Live media cover" is on.
 *
 * Only ever [WallpaperManager.FLAG_LOCK]: the home screen is the listener's own
 * and this feature has no business changing it. Everything is keyed on the
 * artwork (and, with live lyrics on, the current line), so a run of rapid skips
 * makes one call at the end rather than one per track, and a line that has not
 * changed is a no-op.
 *
 * Before the first cover is written, the lock wallpaper it replaces is saved to
 * app storage; switching the feature off puts it back, and only
 * [WallpaperManager.FLAG_LOCK] is touched either way.
 *
 * Every failure is swallowed. A vendor that forbids lock-screen wallpapers, a
 * cover that cannot be fetched, or a workspace that has the wallpaper locked
 * must never interrupt playback — the wallpaper is the least important thing
 * on screen.
 */
object LiveMediaCoverWallpaper {

    /** Long enough to absorb a burst of skips, short enough to feel like the track's own. */
    private const val DEBOUNCE_MS = 850L

    /** A lyric line is due now, so it should not wait behind the skip debounce. */
    private const val LINE_DEBOUNCE_MS = 90L

    /** Cards sit comfortably inside this; a 4K target would only cost memory. */
    private const val MAX_EDGE_PX = 1_600

    private const val BACKUP_DIR = "live-media-cover"
    private const val BACKUP_FILE = "original-lock-wallpaper"
    private const val BACKUP_MARKER = "original-lock-wallpaper.state"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null

    /**
     * The OS refused to paint the lock screen at all — an OEM restriction
     * (Xiaomi, some Samsung and carrier builds), not a failure worth retrying.
     *
     * Exposed so Appearance can say so once, in place, instead of the feature
     * looking silently broken. Nothing here ever throws or interrupts playback;
     * the cover simply stops being drawn on the lock screen.
     */
    val restricted = MutableStateFlow(false)

    /** The last cover actually handed to the OS, so the same art is never written twice. */
    @Volatile
    private var appliedKey: String? = null

    /** The downloaded sleeve, kept so a lyric change never fetches or decodes it again. */
    private var cachedArtwork: String? = null
    private var cachedSource: Bitmap? = null

    /**
     * The last composed panel, kept so the next track can blend from it rather
     * than cutting. Never written while a live wallpaper engine owns the
     * screen — this is the static path's own memory.
     */
    @Volatile
    private var lastComposite: Bitmap? = null

    @Volatile
    private var lastArtwork: String? = null

    /** True while [crossfade] is drawing from [lastComposite]. */
    @Volatile
    private var crossfading = false

    /** Set once the original lock wallpaper has been saved (or found absent). */
    @Volatile
    private var backupChecked = false

    /**
     * A new track, or a new lyric line, arrived. [line] is the text live lyrics
     * wants under the cover; null omits the line. [urgent] skips the track
     * debounce so a lyric lands on its timestamp rather than a beat late.
     */
    fun request(context: Context, song: Song, line: String?, urgent: Boolean = false) {
        // Selection is independent of engine visibility: a hidden live
        // wallpaper engine is still the selected wallpaper, and writing a
        // still bitmap behind it would replace it.
        val skip = stillWriteSkipReason(context)
        if (skip != null) {
            WallpaperLog.add("still write skipped: song change reason=$skip")
            return
        }
        val artwork = song.thumbnailUrl ?: song.localUri ?: return
        val key = "$artwork|$line"
        if (key == appliedKey) return
        pending?.cancel()
        pending = scope.launch {
            delay(if (urgent) LINE_DEBOUNCE_MS else DEBOUNCE_MS)
            apply(context.applicationContext, artwork, key, line)
        }
    }

    /** Null when a still-image write is allowed; otherwise the logged reason. */
    internal fun stillWriteSkipReason(context: Context): String? =
        WallpaperWriteGuard.skipReason(
            animatedLiveCover = AppSettings.animatedLiveCoverEnabled.value,
            selection = LiveWallpaperSelection.state(context),
        )

    private fun canWriteStill(context: Context, what: String): Boolean {
        val skip = stillWriteSkipReason(context)
        if (skip != null) {
            WallpaperLog.add("still write skipped: $what reason=$skip")
            return false
        }
        return true
    }

    /** The switch went off: forget the last cover so turning it back on paints again. */
    fun reset() {
        pending?.cancel()
        pending = null
        appliedKey = null
    }

    /**
     * Puts the wallpaper back the way it was before BitChord touched it. Called
     * when "Live media cover" is turned off; does nothing if it never painted.
     */
    fun restore(context: Context) {
        pending?.cancel()
        pending = null
        appliedKey = null
        val composed = lastComposite
        lastComposite = null
        lastArtwork = null
        scope.launch {
            // Never write the saved wallpaper back while BitChord's live
            // wallpaper is selected (or selection cannot be confirmed).
            if (!canWriteStill(context.applicationContext, "restore")) {
                if (composed != null && !crossfading && !composed.isRecycled) composed.recycle()
                return@launch
            }
            restoreBackup(context.applicationContext)
            if (composed != null && !crossfading && !composed.isRecycled) composed.recycle()
        }
    }

    private suspend fun apply(context: Context, artwork: String, key: String, line: String?) {
        if (!canWriteStill(context, "apply")) return
        val manager = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return
        if (!wallpaperAllowed(manager)) return
        ensureBackup(context, manager)
        val source = loadArtwork(context, artwork) ?: return
        val target = lockScreenSize(context) ?: return
        val next = composeLockScreen(source, target.first, target.second, line) ?: return

        // A new sleeve fades in from the one already on screen across a few
        // intermediate panels. A lyric-only change has nothing to blend from
        // and is written straight, so a busy lyric doesn't cost four writes.
        val previous = lastComposite
        val blend = previous != null &&
            !previous.isRecycled &&
            lastArtwork != artwork &&
            previous.width == next.width &&
            previous.height == next.height
        val written = if (blend) {
            crossfading = true
            try {
                crossfade(context, manager, previous, next)
            } finally {
                crossfading = false
            }
        } else {
            setLockWallpaper(context, manager, next)
        }
        if (!written) {
            next.recycle()
            return
        }

        appliedKey = key
        val old = lastComposite
        lastComposite = next
        lastArtwork = artwork
        // Only once the new panel is in place and nothing is drawing from the
        // old one: a crossfade reads it, and a cancelled one never got here.
        if (old != null && old !== next && !crossfading && !old.isRecycled) old.recycle()
    }

    private fun setLockWallpaper(
        context: Context,
        manager: WallpaperManager,
        bitmap: Bitmap,
    ): Boolean {
        if (!canWriteStill(context, "setBitmap")) return false
        return try {
            manager.setBitmap(bitmap, null, true, WallpaperManager.FLAG_LOCK)
            WallpaperLog.add("still write setBitmap: live wallpaper not selected, animated off")
            if (restricted.value) restricted.value = false
            true
        } catch (_: SecurityException) {
        // The OEM forbids third-party lock-screen wallpapers. Report it once so
        // the setting can explain itself; nothing else to do.
        restricted.value = true
        false
        } catch (_: Exception) {
            // IOException, IllegalArgumentException, a revoked permission — all
            // equally unimportant next to the music that is still playing.
            false
        }
    }

    /**
     * Four panels from the outgoing sleeve to the incoming one, each written to
     * the lock screen in turn. The first is already three-quarters of the way
     * to the new cover, so a burst of skips never leaves the old one lingering.
     * Cancellation (a newer track) lands in [delay] and recycles the scratch
     * frame, leaving the last complete panel on screen.
     */
    private suspend fun crossfade(
        context: Context,
        manager: WallpaperManager,
        from: Bitmap,
        to: Bitmap,
    ): Boolean {
        val frame = Bitmap.createBitmap(to.width, to.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(frame)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            for (step in 1..CROSSFADE_STEPS) {
                val progress = step.toFloat() / CROSSFADE_STEPS
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                canvas.drawBitmap(to, 0f, 0f, null)
                paint.alpha = ((1f - progress) * 255f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(from, 0f, 0f, paint)
                if (!setLockWallpaper(context, manager, frame)) return false
                if (step < CROSSFADE_STEPS) delay(CROSSFADE_FRAME_MS)
            }
            return true
        } finally {
            frame.recycle()
        }
    }

    private fun wallpaperAllowed(manager: WallpaperManager): Boolean {
        val allowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (runCatching { !manager.isSetWallpaperAllowed }.getOrDefault(false)) false
            else runCatching { manager.isWallpaperSupported }.getOrDefault(true)
        } else {
            runCatching { manager.isWallpaperSupported }.getOrDefault(true)
        }
        // A device that does not support wallpapers at all has the same answer
        // for every track: say so rather than retrying per song.
        if (!allowed) restricted.value = true
        return allowed
    }

    private suspend fun loadArtwork(context: Context, artwork: String): Bitmap? {
        cachedSource?.let { if (cachedArtwork == artwork) return it }
        val target = lockScreenSize(context) ?: return null
        val request = ImageRequest.Builder(context)
            .data(artwork)
            .size(maxOf(target.first, target.second))
            // The blur below reads pixels, and a hardware bitmap cannot be
            // drawn into a software canvas at all.
            .allowHardware(false)
            .build()
        val source = runCatching { SingletonImageLoader.get(context).execute(request) }
            .getOrNull()
            ?.let { it as? SuccessResult }
            ?.image
            ?.toBitmap()
            ?: return null
        // The old sleeve is left to the collector rather than recycled: it
        // came out of Coil, and Coil may still be holding it as its own cached
        // bitmap, so recycling it here pulls the pixels out from under a decode
        // that is not ours.
        cachedSource = source
        cachedArtwork = artwork
        return source
    }

    /**
     * The screen's own shape when the platform can say it, clamped to something
     * a phone lock screen can actually use. The manager's "desired" size is the
     * crop the wallpaper picker wants, not necessarily the panel's aspect.
     */
    private fun lockScreenSize(context: Context): Pair<Int, Int>? {
        val metrics = context.resources.displayMetrics
        if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) return null
        val ratio = metrics.heightPixels.toFloat() / metrics.widthPixels
        val width = min(metrics.widthPixels, MAX_EDGE_PX)
        val height = (width * ratio).toInt().coerceIn(1, MAX_EDGE_PX * 2)
        return width to height
    }

    /**
     * A square cover on a tall panel: a blurred copy of it fills the edges, and
     * the picture itself sits centred inside a softly rounded frame. When live
     * lyrics is on, one line of the same weight and colour as the full-screen
     * player sits directly below the card. Stretching the square to the panel
     * was the alternative, and it made every face on every sleeve look wrong.
     */
    private fun composeLockScreen(
        source: Bitmap,
        width: Int,
        height: Int,
        line: String?,
    ): Bitmap? = runCatching {
        val target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)

        // A tiny copy scaled back up with bilinear filtering is a soft, cheap
        // blur: precise enough for a backdrop nobody looks at directly.
        val tiny = Bitmap.createScaledBitmap(source, 32, 32, true)
        canvas.drawBitmap(
            tiny,
            null,
            Rect(0, 0, width, height),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        tiny.recycle()

        // Darken the wash so the card's own colours stay the subject.
        canvas.drawColor(0x66000000)

        val side = (min(width, height) * 0.78f).toInt()
        val left = (width - side) / 2f
        // With a lyric below it the card rides a little higher, so the pair
        // reads as one centred block instead of the line falling off the panel.
        val lineSize = side * LYRIC_SIZE_RATIO
        val lineGap = side * 0.075f
        val blockShift = if (line != null) (lineSize + lineGap) / 2f else 0f
        val top = (height - side) / 2f - blockShift
        val card = RectF(left, top, left + side, top + side)
        val radius = side * 0.055f

        val rounded = Path().apply { addRoundRect(card, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(rounded)
        canvas.drawBitmap(source, null, card, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()

        // A hairline edge so a pale sleeve still separates from a pale wash.
        canvas.drawRoundRect(
            card,
            radius,
            radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = 0x33FFFFFF
            },
        )

        if (!line.isNullOrBlank()) {
            drawLyricLine(canvas, line, width.toFloat() / 2f, card.bottom + lineGap + lineSize, lineSize)
        }
        target
    }.getOrNull()

    /**
     * The same presentation as the player's one-line lyric strip: a medium
     * weight, white, a single line, ellipsised rather than wrapped, with a soft
     * shadow so it survives a pale sleeve.
     */
    private fun drawLyricLine(canvas: Canvas, text: String, centerX: Float, baseline: Float, size: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xF2FFFFFF.toInt()
            textSize = size.coerceAtLeast(14f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
            setShadowLayer(size * 0.14f, 0f, size * 0.05f, 0x99000000.toInt())
        }
        val maxWidth = canvas.width * 0.86f
        val fitted = fitLine(paint, text, maxWidth)
        val textWidth = paint.measureText(fitted)
        canvas.drawText(fitted, centerX - textWidth / 2f, baseline, paint)
    }

    /** Truncates with an ellipsis at the edge, as the player's strip does. */
    private fun fitLine(paint: Paint, text: String, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "\u2026"
        val available = maxWidth - paint.measureText(ellipsis)
        if (available <= 0f) return ellipsis
        val count = paint.breakText(text, true, available, null).coerceAtLeast(1)
        return text.substring(0, count).trimEnd() + ellipsis
    }

    // ---- Original wallpaper backup -------------------------------------------------

    /**
     * Saves the lock wallpaper BitChord is about to replace. A lock screen that
     * follows the home wallpaper (no separate file) is recorded as such, so the
     * restore clears `FLAG_LOCK` and lets it follow home again rather than
     * pinning a stale copy of the system wallpaper.
     */
    private fun ensureBackup(context: Context, manager: WallpaperManager) {
        if (backupChecked) return
        val marker = backupMarker(context)
        if (marker.exists()) {
            backupChecked = true
            return
        }
        runCatching {
            marker.parentFile?.mkdirs()
            val descriptor = runCatching { manager.getWallpaperFile(WallpaperManager.FLAG_LOCK) }
                .getOrNull()
            if (descriptor != null) {
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { source ->
                    FileOutputStream(backupFile(context)).use { sink -> source.copyTo(sink) }
                }
                marker.writeText("lock")
            } else {
                marker.writeText("none")
            }
        }
        backupChecked = true
    }

    private fun restoreBackup(context: Context) {
        // Same guard as [apply]: never write while BitChord's live wallpaper
        // is selected or selection cannot be confirmed.
        if (!canWriteStill(context, "restoreBackup")) return
        val marker = backupMarker(context)
        if (!marker.exists()) return
        val manager = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return
        val restored = runCatching {
            when (marker.readText().trim()) {
                "lock" -> {
                    val file = backupFile(context)
                    if (!file.exists()) return@runCatching false
                    if (!canWriteStill(context, "restoreBackup setStream")) return@runCatching false
                    FileInputStream(file).use { stream ->
                        manager.setStream(stream, null, true, WallpaperManager.FLAG_LOCK)
                    }
                    WallpaperLog.add("still write setStream: restore backup")
                    true
                }
                else -> {
                    // No separate lock wallpaper existed: let the lock screen
                    // follow the home wallpaper again.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        if (!canWriteStill(context, "restoreBackup clear")) return@runCatching false
                        manager.clear(WallpaperManager.FLAG_LOCK)
                        WallpaperLog.add("still write clear: restore backup")
                    }
                    true
                }
            }
        }.getOrDefault(false)
        if (restored) {
            marker.delete()
            backupFile(context).delete()
            backupChecked = false
        }
    }

    private fun backupMarker(context: Context): File =
        File(File(context.filesDir, BACKUP_DIR), BACKUP_MARKER)

    private fun backupFile(context: Context): File =
        File(File(context.filesDir, BACKUP_DIR), BACKUP_FILE)

    private const val LYRIC_SIZE_RATIO = 0.045f
    private const val CROSSFADE_STEPS = 4
    private const val CROSSFADE_FRAME_MS = 120L
}

/**
 * Watches whatever is playing and hands cover (and lyric) changes to the
 * lock-screen painter. Keyed on the artwork, so a re-render of the same track is
 * ignored, and cancels cleanly when the switch — or live lyrics — is turned off.
 */
@Composable
fun LiveMediaCoverWallpaperEffect(
    song: Song?,
    lyrics: List<LyricLine>? = null,
    position: PlaybackPosition? = null,
    isPlaying: Boolean = false,
) {
    val context = LocalContext.current
    val enabled by AppSettings.liveMediaCoverEnabled.collectAsStateWithLifecycle()
    val showLyrics by AppSettings.liveCoverLyricsEnabled.collectAsStateWithLifecycle()
    val animated by AppSettings.animatedLiveCoverEnabled.collectAsStateWithLifecycle()
    val lyricsOffset by AppSettings.lyricsOffsetMs.collectAsStateWithLifecycle()

    // The engine is a separate surface; a slow poll is enough to notice it has
    // been picked or replaced, and keeps the static painter from writing a
    // lock-screen bitmap behind a wallpaper that is already live.
    var liveWallpaperActive by remember { mutableStateOf(LiveWallpaperSelection.state(context) == LiveWallpaperSelectionState.SELECTED) }
    LaunchedEffect(Unit) {
        while (true) {
            liveWallpaperActive = LiveWallpaperSelection.state(context) == LiveWallpaperSelectionState.SELECTED
            delay(1_000L)
        }
    }

    LaunchedEffect(song?.videoId, song?.thumbnailUrl, song?.localUri) {
        LiveWallpaperBridge.publishSong(context, song)
    }
    LaunchedEffect(enabled, showLyrics, animated, isPlaying, song?.videoId, lyrics) {
        LiveWallpaperBridge.enabled.value = enabled
        LiveWallpaperBridge.lyrics.value = enabled && showLyrics
        LiveWallpaperBridge.animated.value = enabled && animated && !showLyrics
        LiveWallpaperBridge.lyricsLines.value = if (enabled && showLyrics) lyrics else null
        LiveWallpaperBridge.playing.value = enabled && isPlaying && song != null
        if (!enabled) LiveWallpaperBridge.line.value = null
    }
    LaunchedEffect(lyricsOffset) { LiveWallpaperBridge.offsetMs.value = lyricsOffset }
    // The same playhead the player draws its lyrics from, reported every time it
    // moves. The engine runs its own clock from these readings, so a line lands
    // on its timestamp rather than waiting for the next tick.
    LaunchedEffect(enabled, showLyrics, position) {
        val playhead = position ?: return@LaunchedEffect
        if (!enabled || !showLyrics) return@LaunchedEffect
        snapshotFlow { playhead.positionMs to playhead.sampledAtNanos }
            .distinctUntilChanged()
            .collect { (ms, sampledAt) ->
                LiveWallpaperBridge.publishPlayback(
                    positionMs = ms,
                    sampledAtNanos = sampledAt,
                    playing = LiveWallpaperBridge.playing.value,
                )
            }
    }
    LaunchedEffect(enabled, showLyrics, song?.videoId, lyrics, lyricsOffset) {
        if (!enabled || !showLyrics || song == null) {
            LiveWallpaperBridge.line.value = null
            return@LaunchedEffect
        }
        val current = song
        // One emission per lyric line, not per position tick: the engine keeps
        // its own interpolated playhead and only the words move in composition.
        // Positive offsets delay the words, so they are subtracted from the
        // playhead for both the engine's fallback and the static painter.
        snapshotFlow {
            displayedLiveLine(
                current,
                lyrics,
                (position?.positionMs ?: 0L) - lyricsOffset,
            )
        }
            .distinctUntilChanged()
            .collect { line -> LiveWallpaperBridge.line.value = line }
    }

    LaunchedEffect(
        enabled,
        showLyrics,
        liveWallpaperActive,
        song?.videoId,
        song?.thumbnailUrl,
        song?.localUri,
        lyrics,
        lyricsOffset,
    ) {
        if (!enabled) {
            LiveMediaCoverWallpaper.restore(context)
            return@LaunchedEffect
        }
        val current = song ?: return@LaunchedEffect
        // The live engine owns the wallpaper when it is selected; writing a
        // static lock-screen bitmap underneath it would fight it, and is the
        // one path that could make Android offer a wallpaper prompt again.
        // Animated live cover never uses the still painter at all.
        if (liveWallpaperActive || animated) return@LaunchedEffect
        if (!showLyrics) {
            LiveMediaCoverWallpaper.request(context, current, line = null)
            return@LaunchedEffect
        }
        // One emission per lyric line, not per position tick: the wallpaper is
        // repainted only when the words under the cover actually change.
        snapshotFlow {
            displayedLiveLine(current, lyrics, (position?.positionMs ?: 0L) - lyricsOffset)
        }
            .distinctUntilChanged()
            .collect { line -> LiveMediaCoverWallpaper.request(context, current, line, urgent = true) }
    }
}

/**
 * The line live lyrics puts under the cover. A track with no synced lyrics
 * falls back to its own credits rather than an error; a gap inside a track with
 * lyrics simply omits the line.
 */
internal fun displayedLiveLine(
    song: Song,
    lyrics: List<LyricLine>?,
    positionMs: Long,
): String? {
    val usable = lyrics.orEmpty()
        .filter { it.timeMs >= 0L && it.text.isNotBlank() }
    if (usable.isEmpty()) {
        return song.artist.takeIf { it.isNotBlank() }
            ?.let { "${song.title} \u2014 $it" }
            ?: song.title.takeIf { it.isNotBlank() }
    }
    val current = usable.lastOrNull { it.timeMs <= positionMs && !it.isGap }
    return current?.text?.takeIf { it.isNotBlank() }
}
