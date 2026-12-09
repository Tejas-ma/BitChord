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
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.ui.replay.year.BestPart
import com.music.bitchord.ui.replay.year.BestPartStart
import com.music.bitchord.ui.replay.year.BestParts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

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

    private val json = Json { ignoreUnknownKeys = true }
    private var idFile: File? = null
    private val mvIds = ConcurrentHashMap<String, IdEntry>()
    private val idsLoaded = java.util.concurrent.atomic.AtomicBoolean(false)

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
        idFile = File(dir, "video-ids.json")
        runCatching { dir.mkdirs() }
        idFile?.let { prunePoisonedIds(it) }
        loop = com.music.bitchord.data.canvas.HighlightLoop(
            repository = clips,
            decoder = decoder,
            streamFor = { videoId -> streamFor(videoId) },
            hintStartMs = { videoId -> heatmapStart(videoId) },
            log = { message -> Log.d(TAG, message) },
        )
    }

    /**
     * A video-only stream for [videoId].
     *
     * Only a fragmented MP4 is offered: [ClipFetcher] cuts by the `sidx` index
     * such a stream carries, and a WebM has no box to read, so passing one on
     * would only fail later with nothing said about why. Logged rather than
     * silent, since a track that keeps missing for this reason is otherwise
     * indistinguishable from one with no highlight.
     */
    private suspend fun streamFor(videoId: String): ClipFetcher.VideoSource? {
        val stream = try {
            InnerTubeXResolver.extractVideo(videoId, maxHeight = 480)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.d(TAG, "highlight: no stream for $videoId — ${failure.message}")
            return null
        } ?: return null
        if (!MP4_MIME.any { stream.mimeType.contains(it, ignoreCase = true) }) {
            Log.d(TAG, "highlight: refusing ${stream.mimeType} stream for $videoId")
            return null
        }
        return ClipFetcher.VideoSource(stream.url, stream.headers)
    }

    /**
     * Where the music video's most-replayed section begins, or null.
     *
     * Only a curve may answer: a start worked out from lyrics, or the fallback
     * guess, is no better than what the scored pipeline finds, and the point of
     * asking here is to skip that pipeline altogether. The window is pulled
     * inside the song's own bounds here because this is the one place that
     * knows its length without fetching the watch page.
     */
    private suspend fun heatmapStart(videoId: String): Long? {
        val context = appContext ?: return null
        try {
            BestParts.ensureLoaded(context)
            val heat = BestParts.heatmapForId(videoId) ?: return null
            val picked = BestPart.pick(heat, emptyList(), heat.durationMs)
            if (picked.source != BestPartStart.Source.HEATMAP) return null
            return picked.startMs
                .coerceAtMost(heat.durationMs - BestPart.SKIP_TAIL_MS - CURVE_WINDOW_MS)
                .coerceAtLeast(BestPart.SKIP_HEAD_MS)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.d(TAG, "highlight: no curve for $videoId — ${failure.message}")
            return null
        }
    }

    /**
     * The music video to cut the highlight from.
     *
     * A catalogue id is usually an art track or the audio upload: its
     * storyboard is a still, which is what the pipeline would otherwise reject
     * and remember as a miss for a day. The music video is a different upload
     * with a different id, and pairing the two costs a catalogue search, so the
     * answer is kept on disk — it does not change, and neither does "this track
     * has no video", which is kept for a week since a new upload may appear.
     */
    private suspend fun mvIdFor(song: Song, timeoutMs: Long = MV_RESOLVE_TIMEOUT_MS): String? {
        if (song.isVideo) return song.videoId
        val audioId = song.videoId
        return withContext(Dispatchers.IO) {
            loadIdsOnce()
            val kept = mvIds[audioId]
            if (kept?.videoId != null) {
                Log.d(TAG, "mv: reused $audioId -> ${kept.videoId}")
                return@withContext kept.videoId
            }
            if (kept != null && System.currentTimeMillis() - kept.atMs < NO_VIDEO_TTL_MS) {
                Log.d(TAG, "mv: none (remembered) $audioId")
                return@withContext null
            }
            // The player may already have resolved this track's video.
            val known = YtMusicRepository.cachedVideoVersion(audioId)?.videoId
            if (known != null) {
                Log.d(TAG, "mv: reused $audioId -> $known")
                remember(audioId, known)
                return@withContext known
            }
            var answered = false
            val matched = withTimeoutOrNull(timeoutMs) {
                try {
                    val video = YtMusicRepository.resolveVideo(song)?.videoId
                    answered = true
                    video
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    null
                }
            }
            // A timeout or a failed lookup says nothing about the track, so
            // only a real answer — a video id, or a search that came back
            // empty — is remembered. Caching the silence was leaving every
            // timed-out track without its highlight for a week.
            if (!answered) {
                Log.d(TAG, "mv: no answer (timeout or failure) $audioId")
                return@withContext null
            }
            if (matched == null) Log.d(TAG, "mv: none $audioId")
            else Log.d(TAG, "mv: resolved $audioId -> $matched")
            remember(audioId, matched)
            matched
        }
    }

    /**
     * Deletes the remembered "no video" answers in [file], once.
     *
     * A resolve that timed out or failed used to be written here as a null,
     * so it says nothing about the track and only stands in the way of finding
     * its video for a week. Nothing writes one any more; the marker means a
     * genuine miss recorded later is not thrown away on every launch.
     */
    private fun prunePoisonedIds(file: File) {
        val marker = File(file.parentFile, "${file.name}.pruned")
        if (marker.exists()) return
        runCatching {
            val book = file.takeIf { it.isFile }
                ?.readText()
                ?.let { json.decodeFromString(IdBook.serializer(), it) }
            if (book != null) {
                val kept = book.ids.filterValues { it.videoId != null }
                if (kept.size != book.ids.size) {
                    file.writeText(json.encodeToString(IdBook.serializer(), book.copy(ids = kept)))
                    Log.d(TAG, "mv: dropped ${book.ids.size - kept.size} empty ids")
                }
            }
            marker.createNewFile()
        }.onFailure { Log.w(TAG, "Could not prune the music video ids", it) }
    }

    /** Reads the remembered pairings once, off the main thread, on first use. */
    private fun loadIdsOnce() {
        if (!idsLoaded.compareAndSet(false, true)) return
        val file = idFile ?: return
        val kept = runCatching { json.decodeFromString(IdBook.serializer(), file.readText()) }
            .onFailure { Log.d(TAG, "no music video ids to reuse: ${it.message}") }
            .getOrNull() ?: return
        mvIds.putAll(kept.ids)
    }

    /** Files an audio id -> music video id answer (null for none) and persists it. */
    private suspend fun remember(audioId: String, videoId: String?) {
        mvIds[audioId] = IdEntry(videoId = videoId, atMs = System.currentTimeMillis())
        withContext(Dispatchers.IO) { writeIds() }
    }

    private fun writeIds() {
        val file = idFile ?: return
        runCatching {
            val kept = mvIds.entries
                .sortedByDescending { it.value.atMs }
                .take(MAX_REMEMBERED)
                .associate { it.key to it.value }
            file.writeText(json.encodeToString(IdBook.serializer(), IdBook(ids = kept)))
        }.onFailure { Log.w(TAG, "Could not write the music video ids", it) }
    }

    @Serializable
    private data class IdEntry(val videoId: String? = null, val atMs: Long = 0L)

    @Serializable
    private data class IdBook(val version: Int = 1, val ids: Map<String, IdEntry> = emptyMap())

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
        // A prefetch is out of the listener's way, so it may wait longer for
        // the catalogue search than the player's own lookup does.
        val musicVideo = mvIdFor(song, PREFETCH_MV_RESOLVE_TIMEOUT_MS) ?: return
        loop?.prefetch(musicVideo)
    }

    /** The highlight loop for [song], or null. Never throws. */
    suspend fun search(song: Song): CanvasArtwork? {
        val pipeline = loop ?: return null
        if (!YT_VIDEO_ID.matches(song.videoId)) return null
        if (!allowed(song)) return null
        val musicVideo = mvIdFor(song) ?: return null
        val clip = pipeline.find(musicVideo) ?: return null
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

    /** Container types [ClipFetcher] can cut: it reads a fragmented MP4's `sidx`. */
    private val MP4_MIME = listOf("mp4", "avc1", "av01")

    /** A highlight window, the same length the scored pipeline produces. */
    private const val CURVE_WINDOW_MS = 15_000L

    /** How long a track's "no music video found" answer stands. */
    private const val NO_VIDEO_TTL_MS = 7L * 24 * 3600 * 1000

    /** A catalogue pairing is a search; long enough for that, short enough to give up on. */
    private const val MV_RESOLVE_TIMEOUT_MS = 8_000L

    /** The same lookup when nothing is waiting on it. */
    private const val PREFETCH_MV_RESOLVE_TIMEOUT_MS = 20_000L

    private const val MAX_REMEMBERED = 300
}
