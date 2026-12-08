package com.music.bitchord.playback

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.text.TextPaint
import android.text.TextUtils
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The live wallpaper that follows playback while "Live media cover" is on.
 *
 * A real [WallpaperService] rather than a stream of lock-screen bitmaps: once
 * the listener has picked it, changing a setting or a track updates this engine
 * in place, and nothing asks them to pick a wallpaper again. It draws the same
 * card the static painter does — a blurred sleeve behind a rounded cover — and
 * then either breathes the cover (Animated live cover) or glides the current
 * lyric line under it (Live lyrics), never both.
 *
 * The engine reads [AppSettings] itself for the three switches, and
 * [LiveWallpaperBridge] for the track, cover, synced lines and play state. Its
 * lyric clock interpolates between the player's reports on the frame it is
 * already drawing, so a line lands on its timestamp rather than its tick, and
 * an artwork change is a crossfade rather than a cut.
 */
class BitChordLiveWallpaperService : WallpaperService() {

    companion object {
        /** At least one engine is visible: the static lock-screen painter stands down. */
        @Volatile
        var isActive = false
            private set

        private const val FRAME_MS = 33L

        /**
         * The step while a line or the cover is fading: 170 ms is only a few
         * frames at 30 Hz, and the fade is the one thing worth the extra.
         */
        private const val FADE_FRAME_MS = 16L
        private const val BREATH_MS = 9_000.0
        private const val DRIFT_MS = 17_000.0
        /** One phrase replacing another: a 170 ms fade with a small upward slide. */
        private const val ARRIVAL_MS = 170.0
        private const val DEPART_MS = 170.0
        private const val TRANSITION_MS = 560.0
        private const val NEUTRAL = 0xFF0B0B0D.toInt()

        /** How close to a line boundary the next repaint is scheduled. */
        private const val MIN_LINE_WAIT_MS = 16L
        private const val MAX_LINE_WAIT_MS = 1_000L

        /**
         * The video path is capped at 30 fps on a monotonic clock. A decoder
         * that hands over more frames than that has the extra ones dropped,
         * not queued: what is drawn is always the newest frame.
         */
        private const val FRAME_NANOS = 33_333_333L

        /** How often the video path re-reads battery saver and thermal state. */
        private const val POWER_CHECK_MS = 15_000L

        /** The same pause rule the in-app canvas player applies. */
        private const val PAUSE_RELEASE_MS = 30_000L
    }

    override fun onCreateEngine(): Engine = CoverEngine()

