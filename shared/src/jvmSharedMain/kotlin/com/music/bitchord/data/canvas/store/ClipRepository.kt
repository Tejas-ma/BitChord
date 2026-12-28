package com.music.bitchord.data.canvas.store

import com.music.bitchord.data.canvas.prism.ClipLimits
import com.music.bitchord.data.canvas.prism.ClipRow
import com.music.bitchord.data.canvas.prism.NoClip
import com.music.bitchord.data.canvas.prism.otherParts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    /** Why there is none ([NoClip]'s name), on a miss found by the Prism pipeline. */
    val why: String? = null,
    /** The clip's stream height and itag, once Prism's fetch has cut it. */
    val height: Int = 0,
    val itag: Int = 0,
    val cropX: Float = 0.5f,
    val refined: Boolean = false,
    /** When the row was written: a miss is asked again after Prism's recheck period. */
    val checkedAt: Long = 0L,
)

/**
 * The highlight loop cache: clip files plus a small JSON index.
 *
 * Two kinds of miss are remembered, which matters more than the hits. Most
 * tracks have no usable video, and without negative caching every visit to such
 * a track pays for a watch-page fetch, a storyboard download and a scoring pass
 * to learn the same thing again. A miss expires so a track that gains a real
 * video later is not refused forever.
 *
 * Prism's rule is kept: only a "no usable loop" reason is stored. A network,
 * timeout, stream or player error is a fact about the moment, not about the
 * track, and the pipeline never writes it here.
 *
 * The file cache has a hard byte ceiling and evicts by last use. It is kept
 * separate from Media3's `SimpleCache`: these are standalone clips the app may
 * seek in and share, not network responses being replayed.
 */
