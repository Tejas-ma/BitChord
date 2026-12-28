package com.music.bitchord.data.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.Http
import com.music.bitchord.data.canvas.OkHttpClipHttp
import com.music.bitchord.data.canvas.discover.DecodedImage
import com.music.bitchord.data.canvas.discover.StoryboardDecoder
import com.music.bitchord.data.canvas.fetch.ClipFetcher
import com.music.bitchord.data.canvas.policy.CanvasPolicy
import com.music.bitchord.data.canvas.policy.CanvasPolicyInput
import com.music.bitchord.data.canvas.prism.CanvasTimes
import com.music.bitchord.data.canvas.prism.ClipFetch
import com.music.bitchord.data.canvas.prism.ClipFiles
import com.music.bitchord.data.canvas.prism.ClipFinder
import com.music.bitchord.data.canvas.prism.ClipFetcher as PrismClipFetcher
import com.music.bitchord.data.canvas.prism.Heatmap as PrismHeatmap
import com.music.bitchord.data.canvas.prism.PlayerAnswers
import com.music.bitchord.data.canvas.prism.PlayerInfo
import com.music.bitchord.data.canvas.prism.PrismClips
import com.music.bitchord.data.canvas.prism.Sheet
import com.music.bitchord.data.canvas.prism.SheetDecoder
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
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

    /** Why the highlight search came back without a clip. */
    internal enum class Miss { NONE, STILL, TIMEOUT, NETWORK, BLOCKED }

    /** What [search] found: the clip, or the reason there is none. */
    internal data class SearchResult(
        val artwork: CanvasArtwork?,
        val miss: Miss = Miss.NONE,
    )

    private val clipReadyFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /**
     * Song ids whose clip has just been saved or found in the cache, including
     * from prefetch. The wallpaper listens so a clip that arrives after its
     * timeout can still be shown.
     */
    val clipReady: SharedFlow<String> = clipReadyFlow.asSharedFlow()

    private var repository: ClipRepository? = null

    /** "Pick another part" for [songId], or null when no loop from a video is stored. */
    fun parts(songId: String): ClipRepository.Parts? = repository?.parts(songId)

    /**
     * Makes [startMs] the current part of [songId]'s loop. The choice is stored
     * in the clip index, so it survives app restarts, and `clipReady` wakes the
     * live wallpaper so it fetches and shows the picked part.
     */
    fun pickPart(songId: String, startMs: Long): Boolean {
        val ok = repository?.pickPart(songId, startMs) ?: return false
        if (ok) {
            // Forget the old clip answer before waking the wallpaper, or it could
            // read the previous part from the cache and publish that again.
            CanvasRepository.invalidateSong(songId)
            clipReadyFlow.tryEmit(songId)
        }
        return ok
    }
    private var loop: com.music.bitchord.data.canvas.HighlightLoop? = null
    private var appContext: Context? = null

    /**
     * Prism's pipeline in place of the scored one. Flip to false to go back to
     * [com.music.bitchord.data.canvas.HighlightLoop]: the old code is kept, and
     * both share the same clip index and file cache.
     */
    private const val USE_PRISM_PIPELINE = true
    private var prism: PrismClips? = null
    private val prismAnswers = PlayerAnswers()
    private val prismTimes = CanvasTimes()
    private val videoTypes = ConcurrentHashMap<String, String>()

    private val json = Json { ignoreUnknownKeys = true }
    private var idFile: File? = null
    private val mvIds = ConcurrentHashMap<String, IdEntry>()
    private val idsLoaded = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Clients that answered with an MP4, and clients that answered with WebM, this session. */
    private val mp4Profiles = ConcurrentHashMap.newKeySet<String>()
    private val webmProfiles = ConcurrentHashMap.newKeySet<String>()

    /** Consecutive unanswered resolves per audio id, and the quiet period that follows three. */
    private val resolveTimeouts = ConcurrentHashMap<String, Int>()
    private val resolvePausedUntil = ConcurrentHashMap<String, Long>()
    private val resolveTimeoutLogged = java.util.concurrent.atomic.AtomicBoolean(false)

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
            finalize = { bytes, startMs, endMs -> remuxClip(bytes, startMs, endMs) },
            log = { message -> Log.d(TAG, message) },
        )
        prism = buildPrism(clips, dir)
    }

    /**
     * Prism's pipeline, with BitChord's answers to its questions: the visionOS
     * player, the storyboard sheets, the "Most replayed" curve, and
     * [mvIdFor]'s pairing.
     */
    private fun buildPrism(clips: ClipRepository, dir: File): PrismClips {
        val clipDir = File(dir, "clips")
        runCatching { clipDir.mkdirs() }
        val files = ClipFiles(recentDir = clipDir, savedDir = clipDir, recentBudget = { 160L * 1024 * 1024 })
        val net = object : ClipFinder.Net {
            override suspend fun findVideo(song: Song): String? =
                if (song.isVideo) song.videoId else mvIdFor(song)

            override suspend fun videoType(videoId: String): String? = videoTypes[videoId]

            override suspend fun player(videoId: String): PlayerInfo {
                val raw = InnerTubeXResolver.playerAnswer(videoId)
                    ?: throw IOException("no visionOS player answer for $videoId")
                // The fetch that follows takes this answer rather than asking again.
                prismAnswers.put(videoId, raw)
                (raw["videoDetails"] as? JsonObject)
                    ?.get("musicVideoType")?.jsonPrimitive?.contentOrNull
                    ?.let { videoTypes[videoId] = it }
                return PlayerInfo.parse(raw)
            }

            override suspend fun frames(board: com.music.bitchord.data.canvas.prism.Storyboard) =
                ClipFinder.fetchFrames(OkHttpClipHttp, board, prismSheetDecoder)

            override suspend fun heatmap(videoId: String): PrismHeatmap? {
                val context = appContext ?: return null
                return try {
                    BestParts.ensureLoaded(context)
                    BestParts.heatmapForId(videoId)?.let { PrismHeatmap(it.segmentMs, it.intensity) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    null
                }
            }
        }
        val finder = ClipFinder(net)
        val fetcher = PrismClipFetcher(
            http = Http.client,
            player = { id -> InnerTubeXResolver.playerAnswer(id) ?: throw IOException("no player answer for $id") },
            files = files,
            answers = prismAnswers,
        )
        return PrismClips(
            repository = clips,
            finder = finder,
            fetcher = fetcher,
            files = files,
            times = prismTimes,
            log = { message -> Log.d(TAG, message) },
            refiner = ClipDecode,
            onClip = { songId -> clipReadyFlow.tryEmit(songId) },
        )
    }

    /** The storyboard sheets Prism's finder scores, through BitChord's Bitmap decoder. */
    private val prismSheetDecoder = SheetDecoder { bytes ->
        decoder.decode(bytes)?.let { image ->
            Sheet(
                width = image.width,
                height = image.height,
                luma = IntArray(image.argb.size) { SheetDecoder.luma(image.argb[it]) },
            )
        }
    }

    /**
     * A video-only stream for [videoId].
     *
     * Only a fragmented MP4 is offered: [ClipFetcher] cuts by the `sidx` index
     * such a stream carries, and a WebM has no box to read, so passing one on
     * would only fail later with nothing said about why. Logged rather than
     * silent, since a track that keeps missing for this reason is otherwise
     * indistinguishable from one with no highlight.
     *
     * There is no container preference to ask InnerTubeX for — its hints carry
     * a height, not a codec, and its own format ranking treats MP4 and WebM
     * alike — so a client that answers with WebM is a client that cannot help,
     * and the way past it is to ask another one.
     */
    private suspend fun streamFor(videoId: String): ClipFetcher.VideoSource? {
        // Ask for the picture directly first: the VISIONOS player response
        // lists every adaptive format, so the MP4/avc1 one can be picked by
        // codec and frame rate instead of asking clients until one happens to
        // answer MP4. Anything it cannot answer falls through to the loop below.
        try {
            InnerTubeXResolver.extractVideoMp4(videoId, maxHeight = STREAM_MAX_HEIGHT)?.let { stream ->
                Log.d(TAG, "video: direct mp4 ${stream.width}x${stream.height} for $videoId")
                return ClipFetcher.VideoSource(stream.url, stream.headers)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.d(TAG, "video: direct pick failed for $videoId — ${failure.message}")
        }
        // What a client answered with is a property of the client, not the
        // track: one that served WebM once will do it again, so later tracks
        // start by excluding every such client rather than rediscovering them.
        val skipped = webmProfiles.toMutableSet()
        var attempt = 0
        while (attempt < MAX_STREAM_TRIES) {
            attempt++
            val stream = try {
                InnerTubeXResolver.extractVideo(
                    videoId,
                    maxHeight = STREAM_MAX_HEIGHT,
                    skipClients = skipped,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.d(TAG, "video: attempt $attempt failed for $videoId — ${failure.message}")
                break
            }
            if (stream == null) break
            val profile = stream.profileId
            val mime = stream.mimeType
            if (MP4_MIME.any { mime.contains(it, ignoreCase = true) }) {
                mp4Profiles += profile
                webmProfiles -= profile
                Log.d(TAG, "video: attempt $attempt via $profile mime=$mime -> mp4")
                return ClipFetcher.VideoSource(stream.url, stream.headers)
            }
            Log.d(TAG, "video: attempt $attempt via $profile mime=$mime -> skip")
            mp4Profiles -= profile
            webmProfiles += profile
            // A blank id cannot be excluded, so asking again would just get
            // the same answer.
            if (profile.isBlank()) break
            skipped += profile
        }
        Log.d(TAG, "video: no more clients after $attempt tries (skipped=${skipped.joinToString(",")})")
        return null
    }

    /**
     * Rewrites a fetched cut as a standalone, seekable MP4 starting at 0:00.
     *
     * [ClipFetcher] hands back the init segment followed by raw `moof`/`mdat`
     * segments still carrying their original `tfdt` timestamps, and nothing
     * indexes those segments any more. A player therefore has no table to seek
     * with and no zero to loop back to — it can play the file once, from
     * wherever in the song the window happened to be cut. Remuxing is not
     * re-encoding: the coded samples are copied through untouched, with their
     * timestamps rebased so the first one is zero.
     *
     * Any failure is null, which [HighlightLoop] reads as "no loop" — never as
     * "this track has no highlight".
     */
    private suspend fun remuxClip(bytes: ByteArray, startMs: Long, endMs: Long): ByteArray? =
        withContext(Dispatchers.IO) {
            val dir = File(appContext?.cacheDir ?: return@withContext null, "canvas-remux")
            runCatching { dir.mkdirs() }
            val stamp = System.nanoTime()
            val input = File(dir, "in-$stamp.tmp")
            val partial = File(dir, "out-$stamp.tmp")
            val complete = File(dir, "out-$stamp.mp4")
            try {
                input.writeBytes(bytes)
                val remux = remuxFile(input, partial, startMs, endMs) ?: return@withContext null
                if (!partial.renameTo(complete)) return@withContext null
                Log.d(TAG, "clip: remuxed ${remux.durationMs}ms, ${remux.samples} samples, startUs=0")
                complete.readBytes()
            } finally {
                input.delete()
                partial.delete()
                complete.delete()
            }
        }

    private class Remux(val durationMs: Long, val samples: Int)

    /**
     * Copies the video track of [input] into [output], starting at the last
     * sync sample at or before the window asked for and running for
     * [CURVE_WINDOW_MS] or to the end of the cut.
     *
     * [startMs] is on the fetched segments' own clock, so the point asked for
     * is measured from the first sample rather than assumed to be zero.
     */
    private fun remuxFile(input: File, output: File, startMs: Long, endMs: Long): Remux? {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(input.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("video/") == true
            } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val declared = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else 0
            val buffer = ByteBuffer.allocateDirect(maxOf(declared, 2 * 1024 * 1024))

            // Where this cut sits in the song, from the file's own first
            // sample: the window requested is relative to it.
            val firstSize = extractor.readSampleData(buffer, 0)
            val baseUs = if (firstSize >= 0) extractor.sampleTime.coerceAtLeast(0L) else 0L
            val wantedUs = (startMs * 1000L - baseUs).coerceAtLeast(0L)
            // Only a sync sample is a frame a decoder can start on.
            extractor.seekTo(wantedUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val windowUs = CURVE_WINDOW_MS * 1000
            // Both clocks above are on the cut's own timeline; this end is too.
            val stopRelativeUs = (endMs * 1000L - baseUs).coerceAtLeast(0L)

            val writer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            val outTrack = writer.addTrack(format)
            writer.start()
            val info = MediaCodec.BufferInfo()
            var firstKeptUs = -1L
            var lastKeptUs = 0L
            var samples = 0
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val timeUs = extractor.sampleTime
                if (firstKeptUs < 0) firstKeptUs = timeUs
                if (timeUs - firstKeptUs > windowUs || timeUs - baseUs > stopRelativeUs) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = timeUs - firstKeptUs
                info.flags = extractor.sampleFlags
                writer.writeSampleData(outTrack, buffer, info)
                samples++
                lastKeptUs = info.presentationTimeUs
                if (!extractor.advance()) break
            }
            if (samples == 0) return null
            writer.stop()
            writer.release()
            muxer = null
            return Remux(lastKeptUs / 1000, samples)
        } catch (failure: Exception) {
            Log.d(TAG, "clip: remux failed — ${failure.message}")
            return null
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractor.release()
        }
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
    private suspend fun mvIdFor(
        song: Song,
        timeoutMs: Long = MV_RESOLVE_TIMEOUT_MS,
        onMiss: (Miss) -> Unit = {},
    ): String? {
        if (song.isVideo) return song.videoId
        val audioId = song.videoId
        return withContext(Dispatchers.IO) {
            loadIdsOnce()
            val now = System.currentTimeMillis()
            val paused = resolvePausedUntil[audioId]
            if (paused != null && paused > now) {
                Log.d(
                    TAG,
                    "mv: paused $audioId for ${(paused - now) / 1000}s after repeated timeouts",
                )
                onMiss(Miss.TIMEOUT)
                return@withContext null
            }
            val kept = mvIds[audioId]
            if (kept?.videoId != null) {
                Log.d(TAG, "mv: reused $audioId -> ${kept.videoId}")
                return@withContext kept.videoId
            }
            if (kept != null && now - kept.atMs < NO_VIDEO_TTL_MS) {
                Log.d(TAG, "mv: none (remembered) $audioId")
                onMiss(Miss.NONE)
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
            var failed = false
            val matched = withTimeoutOrNull(timeoutMs) {
                try {
                    val video = YtMusicRepository.resolveVideo(song)?.videoId
                    answered = true
                    video
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    failed = true
                    null
                }
            }
            // A timeout or a failed lookup says nothing about the track, so
            // only a real answer — a video id, or a search that came back
            // empty — is remembered. Caching the silence was leaving every
            // timed-out track without its highlight for a week.
            if (!answered) {
                if (failed) {
                    Log.d(TAG, "mv: no answer (failure) $audioId")
                    onMiss(Miss.NETWORK)
                    return@withContext null
                }
                // One slow search is the network. Three in a row for the same
                // track mean the search is not going to answer, and retrying
                // it every visit only burns the listener's data.
                val streak = resolveTimeouts.merge(audioId, 1, Int::plus) ?: 1
                if (streak >= TIMEOUT_STREAK_LIMIT) {
                    resolveTimeouts.remove(audioId)
                    resolvePausedUntil[audioId] = now + TIMEOUT_PAUSE_MS
                    Log.d(
                        TAG,
                        "mv: $streak timeouts for $audioId — pausing resolves for " +
                            "${TIMEOUT_PAUSE_MS / 60_000} min",
                    )
                } else {
                    Log.d(TAG, "mv: timeout $streak/$TIMEOUT_STREAK_LIMIT for $audioId")
                }
                onMiss(Miss.TIMEOUT)
                return@withContext null
            }
            resolveTimeouts.remove(audioId)
            resolvePausedUntil.remove(audioId)
            if (matched == null) Log.d(TAG, "mv: none $audioId")
            else Log.d(TAG, "mv: resolved $audioId -> $matched")
            remember(audioId, matched)
            if (matched == null) onMiss(Miss.NONE)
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
        if (USE_PRISM_PIPELINE) {
            mvIdFor(song, PREFETCH_MV_RESOLVE_TIMEOUT_MS) ?: return
            prism?.prefetch(song, PRISM_MAX_HEIGHT, { true })
            return
        }
        // A prefetch is out of the listener's way, so it may wait longer for
        // the catalogue search than the player's own lookup does.
        if (resolveTimeoutLogged.compareAndSet(false, true)) {
            Log.d(
                TAG,
                "mv: prefetch resolve timeout ${PREFETCH_MV_RESOLVE_TIMEOUT_MS}ms " +
                    "(foreground ${MV_RESOLVE_TIMEOUT_MS}ms)",
            )
        }
        val musicVideo = mvIdFor(song, PREFETCH_MV_RESOLVE_TIMEOUT_MS) ?: return
        loop?.prefetch(musicVideo)
    }

    /** The highlight loop for [song], or the reason there is none. Never throws. */
    internal suspend fun search(song: Song): SearchResult {
        if (!YT_VIDEO_ID.matches(song.videoId)) return SearchResult(null, Miss.NONE)
        if (!allowed(song)) return SearchResult(null, Miss.BLOCKED)
        if (USE_PRISM_PIPELINE) {
            val pipeline = prism ?: return SearchResult(null, Miss.BLOCKED)
            var mvMiss: Miss? = null
            val musicVideo = mvIdFor(song, MV_RESOLVE_TIMEOUT_MS) { mvMiss = it }
                ?: return SearchResult(null, mvMiss ?: Miss.NONE)
            val outcome = pipeline.fetchOutcome(song, PRISM_MAX_HEIGHT, { true })
            val art = outcome.artwork ?: return SearchResult(null, outcome.miss.toMiss())
            return SearchResult(art, Miss.NONE)
        }
        val pipeline = loop ?: return SearchResult(null, Miss.BLOCKED)
        val musicVideo = mvIdFor(song) ?: return SearchResult(null, Miss.NONE)
        val clip = pipeline.find(musicVideo) ?: return SearchResult(null, Miss.NONE)
        val file = clip.file ?: return SearchResult(null, Miss.NONE)
        return SearchResult(
            CanvasArtwork(
                url = Uri.fromFile(file).toString(),
                title = song.title,
                artist = song.artist,
                album = song.albumName,
                source = CanvasSource.BITCHORD,
            ),
            Miss.NONE,
        )
    }

    private fun PrismClips.Miss.toMiss(): Miss = when (this) {
        PrismClips.Miss.NONE -> Miss.NONE
        PrismClips.Miss.STILL -> Miss.STILL
        PrismClips.Miss.NETWORK -> Miss.NETWORK
        PrismClips.Miss.BLOCKED -> Miss.BLOCKED
    }

    private val YT_VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** Container types [ClipFetcher] can cut: it reads a fragmented MP4's `sidx`. */
    private val MP4_MIME = listOf("mp4", "avc1", "av01")

    /** The tallest picture worth cutting: a highlight is shown small. */
    private const val STREAM_MAX_HEIGHT = 480

    /** Prism's ladder, capped the same way: the highlight is shown small. */
    private const val PRISM_MAX_HEIGHT = 480

    /** Clients to ask for a stream before giving up on an MP4 for this track. */
    private const val MAX_STREAM_TRIES = 4

    /** Unanswered resolves in a row before a track is left alone for a while. */
    private const val TIMEOUT_STREAK_LIMIT = 3

    /** How long that quiet period lasts. */
    private const val TIMEOUT_PAUSE_MS = 10L * 60 * 1000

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