    private inner class CoverEngine : Engine() {

        private val handler = Handler(Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        private var visible = false
        private var ticking = false
        private var width = 0
        private var height = 0

        /** Only advances while playback does, so a pause freezes the frame. */
        private var clockMs = 0.0
        private var lastFrameNanos = 0L

        /** When the frame loop wants its next frame, in [System.nanoTime] terms. */
        private var nextFrameNanos = 0L

        private var lineText: String? = null
        private var lineStartedMs = 0.0
        private var previousLineText: String? = null
        private var previousLineStartedMs = 0.0

        /** The cover currently on screen, and the one it is fading out. */
        private var shownArtwork: Bitmap? = null
        private var outgoingArtwork: Bitmap? = null
        private var transitionStartedMs = 0.0

        private var washKey: Bitmap? = null
        private var wash: Bitmap? = null
        private var oldWashKey: Bitmap? = null
        private var oldWash: Bitmap? = null

        /** Reduce motion: still covers, instant lyric changes, no drift. */
        @Volatile
        private var reduceMotion = false

        /**
         * The full-bleed video path. When [videoActive], the surface belongs to
         * the renderer's EGL context and no [Canvas] may be locked on it; the
         * static painter resumes the moment it is torn down.
         */
        private var videoRenderer: LiveWallpaperVideoRenderer? = null
        private var videoActive = false
        private var videoUrl: String? = null
        private var videoFrameScheduled = false
        private var lastVideoFrameNanos = 0L
        /** A clip that failed to play is not retried for the same URL. */
        private var videoFailedUrl: String? = null
        /** The lyric strip painted for video mode, cached per line. */
        private var lyricOverlay: Bitmap? = null
        private var lyricOverlayText: String? = null

        /**
         * One player for the engine's whole life, muted and looping.
         *
         * A track change is a `setMediaItem` on this player rather than a new
         * player: spinning one up per song is what made the old lock-screen
         * path stutter, and the decoder pipeline is the expensive part.
         */
        private var videoPlayer: ExoPlayer? = null

        private val lyricBox = RectF()

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val card = RectF()
        private val source = Rect()
        private val rounded = Path()

        private val ticker = object : Runnable {
            override fun run() {
                drawFrame()
                // A lyric-only wallpaper has nothing moving between lines: the
                // loop stops the moment the line has settled and the next line
                // (or a cover change) repaints and restarts it. Animated mode
                // breathes continuously and keeps the loop alive.
                if (visible && LiveWallpaperBridge.playing.value && needsFrames()) {
                    scheduleNextFrame()
                } else {
                    ticking = false
                }
            }
        }

        /**
         * Posts the next frame against a fixed deadline, not from the end of
         * the last draw.
         *
         * `postDelayed(FRAME_MS)` after drawing makes the real period the step
         * plus however long the draw took, so on a busy phone a 170 ms fade
         * gets three or four frames and reads as a stutter. Advancing the
         * deadline by the step instead lets a slow frame be made up for by the
         * next one. The step is halved while something is fading.
         */
        private fun scheduleNextFrame() {
            val stepMs = if (fading()) FADE_FRAME_MS else FRAME_MS
            val now = System.nanoTime()
            // Starting, or so far behind that catching up would burst frames.
            if (nextFrameNanos == 0L || nextFrameNanos < now - 3 * stepMs * 1_000_000L) {
                nextFrameNanos = now
            }
            nextFrameNanos += stepMs * 1_000_000L
            val waitMs = ((nextFrameNanos - now) / 1_000_000L).coerceAtLeast(0L)
            handler.postDelayed(ticker, waitMs)
        }

        private val repaint = object : Runnable {
            override fun run() {
                if (!ticking) drawFrame()
                scheduleNextLine()
            }
        }

        /**
         * The next moment the words change, rather than a frame rate.
         *
         * A lyric-only wallpaper draws a still cover between lines, so the
         * only thing it is waiting for is the next timestamp. The engine's own
         * playhead is interpolated, so scheduling straight to that boundary is
         * how a line lands on its timestamp with no loop running in between.
         * Nothing to schedule when the track has no synced lines (the fallback
         * credits never change) or playback is not running.
         */
        private fun scheduleNextLine() {
            handler.removeCallbacks(lineDue)
            if (!visible || !LiveWallpaperBridge.lyrics.value || !LiveWallpaperBridge.playing.value) return
            val now = LiveWallpaperBridge.interpolatedPositionMs()
            val next = LiveWallpaperBridge.lyricsLines.value
                .orEmpty()
                .filter { it.text.isNotBlank() && it.timeMs > now }
                .minOfOrNull { it.timeMs } ?: return
            handler.postDelayed(
                lineDue,
                (next - now).coerceIn(MIN_LINE_WAIT_MS, MAX_LINE_WAIT_MS),
            )
        }

        private val lineDue = object : Runnable {
            override fun run() {
                if (visible) {
                    // Only a line that actually changes is worth a frame: the
                    // poll above can land early, and a repeated phrase should
                    // not repaint the cover.
                    val due = LiveWallpaperBridge.lineAt()?.takeIf { it.isNotBlank() }
                    if (!ticking && due != lineText) drawFrame()
                    scheduleNextLine()
                }
            }
        }

        init {
            scope.launch {
                LiveWallpaperBridge.playing.collect { playing ->
                    if (playing && visible) {
                        start()
                        scheduleNextLine()
                    } else {
                        handler.removeCallbacks(lineDue)
                        stop(drawStill = true)
                        handler.removeCallbacks(pauseRelease)
                        if (videoActive) handler.postDelayed(pauseRelease, PAUSE_RELEASE_MS)
                    }
                    if (playing) handler.removeCallbacks(pauseRelease)
                    handler.post { syncVideo() }
                }
            }
            // A new clip, or none: the only thing that decides whether the
            // wallpaper is video. Resolving happens in the player effect; a
            // song with no animated source simply keeps this null.
            scope.launch {
                LiveWallpaperBridge.canvasUrl.collect { url ->
                    videoFailedUrl = null
                    if (url == null) videoUrl = null
                    handler.post { syncVideo() }
                }
            }
            // Read the switches here rather than trusting the activity to be
            // composed: the wallpaper is often on screen with the app behind a
            // lock, and a toggle there must reach this engine immediately.
            scope.launch {
                combine(
                    AppSettings.liveMediaCoverEnabled,
                    AppSettings.animatedLiveCoverEnabled,
                    AppSettings.liveCoverLyricsEnabled,
                ) { live, animated, lyrics -> Triple(live, animated, lyrics) }
                    .collect { (live, animated, lyrics) ->
                        LiveWallpaperBridge.enabled.value = live
                        LiveWallpaperBridge.animated.value = live && animated && !lyrics
                        LiveWallpaperBridge.lyrics.value = live && lyrics
                        LiveWallpaperBridge.offsetMs.value = AppSettings.lyricsOffsetMs.value
                        if (!live) {
                            LiveWallpaperBridge.playing.value = false
                            LiveWallpaperBridge.line.value = null
                            // The static painter's backup is the one that can be
                            // put back without a prompt; a live engine that was
                            // never replaced has nothing to restore on its own.
                            LiveMediaCoverWallpaper.restore(applicationContext)
                        }
                        handler.post(repaint)
                        handler.post { syncVideo() }
                    }
            }
            scope.launch {
                AppSettings.lyricsOffsetMs.collect { offset ->
                    LiveWallpaperBridge.offsetMs.value = offset
                    handler.post(repaint)
                }
            }
            scope.launch {
                AppSettings.reduceAnimation.collect { reduce ->
                    reduceMotion = reduce
                    handler.post { syncVideo() }
                    handler.post(repaint)
                }
            }
            // Cover, line and playhead changes while paused still land, one
            // frame each rather than a running animation.
            scope.launch {
                combine(
                    LiveWallpaperBridge.enabled,
                    LiveWallpaperBridge.animated,
                    LiveWallpaperBridge.lyrics,
                    LiveWallpaperBridge.line,
                    LiveWallpaperBridge.artwork,
                ) { _, _, _, _, _ -> Unit }.collect { handler.post(repaint) }
            }
            // Deliberately not repainting on [LiveWallpaperBridge.sampledAtNanos]:
            // the player now reports the playhead every 50 ms, and a frame per
            // report would be a redraw loop of its own while a stopped lyric-only
            // wallpaper sits on a still cover. A seek that changes the line
            // re-emits [LiveWallpaperBridge.line], which is what repaints.
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            isActive = visible
            if (visible) {
                start()
                scheduleNextLine()
                syncVideo()
            } else {
                handler.removeCallbacks(lineDue)
                // Hidden is the one case that must stop immediately: no video
                // decoder and no frame loop while the wallpaper is not shown.
                exitVideo(drawStill = false)
                stop(drawStill = false)
            }
        }

        override fun onSurfaceCreated(holder: android.view.SurfaceHolder) {
            super.onSurfaceCreated(holder)
            syncVideo()
            if (!videoActive) drawFrame()
        }

        override fun onSurfaceChanged(
            holder: android.view.SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            this.width = width
            this.height = height
            washKey = null
            oldWashKey = null
            // A GL surface does not survive the panel resizing: drop it and
            // let the new size decide afresh.
            if (videoActive) exitVideo(drawStill = false)
            syncVideo()
            if (!videoActive) drawFrame()
        }

        override fun onSurfaceDestroyed(holder: android.view.SurfaceHolder) {
            exitVideo(drawStill = false)
            stop(drawStill = false)
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            scope.cancel()
            handler.removeCallbacks(ticker)
            handler.removeCallbacks(repaint)
            handler.removeCallbacks(lineDue)
            handler.removeCallbacks(pauseRelease)
            exitVideo(drawStill = false)
            videoPlayer?.release()
            videoPlayer = null
            // Left to the collector: the GL renderer may still be uploading it.
            lyricOverlay = null
            isActive = false
            super.onDestroy()
        }

        private fun start() {
            // GL owns the surface while video is on; the software ticker has
            // nothing to draw and must not lock a canvas.
            if (videoActive) return
            if (ticking || !visible) return
            ticking = true
            lastFrameNanos = System.nanoTime()
            nextFrameNanos = 0L
            handler.post(ticker)
        }

        private fun stop(drawStill: Boolean) {
            handler.removeCallbacks(ticker)
            ticking = false
            if (drawStill) drawFrame()
        }

        /**
         * Picks the surface's owner: the GL video path, or the static painter.
         *
         * Video is on only while every switch agrees — live media cover, the
         * animated sub-option, something to play, and no power or motion
         * restriction. Anything else means the still cover stays exactly where
         * it is, including the gap before a track's clip has been found.
         */
        private fun syncVideo() {
            val url = LiveWallpaperBridge.canvasUrl.value
            val want = visible && width > 0 && height > 0 &&
                LiveWallpaperBridge.enabled.value &&
                LiveWallpaperBridge.animated.value &&
                !reduceMotion &&
                withinPowerLimits()
            if (!want || url == null || url == videoFailedUrl) {
                exitVideo(drawStill = visible)
                return
            }
            enterVideo(url)
        }

        private fun enterVideo(url: String) {
            if (videoActive) {
                if (url != videoUrl) playVideo(url)
                videoPlayer?.playWhenReady = LiveWallpaperBridge.playing.value
                handler.removeCallbacks(powerCheck)
                handler.postDelayed(powerCheck, POWER_CHECK_MS)
                return
            }
            ensureVideoPlayer()
            val renderer = LiveWallpaperVideoRenderer(
                onSurfaceReady = { surface -> videoPlayer?.setVideoSurface(surface) },
                onFrameAvailable = { requestVideoFrame() },
            )
            if (!renderer.start(surfaceHolder, width, height)) {
                // A device whose GL will not start keeps the still painter
                // rather than a black panel.
                renderer.release()
                return
            }
            // The still painter hands the surface over: no ticker, no lyric
            // boundary wake-up, and it may not lock a canvas from here on.
            handler.removeCallbacks(ticker)
            handler.removeCallbacks(lineDue)
            ticking = false
            renderer.setPoster(LiveWallpaperBridge.artwork.value?.let { washOf(it, outgoing = false) })
            videoRenderer = renderer
            videoActive = true
            lastVideoFrameNanos = 0L
            playVideo(url)
            handler.removeCallbacks(powerCheck)
            handler.postDelayed(powerCheck, POWER_CHECK_MS)
        }

        /**
         * Tears the GL surface down and hands the surface back to the static
         * painter. Safe to call when video is not running.
         */
        private fun exitVideo(drawStill: Boolean) {
            handler.removeCallbacks(pauseRelease)
            if (!videoActive) return
            videoActive = false
            handler.removeCallbacks(videoFrameTick)
            handler.removeCallbacks(powerCheck)
            videoFrameScheduled = false
            videoUrl = null
            lastVideoFrameNanos = 0L
            videoPlayer?.let { player ->
                player.playWhenReady = false
                player.clearVideoSurface()
            }
            videoRenderer?.release()
            videoRenderer = null
            // Left to the collector: the renderer may still be uploading this
            // strip, and a recycled bitmap fails the upload rather than the
            // lyric quietly disappearing.
            lyricOverlay = null
            lyricOverlayText = null
            if (drawStill) drawFrame()
        }

        private fun ensureVideoPlayer() {
            val existing = videoPlayer
            if (existing != null) return
            val player = ExoPlayer.Builder(this@BitChordLiveWallpaperService).build()
            player.volume = 0f
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.playWhenReady = false
            // The clip is the picture; its audio always belongs to the player.
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
            player.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    videoRenderer?.setVideoSize(videoSize.width, videoSize.height)
                }

                override fun onPlayerError(error: PlaybackException) {
                    val failed = videoUrl ?: return
                    // One bad clip must not leave a dead GL surface on screen:
                    // fall back to the still cover and do not retry it.
                    videoFailedUrl = failed
                    exitVideo(drawStill = visible)
                }
            })
            videoPlayer = player
        }

        private fun playVideo(url: String) {
            val player = videoPlayer ?: return
            videoUrl = url
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare()
            player.playWhenReady = LiveWallpaperBridge.playing.value
        }

        /**
         * A decoder frame has landed. Rendering is throttled here rather than
         * at the source, so a 60 fps clip still costs at most 30 draws a
         * second and always shows the newest frame.
         */
        private fun requestVideoFrame() {
            if (!videoActive || videoFrameScheduled) return
            videoFrameScheduled = true
            handler.post(videoFrameTick)
        }

        private val videoFrameTick = object : Runnable {
            override fun run() {
                videoFrameScheduled = false
                if (!videoActive) return
                val now = System.nanoTime()
                val wait = lastVideoFrameNanos + FRAME_NANOS - now
                if (wait > 0L) {
                    videoFrameScheduled = true
                    handler.postDelayed(this, wait / 1_000_000L + 1L)
                    return
                }
                lastVideoFrameNanos = now
                videoRenderer?.draw(videoOverlay())
            }
        }

        /** Re-checks power and thermal state while the video path is running. */
        private val powerCheck = object : Runnable {
            override fun run() {
                if (!visible) return
                syncVideo()
            }
        }

        /**
         * A player left paused is a decoder kept open for nothing: after half a
         * minute the video is torn down and the still cover takes its place.
         */
        private val pauseRelease = object : Runnable {
            override fun run() {
                if (!visible || LiveWallpaperBridge.playing.value) return
                exitVideo(drawStill = true)
            }
        }

        private fun withinPowerLimits(): Boolean {
            val power = getSystemService(POWER_SERVICE) as? PowerManager ?: return true
            if (power.isPowerSaveMode) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            ) {
                return false
            }
            return true
        }

        /** The lyric strip for video mode, or null when live lyrics is off. */
        private fun videoOverlay(): Bitmap? {
            if (!LiveWallpaperBridge.lyrics.value) return null
            val text = LiveWallpaperBridge.lineAt()?.takeIf { it.isNotBlank() } ?: return null
            if (text == lyricOverlayText) return lyricOverlay
            lyricOverlay = runCatching { lyricStrip(text) }.getOrNull()
            lyricOverlayText = if (lyricOverlay != null) text else null
            return lyricOverlay
        }

        /**
         * The same words the software path draws, painted into a bitmap the
         * renderer composites over the video. Full-bleed video has no 1:1
         * cover, so this strip is the only thing on top of it.
         */
        private fun lyricStrip(text: String): Bitmap {
            val stripWidth = (width * 0.86f).toInt().coerceAtLeast(1)
            val stripHeight = (width * 0.085f).toInt().coerceAtLeast(44)
            val bitmap = Bitmap.createBitmap(stripWidth, stripHeight, Bitmap.Config.ARGB_8888)
            val target = Canvas(bitmap)
            val radius = stripHeight * 0.42f
            val box = RectF(0f, 0f, stripWidth.toFloat(), stripHeight.toFloat())
            paint.style = Paint.Style.FILL
            paint.color = 0x7A101014
            target.drawRoundRect(box, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f
            paint.color = 0x2EFFFFFF
            target.drawRoundRect(box, radius, radius, paint)
            paint.style = Paint.Style.FILL

            val glyphSize = stripHeight * 0.38f
            textPaint.textSize = glyphSize
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = Color.argb(190, 255, 255, 255)
            textPaint.clearShadowLayer()
            target.drawText(
                "\u266A",
                stripHeight * 0.26f,
                stripHeight / 2f + glyphSize * 0.36f,
                textPaint,
            )
            textPaint.textAlign = Paint.Align.RIGHT
            target.drawText(
                "\u203A",
                stripWidth - stripHeight * 0.24f,
                stripHeight / 2f + glyphSize * 0.36f,
                textPaint,
            )

            val size = stripHeight * 0.44f
            textPaint.textSize = size
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.setShadowLayer(size * 0.14f, 0f, size * 0.05f, 0x99000000.toInt())
            val fitted = TextUtils.ellipsize(
                text,
                textPaint,
                stripWidth - stripHeight * 1.7f,
                TextUtils.TruncateAt.END,
            ).toString()
            target.drawText(fitted, stripWidth / 2f, stripHeight / 2f + size * 0.36f, textPaint)
            return bitmap
        }

        private fun drawFrame() {
            if (videoActive) return
            var canvas: Canvas? = null
            try {
                canvas = surfaceHolder.lockCanvas() ?: return
                advanceClock()
                draw(canvas)
            } catch (_: Exception) {
                // A surface torn down between the check and the lock, a vendor
                // canvas that refuses a bitmap: the wallpaper is the least
                // important thing on screen and playback must play on.
            } finally {
                if (canvas != null) {
                    runCatching { surfaceHolder.unlockCanvasAndPost(canvas) }
                }
            }
            // A one-off repaint (a new line, a new cover) that landed while the
            // loop was stopped has to hand the loop back to itself if what it
            // drew is still moving.
            if (!ticking && visible && LiveWallpaperBridge.playing.value && needsFrames()) start()
        }

        /**
         * Whether anything on screen is still moving, so the frame loop can
         * stop when it is not.
         *
         * Animated mode breathes and drifts for as long as playback runs. A
         * lyric-only wallpaper is a still cover most of the time: only the
         * arriving and departing lines move, and the 170 ms they take is all
         * the frames it needs. Reduce motion needs none at all.
         */
        private fun needsFrames(): Boolean {
            if (reduceMotion) return false
            if (LiveWallpaperBridge.animated.value) return true
            return fading()
        }

        /** Whether a line or the cover is mid-fade, which needs the finer step. */
        private fun fading(): Boolean {
            if (reduceMotion) return false
            val coverFading = outgoingArtwork != null &&
                clockMs - transitionStartedMs < TRANSITION_MS
            val lineArriving = clockMs - lineStartedMs < ARRIVAL_MS
            val lineLeaving = previousLineText != null &&
                clockMs - previousLineStartedMs < DEPART_MS
            return coverFading || lineArriving || lineLeaving
        }

        /**
         * Advances for the frame just drawn.
         *
         * The clock only runs while playback does, so a pause freezes the
         * frame. A one-off repaint that arrives mid-fade — a new lyric line, a
         * new cover — is drawn while the loop is stopped, and it still has to
         * move the clock: otherwise the fade it landed in is stuck at whatever
         * fraction it had reached when the loop stopped.
         */
        private fun advanceClock() {
            val now = System.nanoTime()
            val elapsed = if (lastFrameNanos == 0L) 0.0 else (now - lastFrameNanos) / 1_000_000.0
            lastFrameNanos = now
            if (!ticking && !fading()) return
            clockMs += elapsed
        }

        private fun draw(canvas: Canvas) {
            if (width <= 0 || height <= 0) return
            val sleeve = LiveWallpaperBridge.artwork.value
            if (!LiveWallpaperBridge.enabled.value || sleeve == null || sleeve.isRecycled) {
                canvas.drawColor(NEUTRAL)
                return
            }
            beginTransitionIfNeeded(sleeve)

            val transition = transitionState()
            val oldArtwork = transition?.first
            val oldAlpha = transition?.second ?: 0f

            drawBackdrop(canvas, sleeve, oldArtwork, oldAlpha)

            val animated = LiveWallpaperBridge.animated.value &&
                !LiveWallpaperBridge.lyrics.value &&
                !reduceMotion
            val breath = if (animated) {
                ((1.0 - cos(clockMs / BREATH_MS * 2.0 * PI)) / 2.0).toFloat()
            } else {
                0.35f
            }
            val drift = if (animated) {
                (sin(clockMs / DRIFT_MS * 2.0 * PI) * 0.018).toFloat()
            } else {
                0f
            }
            // The playhead is interpolated on this frame, from the last report
            // plus the monotonic time since it was taken. Seeking or skipping
            // changes that reading at once; the offset is already folded in.
            val line = LiveWallpaperBridge.lyrics.value
                .let { if (it) LiveWallpaperBridge.lineAt() else null }
                ?.takeIf { it.isNotBlank() }
            val showLine = line != null

            val side = min(width, height) * if (showLine) 0.72f else 0.78f
            val settledSide = side * (if (animated) 1f + 0.028f * breath else 1f)
            val centerX = width / 2f + width * drift
            val blockShift = if (showLine) side * 0.06f else 0f
            val centerY = height * 0.46f - blockShift + height * drift * 0.5f
            val left = centerX - settledSide / 2f
            val top = centerY - settledSide / 2f
            card.set(left, top, left + settledSide, top + settledSide)

            // A slow Ken Burns crop inside the card: the sleeve drifts rather
            // than sitting as a printed square.
            val zoom = 1.04f + 0.03f * breath
            sourceRect(sleeve, zoom, drift, source)

            val radius = settledSide * 0.055f
            rounded.reset()
            rounded.addRoundRect(card, radius, radius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(rounded)
            canvas.drawBitmap(sleeve, source, card, paint)
            if (oldArtwork != null && oldAlpha > 0f) {
                paint.alpha = (oldAlpha * 255f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(oldArtwork, null, card, paint)
                paint.alpha = 255
            }
            canvas.restore()

            // A hairline edge keeps a pale sleeve separate from a pale wash.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = 0x33FFFFFF
            canvas.drawRoundRect(card, radius, radius, paint)
            paint.style = Paint.Style.FILL

            if (showLine) drawLyricsBox(canvas, line, card, side)
        }

        private fun beginTransitionIfNeeded(sleeve: Bitmap) {
            if (sleeve === shownArtwork) return
            // A paused engine draws one frame and stops, so it has no clock to
            // run a fade on: show the new cover outright rather than leaving
            // the old one on top of it.
            outgoingArtwork = shownArtwork?.takeIf {
                LiveWallpaperBridge.playing.value && !it.isRecycled && it !== sleeve
            }
            shownArtwork = sleeve
            transitionStartedMs = clockMs
            oldWashKey = null
        }

        /** The outgoing cover and its opacity, or null once the fade is done. */
        private fun transitionState(): Pair<Bitmap, Float>? {
            val old = outgoingArtwork ?: return null
            val progress = ((clockMs - transitionStartedMs) / TRANSITION_MS).coerceIn(0.0, 1.0)
            if (progress >= 1.0) {
                outgoingArtwork = null
                return null
            }
            val eased = 1.0 - (1.0 - progress) * (1.0 - progress) * (1.0 - progress)
            return old to (1f - eased.toFloat())
        }

        private fun sourceRect(sleeve: Bitmap, zoom: Float, drift: Float, into: Rect) {
            val cropW = (sleeve.width / zoom).toInt().coerceAtLeast(1)
            val cropH = (sleeve.height / zoom).toInt().coerceAtLeast(1)
            val cropLeft = ((sleeve.width - cropW) / 2 + cropW * drift * 0.6f).toInt()
                .coerceIn(0, sleeve.width - cropW)
            val cropTop = ((sleeve.height - cropH) / 2 + cropH * drift * 0.3f).toInt()
                .coerceIn(0, sleeve.height - cropH)
            into.set(cropLeft, cropTop, cropLeft + cropW, cropTop + cropH)
        }

        private fun drawBackdrop(
            canvas: Canvas,
            sleeve: Bitmap,
            oldArtwork: Bitmap?,
            oldAlpha: Float,
        ) {
            val wash = washOf(sleeve, outgoing = false) ?: return
            canvas.drawBitmap(wash, null, Rect(0, 0, width, height), paint)
            if (oldArtwork != null && oldAlpha > 0f) {
                washOf(oldArtwork, outgoing = true)?.let { old ->
                    paint.alpha = (oldAlpha * 255f).toInt().coerceIn(0, 255)
                    canvas.drawBitmap(old, null, Rect(0, 0, width, height), paint)
                    paint.alpha = 255
                }
            }
            canvas.drawColor(0x66000000)
        }

        /** A tiny copy scaled back up is a soft, cheap blur; cached per artwork. */
        private fun washOf(bitmap: Bitmap, outgoing: Boolean): Bitmap? {
            if (outgoing) {
                if (oldWashKey !== bitmap) {
                    oldWashKey = bitmap
                    oldWash = runCatching { Bitmap.createScaledBitmap(bitmap, 24, 24, true) }.getOrNull()
                }
                return oldWash
            }
            if (washKey !== bitmap) {
                washKey = bitmap
                wash = runCatching { Bitmap.createScaledBitmap(bitmap, 24, 24, true) }.getOrNull()
            }
            return wash
        }

        /**
         * The dedicated lyric strip directly below the 1:1 cover.
         *
         * The cover itself never moves or re-renders when a line changes: this
         * box is its own small surface, laid out under the card and clipped so
         * the arriving and departing lines crossfade inside it. It matches the
         * player's strip — `♪`, the active line, `›` — and is simply absent
         * when the track has no line for this moment (a gap, or no synced
         * lyrics at all).
         */
        private fun drawLyricsBox(canvas: Canvas, line: String, card: RectF, side: Float) {
            val height = (side * 0.105f).coerceAtLeast(28f)
            val inset = side * 0.10f
            val top = card.bottom + side * 0.055f
            lyricBox.set(card.left + inset, top, card.right - inset, top + height)
            val radius = height * 0.42f
            paint.style = Paint.Style.FILL
            paint.color = 0x59101014
            canvas.drawRoundRect(lyricBox, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f
            paint.color = 0x2EFFFFFF
            canvas.drawRoundRect(lyricBox, radius, radius, paint)
            paint.style = Paint.Style.FILL

            // Everything animated stays inside this clip, so a lyric arrival can
            // never repaint or flash the cover or the wallpaper behind it.
            canvas.save()
            canvas.clipRect(lyricBox)
            drawLine(
                canvas = canvas,
                text = line,
                centerX = lyricBox.centerX(),
                gapTop = lyricBox.top + height * 0.22f,
                size = height * 0.44f,
            )
            canvas.restore()

            val glyphSize = height * 0.38f
            textPaint.textSize = glyphSize
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = Color.argb(190, 255, 255, 255)
            textPaint.clearShadowLayer()
            canvas.drawText("\u266A", lyricBox.left + height * 0.26f, lyricBox.centerY() + glyphSize * 0.36f, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("\u203A", lyricBox.right - height * 0.24f, lyricBox.centerY() + glyphSize * 0.36f, textPaint)
        }

        /**
         * The active line, arriving through a fade, a small rise and a settle,
         * then drifting slowly across the canvas. The line it replaces leaves
         * upward at the same time, so a change reads as one phrase replacing
         * another rather than a redraw. It is ellipsised on one line, so a long
         * lyric never changes the card's position.
         *
         * With Reduce motion on the line changes immediately and does not drift;
         * the box is still there, it simply holds still.
         */
        private fun drawLine(canvas: Canvas, text: String, centerX: Float, gapTop: Float, size: Float) {
            if (text != lineText) {
                previousLineText = if (reduceMotion) null else lineText
                previousLineStartedMs = clockMs
                lineText = text
                lineStartedMs = clockMs
            }
            previousLineText?.takeIf { LiveWallpaperBridge.playing.value && !reduceMotion }?.let { old ->
                val age = (clockMs - previousLineStartedMs).coerceIn(0.0, DEPART_MS)
                val progress = (age / DEPART_MS).toFloat()
                if (progress < 1f) {
                    drawOneLine(
                        canvas = canvas,
                        text = old,
                        centerX = centerX,
                        baseline = gapTop + size - size * 0.45f * progress,
                        size = size,
                        alpha = 1f - progress,
                        scale = 1f - 0.02f * progress,
                    )
                }
            }

            val age = (clockMs - lineStartedMs).coerceIn(0.0, ARRIVAL_MS)
            val progress = if (reduceMotion) 1f else (age / ARRIVAL_MS).toFloat()
            val eased = 1f - (1f - progress) * (1f - progress) * (1f - progress)
            // A slow lateral float keeps the words alive on a long line without
            // making them hard to read; the rise is the arrival, not a loop.
            val glide = if (reduceMotion) 0f else (sin(clockMs / 11_000.0 * 2.0 * PI) * width * 0.012).toFloat()
            val float = if (reduceMotion) 0f else (sin(clockMs / 7_000.0 * 2.0 * PI) * size * 0.06).toFloat()
            drawOneLine(
                canvas = canvas,
                text = text,
                centerX = centerX + glide,
                baseline = gapTop + size + float + (1f - eased) * size * 0.35f,
                size = size,
                alpha = 0.25f + 0.75f * eased,
                scale = 0.96f + 0.04f * eased,
            )
        }

        private fun drawOneLine(
            canvas: Canvas,
            text: String,
            centerX: Float,
            baseline: Float,
            size: Float,
            alpha: Float,
            scale: Float,
        ) {
            textPaint.color = Color.argb(
                (242 * alpha).toInt().coerceIn(0, 255),
                255,
                255,
                255,
            )
            textPaint.textSize = size.coerceAtLeast(14f)
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.setShadowLayer(size * 0.14f, 0f, size * 0.05f, 0x99000000.toInt())

            val maxWidth = width * 0.86f
            val fitted = TextUtils.ellipsize(
                text,
                textPaint,
                maxWidth,
                TextUtils.TruncateAt.END,
            ).toString()
            canvas.save()
            canvas.scale(scale, scale, centerX, baseline)
            canvas.drawText(fitted, centerX, baseline, textPaint)
            canvas.restore()
        }
    }
}
