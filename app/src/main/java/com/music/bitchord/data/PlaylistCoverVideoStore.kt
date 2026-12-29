package com.music.bitchord.data

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A custom playlist or album cover video on disk, with a hash for cache busting. */
data class PlaylistCoverVideo(
    val path: String,
    val hash: String,
)

/**
 * Video covers for playlists and albums, kept beside [PlaylistCoverStore].
 *
 * A picked video is copied into app storage so it keeps working after the
 * picker's permission expires. Videos longer than [MAX_DURATION_MS] are trimmed
 * to that length. The file is only drawn on the opened playlist or album page,
 * muted and looping; home and library cards keep the normal artwork.
 */
object PlaylistCoverVideoStore {
    const val MAX_DURATION_MS = 20_000L
    private const val PREF_NAME = "bitchord_playlist_cover_videos"
    private const val KEY_VIDEOS = "videos_json"
    private const val FOLDER = "playlist_cover_videos"

    private lateinit var appContext: Context
    private lateinit var prefs: SharedPreferences

    private val _videos = MutableStateFlow<Map<String, PlaylistCoverVideo>>(emptyMap())
    val videos = _videos.asStateFlow()

    fun init(context: Context) {
        if (this::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        load()
    }

    /** Album keys keep their namespace; playlist keys use the cover store's normal form. */
    fun keyFor(key: String): String =
        if (PlaylistCoverStore.isAlbumKey(key)) key.trim() else PlaylistCoverStore.keyFor(key)

    fun videoFor(key: String?): PlaylistCoverVideo? {
        val raw = key?.takeIf(String::isNotBlank) ?: return null
        val normalized = keyFor(raw)
        val video = _videos.value[normalized] ?: raw.trim().takeIf { it != normalized }?.let { _videos.value[it] }
        return video?.takeIf { File(it.path).isFile }
    }

    /** True when [sourceUriOrPath] looks like a video rather than an image. */
    fun isVideoSource(sourceUriOrPath: String): Boolean {
        if (!this::appContext.isInitialized) return false
        val type = runCatching {
            appContext.contentResolver.getType(Uri.parse(sourceUriOrPath))
        }.getOrNull()?.lowercase()
        if (!type.isNullOrBlank()) return type.startsWith("video/")
        val path = sourceUriOrPath.substringBefore('?').lowercase()
        return VIDEO_EXTENSIONS.any { path.endsWith(".$it") }
    }

    suspend fun setVideo(key: String, sourceUriOrPath: String): Result<PlaylistCoverVideo> =
        runCatching {
            require(this::appContext.isInitialized) { "PlaylistCoverVideoStore has not been initialised" }
            val normalized = keyFor(key)
            require(normalized.isNotBlank()) { "A playlist id is required" }
            val video = withContext(Dispatchers.IO) { writeVideo(normalized, sourceUriOrPath) }
            _videos.value = _videos.value + (normalized to video)
            persist()
            DebugLog.d("CoverVideo", "saved key=$normalized path=${video.path} hash=${video.hash}")
            video
        }

    suspend fun removeVideo(key: String): Result<Unit> = runCatching {
        val normalized = keyFor(key)
        withContext(Dispatchers.IO) {
            val stem = coverStem(normalized)
            val directory = coverDirectory()
            directory.listFiles { file -> file.name.startsWith("$stem.") }
                ?.forEach { file ->
                    if (file.exists() && !file.delete()) {
                        error("The cover video could not be deleted")
                    }
                }
        }
        _videos.value = _videos.value - normalized
        persist()
    }

    private fun writeVideo(key: String, source: String): PlaylistCoverVideo {
        val durationMs = readDuration(source)
        require(durationMs > 0L) { "The selected video could not be read" }
        val directory = coverDirectory()
        if (!directory.isDirectory && !directory.mkdirs()) {
            error("The cover folder could not be created")
        }
        val stem = coverStem(key)
        val plan = CoverVideoGeometry.writePlan(durationMs, extensionFor(source), MAX_DURATION_MS)
        val trim = plan.trim
        val extension = plan.extension
        val target = File(directory, "$stem.$extension")
        val temporary = File(directory, "$stem.$extension.tmp")
        try {
            if (trim) {
                if (temporary.exists()) temporary.delete()
                trimTo(source, temporary)
                if (target.exists() && !target.delete()) {
                    error("The old cover video could not be replaced")
                }
                check(temporary.renameTo(target)) { "The cover video could not be saved" }
            } else {
                openSource(source).use { input ->
                    temporary.outputStream().use { output -> input.copyTo(output) }
                }
                if (target.exists() && !target.delete()) {
                    error("The old cover video could not be replaced")
                }
                check(temporary.renameTo(target)) { "The cover video could not be saved" }
            }
        } finally {
            temporary.delete()
        }
        // Remove a stale file left under another extension by an earlier pick.
        directory.listFiles { file -> file.name.startsWith("$stem.") && file.name != target.name }
            ?.forEach { it.delete() }
        return PlaylistCoverVideo(target.absolutePath, sha256(target))
    }

    private fun readDuration(source: String): Long {
        val retriever = MediaMetadataRetriever()
        try {
            when {
                source.startsWith("content://") -> {
                    val descriptor = appContext.contentResolver.openAssetFileDescriptor(
                        Uri.parse(source),
                        "r",
                    ) ?: error("The selected video could not be opened")
                    descriptor.use { retriever.setDataSource(it.fileDescriptor) }
                }
                source.startsWith("file://") -> retriever.setDataSource(
                    Uri.parse(source).path ?: error("The selected video could not be opened"),
                )
                else -> retriever.setDataSource(source)
            }
            return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun trimTo(source: String, out: File) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            when {
                source.startsWith("content://") -> {
                    val descriptor = appContext.contentResolver.openAssetFileDescriptor(
                        Uri.parse(source),
                        "r",
                    ) ?: error("The selected video could not be opened")
                    descriptor.use { extractor.setDataSource(it.fileDescriptor) }
                }
                source.startsWith("file://") -> extractor.setDataSource(
                    Uri.parse(source).path ?: error("The selected video could not be opened"),
                )
                else -> extractor.setDataSource(source)
            }
            var videoTrack = -1
            for (index in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoTrack = index
                    break
                }
            }
            require(videoTrack >= 0) { "The selected file has no video track" }
            extractor.selectTrack(videoTrack)
            val format = extractor.getTrackFormat(videoTrack)
            val created = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = created
            val muxTrack = created.addTrack(format)
            // Trimming copies samples only; keep the source's rotation hint so a
            // portrait clip stored sideways still plays upright.
            runCatching { format.getInteger(MediaFormat.KEY_ROTATION) }
                .getOrNull()
                ?.let { rotation -> runCatching { created.setOrientationHint(rotation) } }
            created.start()
            val maxInput = runCatching { format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }
                .getOrDefault(1 shl 20)
                .coerceAtLeast(1 shl 16)
            val buffer = ByteBuffer.allocate(maxInput)
            val info = MediaCodec.BufferInfo()
            val maxUs = MAX_DURATION_MS * 1000L
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val timeUs = extractor.sampleTime
                if (timeUs > maxUs) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = timeUs
                info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                created.writeSampleData(muxTrack, buffer, info)
                if (!extractor.advance()) break
            }
            created.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun extensionFor(source: String): String {
        val type = runCatching {
            appContext.contentResolver.getType(Uri.parse(source))
        }.getOrNull()?.lowercase()
        return when {
            type == "video/webm" -> "webm"
            type == "video/3gpp" -> "3gp"
            type == "video/x-matroska" -> "mkv"
            type == "video/quicktime" -> "mov"
            type == "video/mp4" || type == "video/x-m4v" -> "mp4"
            else -> {
                val path = source.substringBefore('?').lowercase()
                VIDEO_EXTENSIONS.firstOrNull { path.endsWith(".$it") } ?: "mp4"
            }
        }
    }

    private fun openSource(source: String): InputStream = when {
        source.startsWith("content://") ->
            appContext.contentResolver.openInputStream(Uri.parse(source))
                ?: error("The selected video could not be opened")
        source.startsWith("file://") ->
            Uri.parse(source).path?.let(::File)?.inputStream()
                ?: error("The selected video could not be opened")
        else -> FileInputStream(File(source))
    }

    private fun coverDirectory(): File = File(appContext.filesDir, FOLDER)

    private fun coverStem(key: String): String =
        key.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "playlist" }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
    }

    private fun load() {
        val raw = prefs.getString(KEY_VIDEOS, null) ?: return
        runCatching {
            val root = JSONObject(raw)
            _videos.value = buildMap {
                root.keys().forEach { key ->
                    val entry = root.optJSONObject(key) ?: return@forEach
                    val path = entry.optString("path").takeIf(String::isNotBlank) ?: return@forEach
                    val hash = entry.optString("hash").takeIf(String::isNotBlank) ?: return@forEach
                    put(key, PlaylistCoverVideo(path, hash))
                }
            }
        }
    }

    private fun persist() {
        if (!this::prefs.isInitialized) return
        val root = JSONObject()
        _videos.value.forEach { (key, video) ->
            root.put(
                key,
                JSONObject()
                    .put("path", video.path)
                    .put("hash", video.hash),
            )
        }
        prefs.edit().putString(KEY_VIDEOS, root.toString()).apply()
    }

    private val VIDEO_EXTENSIONS = listOf("mp4", "m4v", "webm", "mkv", "mov", "3gp")
}
