package com.music.bitchord.data.canvas.store

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A highlight loop, or a remembered absence of one. */
data class StoredClip(
    val videoId: String,
    /** The standalone MP4, for [found] entries whose file still exists. */
    val file: File?,
    val startMs: Long,
    val endMs: Long,
    val found: Boolean,
)

/**
 * The highlight loop cache: clip files plus a small JSON index.
 *
 * Two kinds of miss are remembered, which matters more than the hits. Most
 * tracks have no usable video (an art track, a static upload, a video whose
 * storyboard is all fades), and without negative caching every visit to such a
 * track pays for a watch-page fetch, a storyboard download and a scoring pass
 * to learn the same thing again. A miss expires after [negativeTtlMs] so a
 * track that gains a real video later is not refused forever.
 *
 * The file cache has a hard byte ceiling and evicts by last use. It is kept
 * separate from Media3's `SimpleCache`: these are standalone clips the app
 * may seek in and share, not network responses being replayed.
 */
class ClipRepository(
    private val dir: File,
    private val maxBytes: Long = 160L * 1024 * 1024,
    // A "none" answer is retried once a day: a track that gains a real video
    // later should not be refused for a week, and a daily retry is cheap
    // enough that the common case — most tracks have no loop — stays quiet.
    private val negativeTtlMs: Long = 24L * 60 * 60 * 1000,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    @Serializable
    private data class Entry(
        val videoId: String,
        val fileName: String? = null,
        val startMs: Long = 0,
        val endMs: Long = 0,
        val found: Boolean = false,
        val savedAtMs: Long = 0,
        val usedAtMs: Long = 0,
    )

    @Serializable
    private data class IndexFile(
        val version: Int = 1,
        val entries: List<Entry> = emptyList(),
    )

    private companion object {
        /**
         * Bumped when a stored clip stops being what this build can play.
         *
         * Index 2 is the first written after clips began being remuxed to
         * start at zero; everything before it holds a cut with no index of
         * its own and nothing to seek back to, so it is thrown away once and
         * cut again rather than played broken forever.
         */
        const val INDEX_VERSION = 2
    }

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val indexFile = File(dir, "index.json")
    private val entries = ConcurrentHashMap<String, Entry>()
    private val lock = Any()

    init {
        runCatching { dir.mkdirs() }
        load()
    }

    /** The clip for [videoId], including a still-fresh negative answer. */
    fun get(videoId: String): StoredClip? = synchronized(lock) {
        val entry = entries[videoId] ?: return null
        val now = clock()
        if (!entry.found) {
            if (now - entry.savedAtMs > negativeTtlMs) {
                entries.remove(videoId)
                persistLocked()
                return null
            }
            return StoredClip(videoId, null, 0, 0, found = false)
        }
        val file = entry.fileName?.let { File(dir, it) }?.takeIf { it.isFile && it.length() > 0 }
        if (file == null) {
            // The file was evicted or removed out from under the index.
            entries.remove(videoId)
            persistLocked()
            return null
        }
        entry.copy(usedAtMs = now).let { entries[videoId] = it }
        StoredClip(videoId, file, entry.startMs, entry.endMs, found = true)
    }

    /** Remembers a realised clip, writing its bytes first and the index second. */
    fun saveHit(videoId: String, bytes: ByteArray, startMs: Long, endMs: Long): File? = synchronized(lock) {
        if (bytes.isEmpty()) return null
        runCatching { dir.mkdirs() }
        val file = File(dir, "$videoId.mp4")
        val written = runCatching {
            val temp = File(dir, "$videoId.part")
            temp.writeBytes(bytes)
            if (file.exists()) file.delete()
            temp.renameTo(file) || temp.copyTo(file, overwrite = true).let { temp.delete(); true }
        }
        if (written.getOrDefault(false).not()) return null
        val now = clock()
        entries[videoId] = Entry(
            videoId = videoId,
            fileName = file.name,
            startMs = startMs,
            endMs = endMs,
            found = true,
            savedAtMs = now,
            usedAtMs = now,
        )
        trimLocked()
        persistLocked()
        file.takeIf { it.isFile }
    }

    /** Remembers that [videoId] has no usable highlight. */
    fun saveMiss(videoId: String) = synchronized(lock) {
        val now = clock()
        entries[videoId] = Entry(videoId = videoId, found = false, savedAtMs = now, usedAtMs = now)
        evictExpiredLocked(now)
        persistLocked()
    }

    /** Forgets everything, clips included. */
    fun clear() = synchronized(lock) {
        entries.clear()
        runCatching { indexFile.delete() }
        runCatching { dir.listFiles()?.forEach { if (it.name != indexFile.name) it.delete() } }
    }

    /** Total size of the clip files, for diagnostics. */
    fun sizeBytes(): Long = runCatching {
        dir.listFiles()?.filter { it.isFile && it.extension == "mp4" }?.sumOf { it.length() } ?: 0L
    }.getOrDefault(0L)

    private fun load() {
        val body = runCatching { indexFile.takeIf { it.isFile }?.readText() }.getOrNull() ?: return
        val parsed = runCatching { json.decodeFromString<IndexFile>(body) }.getOrNull() ?: return
        if (parsed.version < INDEX_VERSION) {
            // An older build's clips: regenerated below by whatever plays next.
            parsed.entries.forEach { entry -> entry.fileName?.let { File(dir, it).delete() } }
            runCatching { indexFile.delete() }
            return
        }
        parsed.entries.forEach { entries[it.videoId] = it }
        evictExpiredLocked(clock())
    }

    private fun persistLocked() {
        runCatching {
            val body = json.encodeToString(IndexFile(version = INDEX_VERSION, entries = entries.values.toList()))
            val temp = File(dir, "index.json.part")
            temp.writeText(body)
            temp.renameTo(indexFile) || temp.copyTo(indexFile, overwrite = true).let { temp.delete(); true }
        }
    }

    private fun evictExpiredLocked(now: Long) {
        entries.values.filter { !it.found && now - it.savedAtMs > negativeTtlMs }
            .forEach { entries.remove(it.videoId) }
    }

    private fun trimLocked() {
        var total = sizeBytes()
        if (total <= maxBytes) return
        entries.values
            .filter { it.found }
            .sortedBy { it.usedAtMs }
            .forEach { entry ->
                if (total <= maxBytes) return
                val file = entry.fileName?.let { File(dir, it) }
                val size = file?.length() ?: 0L
                runCatching { file?.delete() }
                entries.remove(entry.videoId)
                total -= size
            }
    }
}