class ClipRepository(
    private val dir: File,
    private val maxBytes: Long = 160L * 1024 * 1024,
    // Prism's CLIP_RECHECK_MS: a "no loop" is asked again after a week (a video
    // may have been posted since), while a loop that was found stays.
    private val negativeTtlMs: Long = 7L * 24 * 60 * 60 * 1000,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    @Serializable
    private data class Entry(
        val videoId: String,
        /** The clip's own video id, when the row names one (Prism's rows key on the song, not the video). */
        val clipVideoId: String? = null,
        val fileName: String? = null,
        val startMs: Long = 0,
        val endMs: Long = 0,
        val found: Boolean = false,
        val savedAtMs: Long = 0,
        val usedAtMs: Long = 0,
        /** Prism's row: why there is no loop, and the clip's framing once there is one. */
        val why: String? = null,
        val height: Int = 0,
        val itag: Int = 0,
        val cropX: Float = 0.5f,
        val barLeft: Float = 0f,
        val barTop: Float = 0f,
        val barRight: Float = 0f,
        val barBottom: Float = 0f,
        val windows: String = "",
        val refined: Boolean = false,
        val videoType: String? = null,
        val picked: Boolean = false,
        val rejectedVideos: String = "",
        val prefer: String? = null,
        val crops: String = "",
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
         * Index 3 is the first written by Prism's pipeline: its files carry
         * their own `sidx`, so a player can seek and loop them by itself.
         */
        const val INDEX_VERSION = 3

        /** "Pick another part" shows the part playing and up to this many others. */
        const val MAX_OTHER_PARTS = 4
    }

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val indexFile = File(dir, "index.json")
    private val entries = ConcurrentHashMap<String, Entry>()
    private val lock = Any()

    private val _changes = MutableStateFlow(0)

    /** Goes up when the listener changes a song's clip here ("Pick another part"). */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private fun bump() {
        while (true) {
            val current = _changes.value
            if (_changes.compareAndSet(current, current + 1)) return
        }
    }

    /**
     * The song's loop as "Pick another part" shows it: the part playing first,
     * then the other good ones. Null when no loop is stored for [videoId], or
     * the loop did not come from a video (a catalogue track's still cover).
     */
    data class Parts(val videoId: String, val current: Long, val others: List<Long>) {
        val all: List<Long> get() = listOf(current) + others
    }

    fun parts(songId: String): Parts? = synchronized(lock) {
        val entry = entries[songId] ?: return null
        if (!entry.found) return null
        val video = entry.clipVideoId ?: return null
        Parts(
            videoId = video,
            current = entry.startMs,
            others = entry.windows.split(',')
                .mapNotNull { it.trim().toLongOrNull() }
                .filter { it != entry.startMs }
                .distinct()
                .take(MAX_OTHER_PARTS),
        )
    }

    /**
     * "Pick another part": the loop becomes [ClipLimits.PICK_LENGTH_MS] from
     * [startMs] of the same video, chosen by the listener. A new automatic
     * search never replaces it ([Entry.picked]), and the choice is written to
     * the same index as the rest of the clip, so it survives app restarts.
     *
     * The part playing before takes the picked one's place among the others,
     * so the listener can go back to it. False when the song has no loop.
     */
    fun pickPart(songId: String, startMs: Long): Boolean = synchronized(lock) {
        val entry = entries[songId] ?: return false
        if (!entry.found || entry.clipVideoId == null || startMs < 0) return false
        if (startMs == entry.startMs) {
            if (!entry.picked) {
                entries[songId] = entry.copy(picked = true)
                persistLocked()
                bump()
            }
            return true
        }
        val oldParts = entry.windows.split(',').mapNotNull { it.trim().toLongOrNull() }
        val others = if (startMs in oldParts) {
            oldParts.map { if (it == startMs) entry.startMs else it }
        } else {
            listOf(entry.startMs) + oldParts
        }.filter { it != startMs }.distinct()
        entries[songId] = entry.copy(
            startMs = startMs,
            endMs = startMs + ClipLimits.PICK_LENGTH_MS,
            refined = false,
            picked = true,
            windows = others.joinToString(","),
            crops = "",
            why = null,
        )
        persistLocked()
        bump()
        return true
    }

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
            return entry.toMiss()
        }
        val file = entry.fileName?.let { File(dir, it) }?.takeIf { it.isFile && it.length() > 0 }
        if (file == null) {
            // The file was evicted or removed out from under the index.
            entries.remove(videoId)
            persistLocked()
            return null
        }
        entry.copy(usedAtMs = now).let { entries[videoId] = it }
        StoredClip(
            videoId = videoId,
            file = file,
            startMs = entry.startMs,
            endMs = entry.endMs,
            found = true,
            height = entry.height,
            itag = entry.itag,
            cropX = entry.cropX,
            refined = entry.refined,
            checkedAt = entry.savedAtMs,
        )
    }

    /** The stored Prism row for [videoId], if fresh, in the shape the finder reasons about. */
    fun row(videoId: String, now: Long = clock()): ClipRow? = synchronized(lock) {
        val entry = entries[videoId] ?: return null
        if (!entry.found && now - entry.savedAtMs > negativeTtlMs) {
            entries.remove(videoId)
            persistLocked()
            return null
        }
        entry.toRow()
    }

    /** Remembers a row the Prism finder produced (a loop, or why there is none). */
    fun putRow(row: ClipRow, file: File? = null, now: Long = row.checkedAt) = synchronized(lock) {
        val old = entries[row.songId]
        // A part the listener picked is final until they pick another one: an
        // automatic search or recheck must not replace it, even if it fails.
        if (old?.picked == true && !row.picked) return@synchronized
        entries[row.songId] = Entry(
            videoId = row.songId,
            clipVideoId = row.videoId,
            fileName = if (row.videoId != null) (file?.name ?: old?.fileName?.takeIf { old.found }) else null,
            startMs = row.startMs,
            endMs = row.endMs,
            found = row.videoId != null,
            savedAtMs = now,
            usedAtMs = now,
            why = row.why.ifBlank { null },
            height = row.height,
            itag = row.itag,
            cropX = row.cropX,
            barLeft = row.barLeft,
            barTop = row.barTop,
            barRight = row.barRight,
            barBottom = row.barBottom,
            windows = row.windows,
            refined = row.refined,
            videoType = row.videoType,
            picked = row.picked,
            rejectedVideos = row.rejectedVideos,
            prefer = row.prefer,
            crops = row.crops,
        )
        trimLocked()
        persistLocked()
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
            clipVideoId = videoId,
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

    private fun Entry.toMiss() = StoredClip(
        videoId = videoId,
        file = null,
        startMs = 0,
        endMs = 0,
        found = false,
        why = why ?: NoClip.NO_VIDEO.name,
        checkedAt = savedAtMs,
    )

    private fun Entry.toRow() = ClipRow(
        songId = videoId,
        videoId = if (found) (clipVideoId ?: videoId) else null,
        why = if (found) "" else (why ?: NoClip.NO_VIDEO.name),
        videoType = videoType,
        height = height,
        itag = itag,
        startMs = startMs,
        endMs = endMs,
        cropX = cropX,
        barLeft = barLeft,
        barTop = barTop,
        barRight = barRight,
        barBottom = barBottom,
        windows = windows,
        refined = refined,
        picked = picked,
        rejectedVideos = rejectedVideos,
        prefer = prefer,
        checkedAt = savedAtMs,
        crops = crops,
    )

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
