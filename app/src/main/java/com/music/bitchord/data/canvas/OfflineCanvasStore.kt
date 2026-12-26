package com.music.bitchord.data.canvas

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.Http
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.download.Downloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

@Serializable
internal data class OfflineCanvasEntry(
    val scope: String,
    val dir: String,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val source: String = CanvasSource.OTHER.name,
    /** Paths relative to the entry directory, e.g. `square/playlist.m3u8`. */
    val squarePath: String? = null,
    val tallPath: String? = null,
    val refs: Set<String> = emptySet(),
    val bytes: Long = 0L,
    val savedAtMs: Long = 0L,
)

@Serializable
internal data class OfflineCanvasState(
    val entries: Map<String, OfflineCanvasEntry> = emptyMap(),
    /** Downloaded song id -> entry scope. */
    val refs: Map<String, String> = emptyMap(),
)

/**
 * Locally saved animated covers for downloaded songs.
 *
 * One entry is shared by every song that resolves to the same album artwork:
 * album-level providers (Apple, m8tec, Tidal, the community index) key on
 * album + artist, while per-track providers (Spotify Canvas, BitChord's own
 * highlight) key on the track id. Each entry owns a directory holding the
 * square and tall HLS renditions (or a single MP4), and is deleted when the
 * last downloaded song referencing it is removed.
 */
object OfflineCanvasStore {

    private const val TAG = "OfflineCanvasStore"
    private const val PREFS = "offline_canvas"
    private const val KEY_STATE = "state_v1"
    private const val ROOT = "offline-canvas"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private lateinit var prefs: SharedPreferences
    @Volatile private var rootDir: File? = null

    private val lock = Any()
    @Volatile private var state = OfflineCanvasState()
    private val _version = MutableStateFlow(0L)
    /** Bumped whenever entries change, so the Downloads page can refresh its storage line. */
    val version: StateFlow<Long> = _version

