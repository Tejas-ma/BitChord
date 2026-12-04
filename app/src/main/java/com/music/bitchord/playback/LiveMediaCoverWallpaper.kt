package com.music.bitchord.playback

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Paints the playing cover onto the lock screen while "Live media cover" is on.
 *
 * Only ever [WallpaperManager.FLAG_LOCK]: the home screen is the listener's own
 * and this feature has no business changing it. Everything is keyed on the
 * artwork and coalesced through a short delay, so a run of rapid skips makes one
 * call at the end rather than one per track, and a track that lands on the same
 * cover as the last one is a no-op.
 *
 * Every failure is swallowed. A vendor that forbids lock-screen wallpapers, a
 * cover that cannot be fetched, or a workspace that has the wallpaper locked
 * must never interrupt playback — the wallpaper is the least important thing
 * on screen.
 */
object LiveMediaCoverWallpaper {

    /** Long enough to absorb a burst of skips, short enough to feel like the track's own. */
    private const val DEBOUNCE_MS = 850L

    /** Cards sit comfortably inside this; a 4K target would only cost memory. */
    private const val MAX_EDGE_PX = 1_600

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null

    /** The last cover actually handed to the OS, so the same art is never written twice. */
    @Volatile
    private var appliedKey: String? = null

    /** A new track arrived: wait for the skips to stop, then paint this one. */
    fun request(context: Context, song: Song) {
        val key = song.thumbnailUrl ?: song.localUri ?: song.videoId
        if (key == appliedKey) return
        pending?.cancel()
        pending = scope.launch {
            delay(DEBOUNCE_MS)
            apply(context.applicationContext, song.thumbnailUrl ?: song.localUri, key)
        }
    }

    /** The switch went off: forget the last cover so turning it back on paints again. */
    fun reset() {
        pending?.cancel()
        pending = null
        appliedKey = null
    }

    private suspend fun apply(context: Context, artwork: String?, key: String) {
        if (artwork.isNullOrBlank()) return
        val manager = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return
        if (!wallpaperAllowed(manager)) return
        val bitmap = renderLockScreen(context, artwork, manager) ?: return
        try {
            manager.setBitmap(bitmap, null, true, WallpaperManager.FLAG_LOCK)
            appliedKey = key
        } catch (_: SecurityException) {
            // The OEM forbids third-party lock-screen wallpapers; nothing to do.
        } catch (_: Exception) {
            // IOException, IllegalArgumentException, a revoked permission — all
            // equally unimportant next to the music that is still playing.
        } finally {
            bitmap.recycle()
        }
    }

    private fun wallpaperAllowed(manager: WallpaperManager): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (runCatching { !manager.isSetWallpaperAllowed }.getOrDefault(false)) return false
        }
        return runCatching { manager.isWallpaperSupported }.getOrDefault(true)
    }

    private suspend fun renderLockScreen(
        context: Context,
        artwork: String,
        manager: WallpaperManager,
    ): Bitmap? {
        val target = lockScreenSize(context, manager) ?: return null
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
        return composeLockScreen(source, target.first, target.second)
    }

    /**
     * The screen's own shape when the platform can say it, clamped to something
     * a phone lock screen can actually use. The manager's "desired" size is the
     * crop the wallpaper picker wants, not necessarily the panel's aspect.
     */
    private fun lockScreenSize(context: Context, manager: WallpaperManager): Pair<Int, Int>? {
        val metrics = context.resources.displayMetrics
        if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) return null
        val ratio = metrics.heightPixels.toFloat() / metrics.widthPixels
        val width = min(metrics.widthPixels, MAX_EDGE_PX)
        val height = (width * ratio).toInt().coerceIn(1, MAX_EDGE_PX * 2)
        return width to height
    }

    /**
     * A square cover on a tall panel: a blurred copy of it fills the edges, and
     * the picture itself sits centred inside a softly rounded frame. Stretching
     * the square to the panel was the alternative, and it made every face on
     * every sleeve look wrong.
     */
    private fun composeLockScreen(source: Bitmap, width: Int, height: Int): Bitmap? = runCatching {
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
        val top = (height - side) / 2f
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
        target
    }.getOrNull()
}

/**
 * Watches whatever is playing and hands cover changes to the lock-screen
 * painter. Keyed on the artwork, so a re-render of the same track is ignored,
 * and cancels cleanly when the switch is turned off.
 */
@Composable
fun LiveMediaCoverWallpaperEffect(song: Song?) {
    val context = LocalContext.current
    val enabled by AppSettings.liveMediaCoverEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(enabled, song?.thumbnailUrl, song?.localUri, song?.videoId) {
        if (!enabled) {
            LiveMediaCoverWallpaper.reset()
            return@LaunchedEffect
        }
        song?.let { LiveMediaCoverWallpaper.request(context, it) }
    }
}
