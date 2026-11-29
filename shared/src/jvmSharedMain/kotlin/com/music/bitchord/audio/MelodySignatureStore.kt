package com.music.bitchord.audio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File

/**
 * The local half of humming recognition: melodies this app has already heard.
 *
 * A hum is matched from its pitch contour, and matching needs something to
 * match against. There is no melody catalogue to download and no decoder to
 * fingerprint the user's own files with, so the index is built as the app is
 * used: every successful recognition stores the contour that produced it, and
 * a later hum of the same tune is answered from this cache without a network
 * request and without opening a second microphone for lyric extraction.
 *
 * That makes the cache the offline path rather than the only path — a hum no
 * one has hummed before falls through to the lyric stage (and, where ACRCloud
 * keys are configured, to ACRCloud's matcher before that). It is deliberately
 * small, bounded and replaceable: the same tune hummed again simply moves to
 * the newest slot.
 */
class MelodySignatureStore(private val file: File? = melodySignatureFile()) {

    /** One remembered melody: which track it belonged to and what it looked like. */
    data class Memory(
        val song: RecognizedSong,
        val contour: MelodyContour,
        val learnedAt: Long,
    )

    private val lock = Any()
    private val memories = LinkedHashMap<String, Memory>()
    private var loaded = false

    /** How many melodies this install remembers. */
    val size: Int
        get() = synchronized(lock) {
            load()
            memories.size
        }

    /**
     * Files [song]'s [contour] away, so the same tune hummed again is answered
     * locally.
     *
     * Nothing is stored for an empty contour — a silent window names no tune —
     * and a track already in the cache moves to the newest position rather than
     * being stored twice.
     */
    fun remember(song: RecognizedSong, contour: MelodyContour) {
        if (contour.isEmpty || song.title.isBlank()) return
        synchronized(lock) {
            load()
            val key = keyOf(song)
            memories.remove(key)
            memories[key] = Memory(song, contour, System.currentTimeMillis())
            while (memories.size > MAX_ENTRIES) {
                val oldest = memories.keys.firstOrNull() ?: break
                memories.remove(oldest)
            }
            save()
        }
    }

    /**
     * The remembered tracks whose melody is closest to [contour], best first.
     *
     * Only [threshold] matches are returned, so a hum of something the app has
     * never heard is not answered with the least-bad tune it does know — that
     * miss is what sends the cascade on to the lyric stage.
     */
    fun recall(
        contour: MelodyContour,
        threshold: Float = MelodyContours.MATCH_THRESHOLD,
        limit: Int = 3,
    ): List<RecognizedSong> {
        if (contour.isEmpty) return emptyList()
        val known = synchronized(lock) {
            load()
            memories.values.toList()
        }
        return known
            .map { memory -> memory.song to MelodyContours.similarity(contour, memory.contour) }
            .filter { (_, score) -> score >= threshold }
            .sortedByDescending { (_, score) -> score }
            .take(limit)
            .map { (song, _) -> song }
    }

    /** Forgets every remembered melody, on disk as well as in memory. */
    fun clear() {
        synchronized(lock) {
            memories.clear()
            loaded = true
            save()
        }
    }

    /** Reads the cache from disk once; a missing or corrupt file is an empty cache. */
    private fun load() {
        if (loaded) return
        loaded = true
        val target = file ?: return
        val text = runCatching { target.takeIf(File::isFile)?.readText() }.getOrNull() ?: return
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val entries = runCatching { root["entries"]?.jsonArray }.getOrNull() ?: return
        for (element in entries) {
            val entry = runCatching { element.jsonObject }.getOrNull() ?: continue
            val title = entry.text("title") ?: continue
            val intervals = runCatching {
                entry["intervals"]?.jsonArray?.map { it.jsonPrimitive.int }
            }.getOrNull() ?: continue
            if (intervals.isEmpty()) continue
            val song = RecognizedSong(
                title = title,
                artist = entry.text("artist").orEmpty(),
                artworkUrl = entry.text("artwork"),
                shazamId = entry.text("shazamId"),
            )
            val learnedAt = runCatching { entry["learnedAt"]?.jsonPrimitive?.int }.getOrNull() ?: 0
            memories[keyOf(song)] = Memory(song, MelodyContour(intervals), learnedAt.toLong())
        }
    }

    /** Writes the cache out; a failure to write only costs the offline path. */
    private fun save() {
        val target = file ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val root = buildJsonObject {
                put("version", VERSION)
                putJsonArray("entries") {
                    memories.values.forEach { memory ->
                        addJsonObject {
                            put("title", memory.song.title)
                            put("artist", memory.song.artist)
                            memory.song.artworkUrl?.let { put("artwork", it) }
                            memory.song.shazamId?.let { put("shazamId", it) }
                            put("learnedAt", memory.learnedAt)
                            putJsonArray("intervals") {
                                memory.contour.intervals.forEach { add(it) }
                            }
                        }
                    }
                }
            }
            val temporary = File(target.parentFile, target.name + ".tmp")
            temporary.writeText(root.toString())
            if (!temporary.renameTo(target)) {
                target.delete()
                temporary.renameTo(target)
            }
        }
    }

    private fun keyOf(song: RecognizedSong): String =
        (song.title.trim() + "\u0000" + song.artist.trim()).lowercase()

    private fun kotlinx.serialization.json.JsonObject.text(key: String): String? =
        runCatching { get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim()?.ifBlank { null }

    private companion object {
        const val VERSION = 1

        /** A few dozen hums is already more than anyone needs answered offline. */
        const val MAX_ENTRIES = 64
    }
}

/**
 * Where the melody cache lives, per platform.
 *
 * Android keeps it in the app's private files directory; a desktop in the
 * user's own config directory. Null when the platform has no writable place to
 * put it, which leaves the cache in memory for this run — the offline path
 * still works, it just starts over next launch.
 */
expect fun melodySignatureFile(): File?
