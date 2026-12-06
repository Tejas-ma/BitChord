package com.music.bitchord.data.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.canvas.discover.DecodedImage
import com.music.bitchord.data.canvas.discover.StoryboardDecoder
import com.music.bitchord.data.canvas.fetch.ClipFetcher
import com.music.bitchord.data.canvas.policy.CanvasPolicy
import com.music.bitchord.data.canvas.policy.CanvasPolicyInput
import com.music.bitchord.data.canvas.store.ClipRepository
import com.music.bitchord.data.innertube.InnerTubeXResolver
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import java.io.File

/**
 * The last animated-cover provider: a ~15s highlight cut from the track's
 * official music video, played from a small standalone MP4.
 *
 * The pipeline is shared with the desktop (`:shared`'s
 * [com.music.bitchord.data.canvas.HighlightLoop]); this object only supplies
 * what is Android's: a cache directory, `BitmapFactory`, the platform's power
 * and network state, and InnerTubeX for a video-only stream. Everything the
 * provider learns — including "this track has no usable highlight" — is cached
 * by [ClipRepository], so a skipped-past track costs one lookup, not one per
 * visit.
 */
object YoutubeHighlightCanvas {

    private const val TAG = "YoutubeHighlightCanvas"

    private var repository: ClipRepository? = null
    private var loop: com.music.bitchord.data.canvas.HighlightLoop? = null
    private var appContext: Context? = null

    private val decoder = object : StoryboardDecoder {
        override fun decode(bytes: ByteArray): DecodedImage? = runCatching {
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                // Storyboard sheets are already small; guard against a host
                // answering with something far larger than a filmstrip.
                inSampleSize = 1
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
            try {
                val width = bitmap.width
                val height = bitmap.height
                if (width <= 0 || height <= 0) return null
                val pixels = IntArray(width * height)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                DecodedImage(width, height, pixels)
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }

    /** Opened once per process, next to [CanvasCache.init]. */
    fun init(context: Context) {
        appContext = context.applicationContext
        val dir = File(context.cacheDir, "canvas-highlight")
        val clips = ClipRepository(dir)
        repository = clips
        loop = com.music.bitchord.data.canvas.HighlightLoop(
            repository = clips,
            decoder = decoder,
            streamFor = { videoId ->
                runCatching { InnerTubeXResolver.extractVideo(videoId, maxHeight = 480) }
                    .getOrNull()
                    ?.let { stream -> ClipFetcher.VideoSource(stream.url, stream.headers) }
            },
            log = { message -> Log.d(TAG, message) },
        )
    }

    /** True when this provider may spend the network on the track right now. */
    suspend fun allowed(song: Song): Boolean {
        if (song.videoId.isBlank()) return false
        val context = appContext ?: return false
        val power = context.getSystemService(PowerManager::class.java)
        val thermalSevere = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            runCatching { (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE }
                .getOrDefault(false)
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val dataSaver = runCatching {
            connectivity?.restrictBackgroundStatus ==
                ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        }.getOrDefault(false)
        val metered = AppSettings.meteredConnection.value == true
        return CanvasPolicy.allows(
            CanvasPolicyInput(
                canvasEnabled = AppSettings.canvasEnabled.value,
                reduceMotion = AppSettings.reduceAnimation.value,
                powerSaver = power?.isPowerSaveMode == true,
                thermalSevere = thermalSevere,
                foreground = true,
                visible = true,
                validSong = YT_VIDEO_ID.matches(song.videoId),
                online = true,
                unmetered = !metered,
                mobileDataOptIn = AppSettings.canvasOverCellular.value,
                dataSaver = dataSaver,
            ),
        )
    }

    /**
     * Warms the clip for an upcoming track. Policy is re-checked here too: the
     * scheduler may fire long after the track was queued, and the listener may
     * have turned canvas off or gone onto mobile data in between.
     */
    suspend fun prefetch(song: Song) {
        if (!YT_VIDEO_ID.matches(song.videoId)) return
        if (!allowed(song)) return
        loop?.prefetch(song.videoId)
    }

    /** The highlight loop for [song], or null. Never throws. */
    suspend fun search(song: Song): CanvasArtwork? {
        val pipeline = loop ?: return null
        if (!YT_VIDEO_ID.matches(song.videoId)) return null
        if (!allowed(song)) return null
        val clip = pipeline.find(song.videoId) ?: return null
        val file = clip.file ?: return null
        return CanvasArtwork(
            url = Uri.fromFile(file).toString(),
            title = song.title,
            artist = song.artist,
            album = song.albumName,
            source = CanvasSource.BITCHORD,
        )
    }

    private val YT_VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
}
