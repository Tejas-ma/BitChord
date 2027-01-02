package com.music.bitchord.playback

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.DebugLog
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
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
        /**
         * At least one engine is visible on screen. This is deliberately
         * separate from whether the wallpaper is selected: a hidden engine
         * must never make the still-image painter think the live wallpaper is
         * gone. Writers use [LiveWallpaperSelection.state].
         */
        @Volatile
        var isVisible = false
            private set

        /** Deprecated visibility alias kept for older call sites; never use for write guards. */
        @Volatile
        var isActive = false
            private set

        private var visibleEngineCount = 0

        @Synchronized
        private fun setEngineVisible(visible: Boolean) {
            visibleEngineCount = (visibleEngineCount + if (visible) 1 else -1).coerceAtLeast(0)
            isVisible = visibleEngineCount > 0
            isActive = isVisible
        }

        /** Animated mode breathes at 30 fps; a fade runs on every refresh. */
        private const val FRAME_MS = 33L
        private const val BREATH_FRAME_NANOS = 33_000_000L

        /**
         * A report this far from where the engine's own clock says the track
         * should be is a seek, a track change or a resume, not jitter: the
         * scheduled line and the frame on screen are both stale.
         */
        private const val SEEK_DRIFT_MS = 150L

        /** Lines kept ellipsised: a track's worth, so a fade always hits one. */
        private const val MAX_CACHED_LINES = 48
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
        private const val GL_RETRY_MS = 2_000L
        private const val FRAME_NANOS = 33_333_333L

        /** How often the video path re-reads battery saver and thermal state. */
        private const val POWER_CHECK_MS = 15_000L

        /** The same pause rule the in-app canvas player applies. */
        private const val PAUSE_RELEASE_MS = 30_000L

        private const val DEG_TO_RAD = (PI / 180.0).toFloat()

        /** The tag the engine's own lines are filed under in the canvas log. */
        private const val LOG_TAG = "LiveWallpaper"
    }

    override fun onCreateEngine(): Engine = CoverEngine()

    /** A playhead reading, with everything needed to compare it with the last. */
    private data class PlayheadSample(
        val ms: Long,
        val at: Long,
        val playing: Boolean,
        val speed: Float,
    )

    /** A cached line, keyed by its text and the box it was fitted into. */
    private data class LineLayoutKey(val text: String, val size: Int, val width: Int)

    private inner class CoverEngine : Engine() {

        private val handler = Handler(Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        private var visible = false
        private var engineVisible = false
        private var ticking = false
        private var width = 0
        private var height = 0

        /** Only advances while playback does, so a pause freezes the frame. */
        private var clockMs = 0.0
        private var lastFrameNanos = 0L

        /**
         * When the current line began arriving, on the wall clock.
         *
         * Measured from [System.nanoTime] rather than from [clockMs], which
         * only runs while the frame loop does: a one-off repaint that landed
         * mid-fade used to draw the line at zero progress and leave it there,
         * so the first frame of every line was its faintest.
         */
        private var lineText: String? = null
        private var lineStartedNanos = 0L
        private var previousLineText: String? = null
        private var previousLineStartedNanos = 0L

        /** The last playhead report, so the next one can be compared with it. */
        private var lastSample: PlayheadSample? = null

        /** The still card as one bitmap, rebuilt only when its inputs change. */
        private var stillBitmap: Bitmap? = null
        private var stillSleeve: Bitmap? = null
        private var stillShowLine = false
        private var stillWidth = 0
        private var stillHeight = 0

        /** The ellipsised form of each line, which only changes with its box. */
        private val lineLayouts = HashMap<LineLayoutKey, String>()
        private val boldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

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
        private var transitioningUrl: String? = null
        private var crossfadeUntilNanos = 0L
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
        /** Surface currently owned by the single GL renderer. */
        private var surfaceReady = false
        private var glRetryScheduled = false
        private val glRetry = Runnable {
            glRetryScheduled = false
            if (visible) syncVideo()
        }

        /** When the current clip was asked to play, for the first-frame line. */
        private var videoAskedNanos = 0L

        /** The offscreen bitmap the software painter draws into while GL owns the surface. */
        private var frameBitmap: Bitmap? = null
        private var frameCanvas: Canvas? = null
        private var frameWidth = 0
        private var frameHeight = 0

        /** GL/Canvas recovery and player retry rules. */
        private val playbackGuard = WallpaperPlaybackGuard()

        /** True once the settings collector has delivered the saved values. */
        private var settingsReady = false

        /** The last frame GL was drawn, so all paths share one 30 fps limit. */
        private var lastGlDrawNanos = 0L

        /** Gravity sensor state for the card's subtle tilt; sensors run only while needed. */
        private var sensorManager: SensorManager? = null
        private var gravitySensor: Sensor? = null
        private var sensorsRegistered = false
        private var gravityX = 0f
        private var gravityY = 0f
        private var gravityZ = 0f

        private val gravityListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val gx = (event.values[0] / 9.81f).coerceIn(-1f, 1f)
                val gy = (event.values[1] / 9.81f).coerceIn(-1f, 1f)
                val gz = (event.values[2] / 9.81f).coerceIn(-1f, 1f)
                gravityX += (gx - gravityX) * 0.12f
                gravityY += (gy - gravityY) * 0.12f
                gravityZ += (gz - gravityZ) * 0.12f
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        private val lyricBox = RectF()

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val card = RectF()
        private val source = Rect()
        private val rounded = Path()

        private val choreographer: Choreographer by lazy { Choreographer.getInstance() }

        /** True while a vsync callback is queued, so it is never queued twice. */
        private var frameScheduled = false

        /** The vsync the last frame was drawn on, for the 30 fps breathing cap. */
        private var lastFrameVsyncNanos = 0L

        /**
         * The frame loop runs on the display's own vsync.
         *
         * `postDelayed(FRAME_MS)` could only land between refreshes, and its
         * drift was added to whatever the draw cost: a 170 ms fade came out as
         * three or four uneven steps. A [Choreographer] callback is the panel's
         * heartbeat, so a fade is drawn on every refresh for as long as it
         * lasts. Breathing does not need that and is still capped at 30 fps,
         * measured against the vsync time rather than the end of the last draw.
         * The loop stops itself the moment nothing is moving; the next line
         * boundary, playhead jump or repaint starts it again.
         */
        private val frameTick = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                frameScheduled = false
                if (!visible) {
                    ticking = false
                    return
                }
                val midFade = fading()
                // Every live frame, GL or Canvas, stays at or below 30 fps.
                if (!midFade && frameTimeNanos - lastFrameVsyncNanos < BREATH_FRAME_NANOS) {
                    scheduleFrame()
                    return
                }
                lastFrameVsyncNanos = frameTimeNanos
                drawFrame()
                // The depth card sways while playing; a lyric-only wallpaper
                // stops between lines. Either way the last moving mode stops
                // the loop as soon as it has settled.
                if (visible && LiveWallpaperBridge.playing.value && needsFrames()) {
                    scheduleFrame()
                } else {
                    ticking = false
                }
            }
        }

        private fun scheduleFrame() {
            if (frameScheduled) return
            frameScheduled = true
            choreographer.postFrameCallback(frameTick)
        }

        private fun stopFrames() {
            frameScheduled = false
            lastFrameVsyncNanos = 0L
            choreographer.removeFrameCallback(frameTick)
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
            // A line is shown [LiveWallpaperBridge.LINE_LEAD_MS] before its own
            // timestamp, so the boundary to wake up for is that much earlier
            // too — including the offset, which is already folded into [now].
            val lead = LiveWallpaperBridge.LINE_LEAD_MS
            val next = LiveWallpaperBridge.lyricsLines.value
                .orEmpty()
                .filter { it.text.isNotBlank() && it.timeMs > now + lead }
                .minOfOrNull { it.timeMs } ?: return
            handler.postDelayed(
                lineDue,
                (next - lead - now).coerceIn(MIN_LINE_WAIT_MS, MAX_LINE_WAIT_MS),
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
                    WallpaperLog.add("clip ${if (url == null) "none" else wallpaperScheme(url)}")
                    playbackGuard.onUrlChanged(url)
                    videoFailedUrl = null
                    if (url == null) videoUrl = null
                    handler.post { syncVideo() }
                }
            }
            // A new track or a fresh screen-on resyncs the clip, the player
            // and the renderer instead of waiting for a setting to change.
            scope.launch {
                LiveWallpaperBridge.song.collect { song ->
                    WallpaperLog.add("song ${song?.videoId ?: "none"} ${song?.title ?: ""}")
                    handler.post {
                        if (visible) {
                            requestCanvasIfMissing()
                            syncVideo()
                            updateSensors()
                        }
                    }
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
                        settingsReady = true
                        LiveWallpaperBridge.enabled.value = live
                        LiveWallpaperBridge.animated.value = live && animated && !lyrics
                        LiveWallpaperBridge.lyrics.value = live && lyrics
                        LiveWallpaperBridge.offsetMs.value = AppSettings.lyricsOffsetMs.value
                        if (!live || !animated || lyrics) {
                            LiveWallpaperBridge.coverStatus.value = if (live && lyrics) {
                                LiveCoverStatus.LYRICS
                            } else {
                                LiveCoverStatus.OFF
                            }
                        }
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
            // Deliberately not repainting on every [LiveWallpaperBridge.sampledAtNanos]:
            // the player reports the playhead every 50 ms, and a frame per
            // report would be a redraw loop of its own while a stopped
            // lyric-only wallpaper sits on a still cover. Only a reading that
            // disagrees with the engine's own clock by [SEEK_DRIFT_MS] is a
            // seek, a track change or a resume, and that one is acted on.
            scope.launch {
                combine(
                    LiveWallpaperBridge.positionMs,
                    LiveWallpaperBridge.sampledAtNanos,
                    LiveWallpaperBridge.playing,
                    LiveWallpaperBridge.speed,
                ) { ms, at, playing, speed -> PlayheadSample(ms, at, playing, speed) }
                    .collect { sample -> handler.post { onPlayheadSample(sample) } }
            }
        }

        /**
         * A new playhead reading: the one thing a scheduled line cannot see.
         *
         * Seeking moves the words without changing [LiveWallpaperBridge.line],
         * and leaves the pending boundary pointing at a timestamp the track has
         * already passed. Comparing the reading with where the clock had got to
         * catches that, and the line on screen and the wake-up are both redone
         * at once instead of at the next report.
         */
        private fun onPlayheadSample(sample: PlayheadSample) {
            val previous = lastSample
            lastSample = sample
            if (previous == null) return
            val elapsed = if (previous.playing && sample.at > previous.at) {
                (sample.at - previous.at).toDouble() * previous.speed / 1_000_000.0
            } else {
                0.0
            }
            if (abs(sample.ms - (previous.ms + elapsed)) <= SEEK_DRIFT_MS) return
            if (!visible) return
            scheduleNextLine()
            if (!ticking) drawFrame()
        }

        override fun onCreate(holder: android.view.SurfaceHolder) {
            super.onCreate(holder)
            // An engine is created only after the listener selected this live
            // wallpaper; remember that on releases without per-flag info.
            LiveWallpaperSelection.markChosen(this@BitChordLiveWallpaperService)
            requestCanvasIfMissing()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (this.visible != visible) {
                engineVisible = visible
                setEngineVisible(visible)
            }
            this.visible = visible
            if (visible) {
                LiveWallpaperSelection.markChosen(this@BitChordLiveWallpaperService)
                WallpaperLog.add("selection ${LiveWallpaperSelection.state(this@BitChordLiveWallpaperService)}")
            }
            WallpaperLog.add("visibility ${if (visible) "visible" else "hidden"}")
            if (visible) {
                requestCanvasIfMissing()
                start()
                scheduleNextLine()
                syncVideo()
                updateSensors()
            } else {
                handler.removeCallbacks(lineDue)
                handler.removeCallbacks(pauseRelease)
                handler.removeCallbacks(glRetry)
                // Keep the single GL renderer for the surface's life. Hiding
                // pauses the video, sensors and frame loop without destroying it.
                videoPlayer?.playWhenReady = false
                handler.removeCallbacks(videoFrameTick)
                videoFrameScheduled = false
                stop(drawStill = false)
                updateSensors()
            }
        }

        override fun onSurfaceCreated(holder: android.view.SurfaceHolder) {
            super.onSurfaceCreated(holder)
            WallpaperLog.add("surface created")
            surfaceReady = true
            width = 0
            height = 0
            stillWidth = 0
            stillHeight = 0
            playbackGuard.onSync(LiveWallpaperBridge.canvasUrl.value)
            frameBitmap = null
            frameCanvas = null
            // A surface is only created after the previous one was destroyed;
            // release any leftover renderer before making the new one.
            releaseRenderer()
            handler.removeCallbacks(glRetry)
            syncVideo()
        }

        override fun onSurfaceChanged(
            holder: android.view.SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            WallpaperLog.add("surface changed ${width}x${height}")
            this.width = width
            this.height = height
            washKey = null
            oldWashKey = null
            frameBitmap = null
            frameCanvas = null
            // The EGL surface survives a resize; one renderer stays alive from
            // onSurfaceCreated to onSurfaceDestroyed.
            videoRenderer?.resize(width, height)
            playbackGuard.onSync(LiveWallpaperBridge.canvasUrl.value)
            syncVideo()
        }

        override fun onSurfaceDestroyed(holder: android.view.SurfaceHolder) {
            WallpaperLog.add("surface destroyed")
            surfaceReady = false
            handler.removeCallbacks(glRetry)
            releaseRenderer()
            stop(drawStill = false)
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            if (engineVisible) {
                engineVisible = false
                setEngineVisible(false)
            }
            scope.cancel()
            stopFrames()
            handler.removeCallbacks(repaint)
            handler.removeCallbacks(lineDue)
            handler.removeCallbacks(pauseRelease)
            handler.removeCallbacks(glRetry)
            releaseRenderer()
            updateSensors()
            videoPlayer?.release()
            videoPlayer = null
            frameBitmap = null
            frameCanvas = null
            // Left to the collector: the GL renderer may still be uploading it,
            // and a hardware canvas may still be uploading the still card.
            lyricOverlay = null
            stillBitmap = null
            stillSleeve = null
            super.onDestroy()
        }

        private fun start() {
            if (ticking || !visible) return
            ticking = true
            lastFrameNanos = System.nanoTime()
            lastFrameVsyncNanos = 0L
            scheduleFrame()
        }

        private fun stop(drawStill: Boolean) {
            stopFrames()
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
        /**
         * Asks the service for the clip when the engine is shown without one.
         *
         * The engine can start before any lookup has run — that is the normal
         * case on a phone that keeps it stopped while the app is open — and
         * only this moment knows the lock screen is waiting. A published URL
         * is left alone.
         */
        private fun requestCanvasIfMissing() {
            val url = LiveWallpaperBridge.canvasUrl.value
            if (LiveWallpaperBridge.song.value != null) {
                // Ask again even when a URL is already held: the resolver
                // answers from its cache with the clip the player is showing,
                // which resyncs a stale or failed one without reapplying.
                DebugLog.d(
                    LOG_TAG,
                    "wallpaper: engine visible, canvasUrl=${if (url == null) "null" else "set"}, requesting",
                )
                LiveWallpaperBridge.requestCanvas()
            } else {
                DebugLog.d(LOG_TAG, "wallpaper: engine visible, canvasUrl=${if (url == null) "null" else "set"}")
            }
        }

        /**
         * True while the animated live cover should use the 3D depth card.
         *
         * Live lyrics, Reduce motion, battery saver and severe heat limits
         * turn it off: those use the software card drawn through GL instead.
         */
        private fun depthWanted(): Boolean =
            LiveWallpaperBridge.enabled.value &&
                LiveWallpaperBridge.animated.value &&
                !LiveWallpaperBridge.lyrics.value &&
                !reduceMotion &&
                withinPowerLimits()

        private fun syncVideo() {
            if (!settingsReady || !AppSettings.loaded) return
            val url = LiveWallpaperBridge.canvasUrl.value
            playbackGuard.onSync(url)
            val glUsable = visible && surfaceReady && width > 0 && height > 0
            if (!glUsable) {
                // Hidden or no surface: pause the video but keep the renderer.
                videoPlayer?.playWhenReady = false
                stopFrames()
                ticking = false
                handler.removeCallbacks(videoFrameTick)
                videoFrameScheduled = false
                updateSensors()
                return
            }
            enterVideo(url)
        }

        private fun enterVideo(url: String?) {
            if (!videoActive) {
                val existing = videoRenderer
                val renderer = existing ?: LiveWallpaperVideoRenderer(
                    onSurfaceReady = { surface -> videoPlayer?.setVideoSurface(surface) },
                    onFrameAvailable = { requestVideoFrame() },
                )
                if (existing == null) {
                    if (!renderer.start(surfaceHolder, width, height)) {
                        val eglError = renderer.lastEglError
                        WallpaperLog.add("error GL start failed EGL 0x${eglError.toString(16)}")
                        DebugLog.w(LOG_TAG, "wallpaper: OpenGL start failed EGL=0x${eglError.toString(16)}; releasing and retrying")
                        renderer.release()
                        videoRenderer = null
                        videoActive = false
                        scheduleGlRetry()
                        updateSensors()
                        return
                    }
                    videoRenderer = renderer
                } else {
                    renderer.resize(width, height)
                }
                stopFrames()
                handler.removeCallbacks(lineDue)
                ticking = false
                videoActive = true
                lastGlDrawNanos = 0L
            }
            val renderer = videoRenderer ?: return
            val depth = depthWanted()
            val playing = LiveWallpaperBridge.playing.value
            val playable = depth && url != null && url != videoFailedUrl && playing
            val player = videoPlayer

            renderer.setDepthMode(depth)
            if (playable) {
                val stalePlayer = player == null || player.playbackState == Player.STATE_IDLE ||
                    player.playbackState == Player.STATE_ENDED || player.playerError != null
                if (url != videoUrl || stalePlayer) playVideo(url!!) else player?.playWhenReady = true
            } else {
                player?.playWhenReady = false
                if (url == null || url == videoFailedUrl || !depth) {
                    if (videoUrl != null) {
                        player?.stop()
                        videoUrl = null
                    }
                }
            }

            drawGl(force = true)
            if (playing && visible && needsFrames()) start()
            updateSensors()
            handler.removeCallbacks(powerCheck)
            handler.postDelayed(powerCheck, POWER_CHECK_MS)
        }

        private fun scheduleGlRetry() {
            if (glRetryScheduled) return
            glRetryScheduled = true
            // Release was complete; try a fresh renderer after a short backoff.
            handler.postDelayed(glRetry, GL_RETRY_MS)
        }

        private fun updateSensors() {
            val want = visible && videoActive && depthWanted() && LiveWallpaperBridge.playing.value
            if (want) {
                if (sensorManager == null) {
                    val sm = getSystemService(SENSOR_SERVICE) as? SensorManager
                    val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
                        ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                    sensorManager = sm
                    gravitySensor = sensor
                }
                val sm = sensorManager
                val sensor = gravitySensor
                if (!sensorsRegistered && sm != null && sensor != null) {
                    sensorsRegistered = runCatching {
                        sm.registerListener(gravityListener, sensor, SensorManager.SENSOR_DELAY_UI)
                    }.getOrDefault(false)
                }
            } else if (sensorsRegistered) {
                runCatching { sensorManager?.unregisterListener(gravityListener) }
                sensorsRegistered = false
                gravityX = 0f
                gravityY = 0f
                gravityZ = 0f
            }
        }

        /**
         * Fully releases the GL renderer. Called only when the surface is
         * destroyed, the engine ends, or EGL setup failed.
         */
        private fun releaseRenderer() {
            handler.removeCallbacks(pauseRelease)
            if (!videoActive && videoRenderer == null) return
            videoActive = false
            handler.removeCallbacks(videoFrameTick)
            handler.removeCallbacks(powerCheck)
            videoFrameScheduled = false
            videoUrl = null
            lastVideoFrameNanos = 0L
            videoPlayer?.let { player ->
                player.playWhenReady = false
                player.clearVideoSurface()
                player.stop()
            }
            videoRenderer?.release()
            videoRenderer = null
            lastGlDrawNanos = 0L
            lyricOverlay = null
            lyricOverlayText = null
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

                override fun onRenderedFirstFrame() {
                    val asked = videoAskedNanos
                    if (asked == 0L) return
                    videoAskedNanos = 0L
                    DebugLog.d(
                        LOG_TAG,
                        "wallpaper: first frame ${(System.nanoTime() - asked) / 1_000_000} ms",
                    )
                    LiveWallpaperBridge.coverStatus.value = LiveCoverStatus.PLAYING
                    drawGl(force = false)
                }

                override fun onPlayerError(error: PlaybackException) {
                    val failed = videoUrl ?: return
                    DebugLog.w(LOG_TAG, "wallpaper: video error ${error.errorCode} ${error.message}")
                    when (playbackGuard.onPlayerError(failed)) {
                        WallpaperPlaybackGuard.PlayerErrorAction.RETRY -> {
                            DebugLog.d(LOG_TAG, "wallpaper: retrying clip once")
                            playVideo(failed)
                            return
                        }
                        WallpaperPlaybackGuard.PlayerErrorAction.NEXT_SOURCE -> Unit
                    }
                    // Keep the GL surface and show the still cover on the depth
                    // card: one bad clip must not drop the wallpaper back to a
                    // Canvas, which EGL could then never reclaim. The resolver
                    // is asked for the next source that is not this clip.
                    videoFailedUrl = failed
                    videoUrl = null
                    LiveWallpaperBridge.coverStatus.value = LiveCoverStatus.PLAYER_ERROR
                    videoPlayer?.playWhenReady = false
                    runCatching { videoPlayer?.stop() }
                    videoRenderer?.setVideoVisible(false)
                    drawGl(force = true)
                    LiveWallpaperBridge.reportCanvasFailure(failed)
                }
            })
            videoPlayer = player
        }

        private fun playVideo(url: String) {
            val player = videoPlayer ?: return
            videoUrl = url
            videoAskedNanos = System.nanoTime()
            DebugLog.d(LOG_TAG, "wallpaper: video start ${Uri.parse(url).scheme ?: "unknown"}")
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
                drawGl(force = false)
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
                // Pause without destroying the renderer; the still cover or
                // last video frame stays on the GL surface.
                videoPlayer?.playWhenReady = false
                videoRenderer?.setVideoVisible(false)
                if (videoActive) drawGl(force = true)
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
        private fun drawFrame() {
            if (!settingsReady || !AppSettings.loaded) return
            if (!visible || width <= 0 || height <= 0) return
            if (!videoActive) {
                // Every frame goes through OpenGL. There is no lockCanvas
                // fallback: a canvas-locked surface can never be handed to EGL.
                syncVideo()
                return
            }
            drawGl(force = true)
            if (!ticking && visible && LiveWallpaperBridge.playing.value && needsFrames()) start()
        }

        /** The software painter's pixel buffer, uploaded to GL instead of locking the surface. */
        private fun softwareFrameBitmap(): Bitmap? {
            if (width <= 0 || height <= 0) return null
            val existing = frameBitmap
            if (existing != null && !existing.isRecycled && frameWidth == width && frameHeight == height) {
                return existing
            }
            val bitmap = runCatching {
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            }.getOrNull() ?: return null
            frameBitmap = bitmap
            frameCanvas = Canvas(bitmap)
            frameWidth = width
            frameHeight = height
            return bitmap
        }

        /**
         * The one place the wallpaper hands a frame to the OpenGL renderer.
         *
         * Every draw goes through here, so video frames, idle sway, lyric
         * fades and one-off repaints all share the same 30 fps cap.
         */
        private fun drawGl(force: Boolean = false) {
            val renderer = videoRenderer ?: return
            if (!videoActive) return
            val now = System.nanoTime()
            if (!force && lastGlDrawNanos != 0L && now - lastGlDrawNanos < FRAME_NANOS) return
            lastGlDrawNanos = now

            val depth = depthWanted()
            renderer.setDepthMode(depth)
            if (depth) {
                advanceClock()
                val art = LiveWallpaperBridge.artwork.value
                renderer.setPoster(art)
                renderer.setBackdrop(art?.let { washOf(it, outgoing = false) })
                val playing = LiveWallpaperBridge.playing.value
                val phase = clockMs
                val swayYaw = if (playing) sin(phase / 5200.0 * 2.0 * PI) * 3.2 else 0.0
                val swayPitch = if (playing) sin(phase / 7300.0 * 2.0 * PI) * 1.5 else 0.0
                val tiltYaw = gravityX * 4.0
                val tiltPitch = gravityZ * 4.0
                val roll = -gravityX * 2.0
                renderer.setPose(
                    ((swayYaw + tiltYaw) * DEG_TO_RAD).toFloat(),
                    ((swayPitch + tiltPitch) * DEG_TO_RAD).toFloat(),
                    (roll * DEG_TO_RAD).toFloat(),
                )
                val showVideo = playing && videoUrl != null && videoUrl != videoFailedUrl &&
                    videoPlayer?.playWhenReady == true
                renderer.setVideoVisible(showVideo)
                renderer.draw()
            } else {
                val bitmap = softwareFrameBitmap() ?: return
                val canvas = frameCanvas ?: return
                advanceClock()
                draw(canvas)
                renderer.setDepthMode(false)
                renderer.setVideoVisible(false)
                renderer.setSoftwareFrame(bitmap)
                renderer.draw()
            }
        }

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
            textPaint.typeface = boldTypeface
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
            if (videoActive && depthWanted()) return true
            if (LiveWallpaperBridge.animated.value) return true
            return fading()
        }

        /** Whether a line or the cover is mid-fade, which needs the finer step. */
        private fun fading(): Boolean {
            if (reduceMotion) return false
            val coverFading = outgoingArtwork != null &&
                clockMs - transitionStartedMs < TRANSITION_MS
            return coverFading || lineAgeMs() < ARRIVAL_MS || leavingAgeMs() < DEPART_MS
        }

        /** How long the current line has been on screen, in wall-clock ms. */
        private fun lineAgeMs(): Double = if (lineStartedNanos == 0L) {
            Double.MAX_VALUE
        } else {
            (System.nanoTime() - lineStartedNanos) / 1_000_000.0
        }

        /** How long the outgoing line has been leaving, in wall-clock ms. */
        private fun leavingAgeMs(): Double = if (previousLineText == null || previousLineStartedNanos == 0L) {
            Double.MAX_VALUE
        } else {
            (System.nanoTime() - previousLineStartedNanos) / 1_000_000.0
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
            val animated = LiveWallpaperBridge.animated.value &&
                !LiveWallpaperBridge.lyrics.value &&
                !reduceMotion
            // The playhead is interpolated on this frame, from the last report
            // plus the monotonic time since it was taken, scaled by the player's
            // speed and read one lead ahead. Seeking or skipping changes that
            // reading at once; the listener's offset is already folded in.
            val line = if (LiveWallpaperBridge.lyrics.value) {
                LiveWallpaperBridge.lineAt()?.takeIf { it.isNotBlank() }
            } else {
                null
            }
            layoutCard(line != null, animated)

            // Between lines nothing on screen moves, so the whole card is one
            // cached bitmap and a frame is a single blit plus the words. A
            // breathing cover or a cover crossfade still has to be drawn per
            // frame.
            val still = if (animated || transition != null) {
                null
            } else {
                stillBackdrop(sleeve, line != null)
            }
            if (still != null) {
                paint.alpha = 255
                paint.style = Paint.Style.FILL
                canvas.drawBitmap(still, 0f, 0f, paint)
            } else {
                val oldArtwork = transition?.first
                val oldAlpha = transition?.second ?: 0f
                drawBackdrop(canvas, sleeve, oldArtwork, oldAlpha)
                drawCard(canvas, sleeve, oldArtwork, oldAlpha)
                if (line != null) drawLyricsChrome(canvas)
            }
            if (line != null) drawLyricsText(canvas, line)
        }

        /**
         * Places the card, and the strip under it when a line is drawn.
         *
         * Everything else is drawn relative to these two rectangles, so the
         * cached bitmap and a per-frame draw agree pixel for pixel.
         */
        private fun layoutCard(showLine: Boolean, animated: Boolean) {
            val breath = if (animated) breathing() else 0.35f
            val drift = if (animated) drifting() else 0f
            val side = min(width, height) * if (showLine) 0.72f else 0.78f
            val settledSide = side * (if (animated) 1f + 0.028f * breath else 1f)
            val centerX = width / 2f + width * drift
            val blockShift = if (showLine) side * 0.06f else 0f
            val centerY = height * 0.46f - blockShift + height * drift * 0.5f
            val left = centerX - settledSide / 2f
            val top = centerY - settledSide / 2f
            card.set(left, top, left + settledSide, top + settledSide)
            if (!showLine) {
                lyricBox.setEmpty()
                return
            }
            val stripHeight = (side * 0.105f).coerceAtLeast(28f)
            val inset = side * 0.10f
            val stripTop = card.bottom + side * 0.055f
            lyricBox.set(card.left + inset, stripTop, card.right - inset, stripTop + stripHeight)
        }

        private fun breathing(): Float =
            ((1.0 - cos(clockMs / BREATH_MS * 2.0 * PI)) / 2.0).toFloat()

        private fun drifting(): Float =
            (sin(clockMs / DRIFT_MS * 2.0 * PI) * 0.018).toFloat()

        /** The cover itself: a rounded card with a slow Ken Burns crop inside it. */
        private fun drawCard(canvas: Canvas, sleeve: Bitmap, oldArtwork: Bitmap?, oldAlpha: Float) {
            val animated = LiveWallpaperBridge.animated.value &&
                !LiveWallpaperBridge.lyrics.value &&
                !reduceMotion
            val breath = if (animated) breathing() else 0.35f
            val drift = if (animated) drifting() else 0f
            sourceRect(sleeve, 1.04f + 0.03f * breath, drift, source)
            val radius = card.width() * 0.055f
            rounded.reset()
            rounded.addRoundRect(card, radius, radius, Path.Direction.CW)
            paint.alpha = 255
            paint.style = Paint.Style.FILL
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
            // paint.color carries its own alpha; a bitmap drawn with it next
            // would be drawn almost transparent.
            paint.alpha = 255
        }

        /**
         * The still card as one bitmap: blurred wash, scrim, cover, hairline and
         * the strip's chrome.
         *
         * Rebuilt only when the sleeve, the surface size or the presence of the
         * strip changes — once per track, rather than a clip-path'd cover blit
         * and two measured strings on every frame of a fade.
         */
        private fun stillBackdrop(sleeve: Bitmap, showLine: Boolean): Bitmap? {
            val cached = stillBitmap
            if (cached != null && !cached.isRecycled && stillSleeve === sleeve &&
                stillShowLine == showLine && stillWidth == width && stillHeight == height
            ) {
                return cached
            }
            // The replaced bitmap is not recycled: a hardware canvas may still
            // be uploading the copy the previous frame drew.
            val bitmap = runCatching {
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            }.getOrNull() ?: return null
            val target = Canvas(bitmap)
            drawBackdrop(target, sleeve, null, 0f)
            drawCard(target, sleeve, null, 0f)
            if (showLine) drawLyricsChrome(target)
            paint.alpha = 255
            paint.style = Paint.Style.FILL
            stillBitmap = bitmap
            stillSleeve = sleeve
            stillShowLine = showLine
            stillWidth = width
            stillHeight = height
            return bitmap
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
            // A stroke earlier in the frame leaves its own alpha on the paint,
            // and a bitmap drawn with it would be almost transparent.
            paint.alpha = 255
            paint.style = Paint.Style.FILL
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
         *
         * The box and its glyphs never move between lines, so they are painted
         * once into [stillBackdrop]; only the words themselves are drawn per
         * frame, inside this clip, and so can never repaint or flash the cover
         * or the wallpaper behind it.
         */
        private fun drawLyricsChrome(canvas: Canvas) {
            val stripHeight = lyricBox.height()
            val radius = stripHeight * 0.42f
            paint.alpha = 255
            paint.style = Paint.Style.FILL
            paint.color = 0x59101014
            canvas.drawRoundRect(lyricBox, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f
            paint.color = 0x2EFFFFFF
            canvas.drawRoundRect(lyricBox, radius, radius, paint)
            paint.style = Paint.Style.FILL
            paint.alpha = 255

            val glyphSize = stripHeight * 0.38f
            textPaint.textSize = glyphSize
            textPaint.typeface = boldTypeface
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = Color.argb(190, 255, 255, 255)
            textPaint.clearShadowLayer()
            canvas.drawText(
                "\u266A",
                lyricBox.left + stripHeight * 0.26f,
                lyricBox.centerY() + glyphSize * 0.36f,
                textPaint,
            )
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(
                "\u203A",
                lyricBox.right - stripHeight * 0.24f,
                lyricBox.centerY() + glyphSize * 0.36f,
                textPaint,
            )
        }

        /** The arriving and departing words, clipped to the strip. */
        private fun drawLyricsText(canvas: Canvas, line: String) {
            val stripHeight = lyricBox.height()
            canvas.save()
            canvas.clipRect(lyricBox)
            drawLine(
                canvas = canvas,
                text = line,
                centerX = lyricBox.centerX(),
                gapTop = lyricBox.top + stripHeight * 0.22f,
                size = stripHeight * 0.44f,
            )
            canvas.restore()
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
                // Both fades start on the wall clock, so a repaint that lands a
                // moment after the change draws a fade that has really moved —
                // the engine's own clock may not have run at all.
                val now = System.nanoTime()
                previousLineText = if (reduceMotion) null else lineText
                previousLineStartedNanos = now
                lineText = text
                lineStartedNanos = now
            }
            previousLineText?.takeIf { LiveWallpaperBridge.playing.value && !reduceMotion }?.let { old ->
                val progress = (leavingAgeMs() / DEPART_MS).coerceIn(0.0, 1.0).toFloat()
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

            val progress = if (reduceMotion) {
                1f
            } else {
                (lineAgeMs() / ARRIVAL_MS).coerceIn(0.0, 1.0).toFloat()
            }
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
            textPaint.typeface = boldTypeface
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.setShadowLayer(size * 0.14f, 0f, size * 0.05f, 0x99000000.toInt())

            val fitted = fittedLine(text, textPaint.textSize, width * 0.86f)
            canvas.save()
            canvas.scale(scale, scale, centerX, baseline)
            canvas.drawText(fitted, centerX, baseline, textPaint)
            canvas.restore()
        }

        /**
         * The ellipsised form of [text] at [size], remembered per line.
         *
         * [TextUtils.ellipsize] measures the whole string on every call, and a
         * fade asks for the same two phrases twice a frame. The fitted string
         * only depends on the text, the size and the width of the box.
         */
        private fun fittedLine(text: String, size: Float, maxWidth: Float): String {
            val key = LineLayoutKey(text, (size * 4f).toInt(), (maxWidth * 4f).toInt())
            lineLayouts[key]?.let { return it }
            textPaint.textSize = size
            textPaint.typeface = boldTypeface
            val fitted = TextUtils.ellipsize(
                text,
                textPaint,
                maxWidth,
                TextUtils.TruncateAt.END,
            ).toString()
            if (lineLayouts.size >= MAX_CACHED_LINES) lineLayouts.clear()
            lineLayouts[key] = fitted
            return fitted
        }
    }
}