    private val client by lazy {
        Http.client.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun init(context: Context) {
        val app = context.applicationContext
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        rootDir = File(app.filesDir, ROOT)
        state = runCatching {
            json.decodeFromString(OfflineCanvasState.serializer(), prefs.getString(KEY_STATE, null) ?: "{}")
        }.getOrDefault(OfflineCanvasState())
        _version.value = _version.value + 1
    }

    /** A locally saved canvas for [song], if one belongs to it or its album. */
    fun artworkFor(song: Song): CanvasArtwork? {
        if (!::prefs.isInitialized) return null
        val snapshot = synchronized(lock) {
            val scope = state.refs[song.videoId] ?: albumScope(song.albumName, song.artist)
            scope?.let { state.entries[it] }
        } ?: return null
        return snapshot.toArtwork()
    }

    fun artworkForAlbum(album: String?, artist: String?): CanvasArtwork? {
        if (!::prefs.isInitialized) return null
        val scope = albumScope(album, artist) ?: return null
        val entry = synchronized(lock) { state.entries[scope] } ?: return null
        return entry.toArtwork()
    }

    fun totalBytes(): Long = synchronized(lock) { state.entries.values.sumOf { it.bytes } }

    fun hasCanvas(song: Song): Boolean = artworkFor(song) != null

    /**
     * Save [artwork] beside the downloaded song [song]. [extraIds] are any
     * other ids the download is recorded under (a video and its catalogue
     * track), so deleting either one releases this song's reference.
     */
    suspend fun saveForSong(
        context: Context,
        song: Song,
        artwork: CanvasArtwork,
        extraIds: Set<String> = emptySet(),
    ): Boolean = withContext(Dispatchers.IO) {
        if (!::prefs.isInitialized) init(context)
        val ids = (setOf(song.videoId) + extraIds).filter { it.isNotBlank() }.toSet()
        val scope = scopeFor(song, artwork)

        // Another song on the same album already saved this artwork: just add
        // the reference instead of downloading it again.
        val existing = synchronized(lock) { state.entries[scope] }
        if (existing != null && existing.toArtwork() != null) {
            addRefs(scope, ids)
            return@withContext true
        }

        val squareUrl = artwork.url.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: return@withContext false
        val tallUrl = artwork.portraitUrl
            ?.takeIf { it.startsWith("http", ignoreCase = true) && it != squareUrl }

        val root = rootDir ?: File(context.applicationContext.filesDir, ROOT).also { rootDir = it }
        val dirName = sha256(scope).take(16)
        val tmp = File(root, "$dirName.tmp")
        tmp.deleteRecursively()
        if (!tmp.mkdirs()) return@withContext false

        var squarePath: String? = null
        var tallPath: String? = null
        var bytes = 0L
        try {
            runCatching { downloadRendition(tmp, "square", squareUrl) }
                .onSuccess { (path, size) -> squarePath = path; bytes += size }
                .onFailure { Log.d(TAG, "square rendition failed: ${it.message}") }
            if (tallUrl != null) {
                runCatching { downloadRendition(tmp, "tall", tallUrl) }
                    .onSuccess { (path, size) -> tallPath = path; bytes += size }
                    .onFailure { Log.d(TAG, "tall rendition failed: ${it.message}") }
            }
            if (squarePath == null && tallPath == null) {
                tmp.deleteRecursively()
                return@withContext false
            }
            val target = File(root, dirName)
            target.deleteRecursively()
            if (!tmp.renameTo(target)) {
                tmp.deleteRecursively()
                return@withContext false
            }
            val entry = OfflineCanvasEntry(
                scope = scope,
                dir = dirName,
                title = artwork.title ?: song.title,
                artist = artwork.artist ?: song.artist,
                album = artwork.album ?: song.albumName,
                source = artwork.source.name,
                squarePath = squarePath,
                tallPath = tallPath,
                refs = ids,
                bytes = bytes,
                savedAtMs = System.currentTimeMillis(),
            )
            synchronized(lock) {
                val entries = state.entries + (scope to entry)
                val refs = state.refs.toMutableMap().apply { ids.forEach { put(it, scope) } }
                state = state.copy(entries = entries, refs = refs)
                persistLocked()
            }
            _version.value = _version.value + 1
            Log.d(TAG, "saved canvas for '${song.title}' (${bytes}B)")
            true
        } catch (cancelled: CancellationException) {
            tmp.deleteRecursively()
            throw cancelled
        } catch (failure: Exception) {
            tmp.deleteRecursively()
            Log.d(TAG, "could not save canvas: ${failure.message}")
            false
        }
    }

    /** Drop references held by removed downloads; delete an entry when its last reference goes. */
    fun release(videoIds: Collection<String>) {
        if (!::prefs.isInitialized || videoIds.isEmpty()) return
        val idSet = videoIds.toSet()
        synchronized(lock) {
            val scopes = idSet.mapNotNull { state.refs[it] }.toSet()
            if (scopes.isEmpty()) return
            val entries = state.entries.toMutableMap()
            val refs = state.refs.toMutableMap().apply { idSet.forEach { remove(it) } }
            for (scope in scopes) {
                val entry = entries[scope] ?: continue
                val remaining = entry.refs - idSet
                if (remaining.isEmpty()) {
                    entries.remove(scope)
                    rootDir?.let { File(it, entry.dir).deleteRecursively() }
                } else {
                    entries[scope] = entry.copy(refs = remaining)
                }
            }
            state = state.copy(entries = entries, refs = refs)
            persistLocked()
        }
        _version.value = _version.value + 1
    }

    data class FetchSummary(
        val saved: Int = 0,
        val skipped: Int = 0,
        val failed: Int = 0,
        val blocked: Boolean = false,
    )

    /**
     * Optional catch-up: find and save animated covers for songs already on
     * the device. Follows the download network setting and the animated-cover
     * cellular rule; a failure on one song never stops the rest.
     */
    suspend fun fetchMissingForDownloaded(
        context: Context,
        songs: List<Song>? = null,
    ): FetchSummary = withContext(Dispatchers.IO) {
        if (!::prefs.isInitialized) init(context)
        val list = songs ?: Downloads.getDownloadedSongs(context)
        if (!AppSettings.animatedCanvas.value && !AppSettings.canvasEnabled.value) {
            return@withContext FetchSummary(skipped = list.size)
        }
        if (!CanvasRepository.networkAllowedForDownload()) return@withContext FetchSummary(blocked = true)
        var saved = 0
        var skipped = 0
        var failed = 0
        for (song in list) {
            if (artworkFor(song) != null) {
                skipped++
                continue
            }
            val artwork = runCatching { CanvasRepository.canvasFor(song) }.getOrNull()
            if (artwork == null || artwork.url.startsWith("file:", ignoreCase = true)) {
                if (artwork == null) failed++ else skipped++
                continue
            }
            val aliasIds = runCatching {
                Downloads.savedAliasesFor(song.videoId)
            }.getOrDefault(emptySet())
            if (saveForSong(context, song, artwork, aliasIds)) saved++ else failed++
        }
        FetchSummary(saved, skipped, failed)
    }

    private fun addRefs(scope: String, ids: Set<String>) {
        synchronized(lock) {
            val entry = state.entries[scope] ?: return
            val entries = state.entries + (scope to entry.copy(refs = entry.refs + ids))
            val refs = state.refs.toMutableMap().apply { ids.forEach { put(it, scope) } }
            state = state.copy(entries = entries, refs = refs)
            persistLocked()
        }
        _version.value = _version.value + 1
    }

    private fun persistLocked() {
        prefs.edit().putString(KEY_STATE, json.encodeToString(OfflineCanvasState.serializer(), state)).apply()
    }

    private fun scopeFor(song: Song, artwork: CanvasArtwork): String =
        if (artwork.source == CanvasSource.SPOTIFY || artwork.source == CanvasSource.BITCHORD) {
            "song|${song.videoId}"
        } else {
            albumScope(song.albumName ?: artwork.album, song.artist ?: artwork.artist)
                ?: "song|${song.videoId}"
        }

    private fun albumScope(album: String?, artist: String?): String? {
        if (album.isNullOrBlank() || artist.isNullOrBlank()) return null
        return "album|${album.normalizeForMatch()}|${artist.normalizeForMatch()}"
    }

    private fun OfflineCanvasEntry.toArtwork(): CanvasArtwork? {
        val root = rootDir ?: return null
        val entryDir = File(root, dir)
        val square = squarePath?.let { File(entryDir, it) }?.takeIf { it.isFile }
        val tall = tallPath?.let { File(entryDir, it) }?.takeIf { it.isFile }
        val primary = square ?: tall ?: return null
        val fallback = listOfNotNull(square, tall).firstOrNull { it != primary }
        return CanvasArtwork(
            url = Uri.fromFile(primary).toString(),
            fallbackUrl = fallback?.let { Uri.fromFile(it).toString() },
            title = title,
            artist = artist,
            album = album,
            source = runCatching { CanvasSource.valueOf(source) }.getOrDefault(CanvasSource.OTHER),
            portraitUrl = tall?.let { Uri.fromFile(it).toString() },
        )
    }

    /**
     * Fetch one rendition into `root/sub`: an HLS playlist and its segments, or
     * a single progressive file. Returns (relative path, bytes written).
     */
    private fun downloadRendition(root: File, sub: String, url: String): Pair<String, Long> {
        val subDir = File(root, sub)
        if (!subDir.mkdirs()) error("Could not create canvas directory")
        val clean = url.substringBefore('?').lowercase(Locale.ROOT)
        val isHls = clean.endsWith(".m3u8")
        return if (isHls) downloadHls(subDir, sub, url) else downloadDirect(subDir, sub, url)
    }

    private fun downloadHls(dir: File, sub: String, url: String): Pair<String, Long> {
        fun fetchBytes(target: String): ByteArray {
            val request = Request.Builder().url(target).header("User-Agent", CANVAS_UA).build()
            return client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("HLS request failed (HTTP ${response.code})")
                response.body?.bytes() ?: error("Empty canvas response")
            }
        }
        val playlist = String(fetchBytes(url), Charsets.UTF_8)
        if (!playlist.startsWith("#EXTM3U")) error("Invalid canvas playlist")
        if (playlist.contains("#EXT-X-KEY:") && !playlist.contains("METHOD=NONE")) {
            error("Encrypted canvas playlist cannot be saved")
        }
        val base = url.toHttpUrlOrNull() ?: error("Invalid canvas URL")
        // A master playlist: follow its first variant, which is the rendition
        // the server offered, into the same directory.
        if (playlist.contains("#EXT-X-STREAM-INF")) {
            val variant = playlist.lineSequence().map(String::trim)
                .dropWhile { !it.startsWith("#EXT-X-STREAM-INF") }
                .drop(1)
                .firstOrNull { it.isNotEmpty() && !it.startsWith('#') }
            if (variant != null) {
                val target = base.resolve(variant)?.toString() ?: error("Invalid canvas variant")
                dir.listFiles()?.forEach { it.deleteRecursively() }
                return downloadHls(dir, sub, target)
            }
        }
        val references = playlist.lineSequence().map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith('#') }
            .toMutableList()
        Regex("#EXT-X-MAP:.*URI=\"([^\"]+)\"").find(playlist)?.groupValues?.get(1)?.let {
            references.add(0, it)
        }
        val distinct = references.distinct()
        if (distinct.isEmpty()) error("Canvas playlist has no segments")
        val localNames = linkedMapOf<String, String>()
        var bytes = 0L
        distinct.forEachIndexed { index, remote ->
            val target = base.resolve(remote)?.toString() ?: error("Invalid canvas segment")
            val ext = remote.substringBefore('?').substringAfterLast('.', "m4s")
                .takeIf { it.length in 1..5 } ?: "m4s"
            val local = "segment-${index.toString().padStart(5, '0')}.$ext"
            val data = fetchBytes(target)
            File(dir, local).writeBytes(data)
            bytes += data.size
            localNames[remote] = local
        }
        val localPlaylist = playlist
            .replace(Regex("(URI=\")([^\"]+)(\")")) { match ->
                val mapped = localNames[match.groupValues[2]] ?: match.groupValues[2]
                match.groupValues[1] + mapped + match.groupValues[3]
            }
            .lineSequence().joinToString("\n") { line ->
                localNames[line.trim()] ?: line
            }
        File(dir, "playlist.m3u8").writeText(localPlaylist)
        bytes += File(dir, "playlist.m3u8").length()
        return "$sub/playlist.m3u8" to bytes
    }

    private fun downloadDirect(dir: File, sub: String, url: String): Pair<String, Long> {
        val ext = url.substringBefore('?').substringAfterLast('.', "mp4")
            .lowercase(Locale.ROOT)
            .takeIf { it in setOf("mp4", "webm", "mov", "m4v") } ?: "mp4"
        val request = Request.Builder().url(url).header("User-Agent", CANVAS_UA).build()
        var bytes = 0L
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Canvas download failed (HTTP ${response.code})")
            val body = response.body ?: error("Empty canvas response")
            val file = File(dir, "video.$ext")
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        bytes += read
                    }
                }
            }
        }
        if (bytes == 0L) error("Empty canvas file")
        return "$sub/video.$ext" to bytes
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
