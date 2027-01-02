package com.music.bitchord.data

import android.content.Context
import com.music.bitchord.data.podcast.PodcastEpisode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.security.MessageDigest

/**
 * Device-local podcast state: followed shows, downloaded episodes and listening
 * positions. Kept out of music history and recommendations. Followed shows,
 * downloads and resume positions survive restarts and work signed out.
 */
object PodcastStore {

    data class EpisodeState(
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val updatedAtMs: Long = 0L,
    )

    private val prefsLock = Any()
    private var appContext: Context? = null
    private val stateLock = Any()

    private val _followed = MutableStateFlow<Set<String>>(emptySet())
    val followed: StateFlow<Set<String>> = _followed.asStateFlow()

    private val _downloaded = MutableStateFlow<Map<String, String>>(emptyMap())
    val downloaded: StateFlow<Map<String, String>> = _downloaded.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, EpisodeState>>(emptyMap())
    val progress: StateFlow<Map<String, EpisodeState>> = _progress.asStateFlow()

    private val _episodes = MutableStateFlow<Map<String, PodcastEpisode>>(emptyMap())
    val episodes: StateFlow<Map<String, PodcastEpisode>> = _episodes.asStateFlow()

    /** Caches episode metadata (show notes, transcript link, chapters) by id. */
    fun rememberEpisodes(episodes: List<PodcastEpisode>) {
        if (episodes.isEmpty()) return
        val next = _episodes.value.toMutableMap()
        episodes.forEach { next[it.id] = it }
        _episodes.value = next
    }

    fun episode(id: String): PodcastEpisode? = _episodes.value[id]

    private var preferences: android.content.SharedPreferences? = null

    fun init(context: Context) {
        val app = context.applicationContext
        synchronized(prefsLock) {
            if (appContext === app && preferences != null) return
            appContext = app
            preferences = app.getSharedPreferences("podcast_state", Context.MODE_PRIVATE)
            loadLocked()
        }
    }

    private fun ensureLoaded(): android.content.SharedPreferences? {
        if (preferences != null) return preferences
        appContext?.let { init(it) }
        return preferences
    }

    private fun loadLocked() {
        val p = preferences ?: return
        val followed = p.getStringSet("followed", emptySet()).orEmpty()
        _followed.value = followed
        val downloaded = mutableMapOf<String, String>()
        val rawDownloads = p.getString("downloaded", null).orEmpty()
        rawDownloads.split('\n').forEach { line ->
            val cut = line.indexOf('\t')
            if (cut > 0) {
                val id = line.substring(0, cut)
                val path = line.substring(cut + 1)
                if (path.isNotBlank()) downloaded[id] = path
            }
        }
        _downloaded.value = downloaded
        val progress = mutableMapOf<String, EpisodeState>()
        p.getString("progress", null).orEmpty().split('\n').forEach { line ->
            val parts = line.split('\t')
            if (parts.size >= 4) {
                val id = parts[0]
                val pos = parts[1].toLongOrNull() ?: return@forEach
                val dur = parts[2].toLongOrNull() ?: 0L
                val at = parts[3].toLongOrNull() ?: 0L
                if (id.isNotBlank()) progress[id] = EpisodeState(pos, dur, at)
            }
        }
        _progress.value = progress
    }

    fun toggleFollow(showId: String) {
        if (showId.isBlank()) return
        initIfNeeded()
        val next = synchronized(stateLock) {
            val current = _followed.value
            val updated = if (showId in current) current - showId else current + showId
            _followed.value = updated
            updated
        }
        ensureLoaded()?.edit()?.putStringSet("followed", next)?.apply()
    }

    fun isFollowed(showId: String): Boolean = showId in _followed.value

    fun updateDownloaded(id: String, path: String?) {
        if (id.isBlank()) return
        initIfNeeded()
        val next = synchronized(stateLock) {
            val updated = _downloaded.value.toMutableMap()
            if (path.isNullOrBlank()) updated.remove(id) else updated[id] = path
            _downloaded.value = updated
            updated
        }
        val text = next.entries.joinToString("\n") { "${it.key}\t${it.value}" }
        ensureLoaded()?.edit()?.putString("downloaded", text)?.apply()
    }

    fun downloadedPath(context: Context?, id: String): String? {
        if (context != null) init(context)
        val path = _downloaded.value[id] ?: return null
        return path.takeIf { File(it).isFile }
    }

    /** Remembers a playhead. Ignored while the episode is closing out. */
    fun saveProgress(videoId: String, positionMs: Long, durationMs: Long, nowMs: Long = System.currentTimeMillis()) {
        val id = videoId.removePrefix("podcast:")
        if (id.isBlank() || positionMs < 0) return
        val finished = durationMs > 0 && positionMs >= durationMs - 5_000L
        initIfNeeded()
        val next = synchronized(stateLock) {
            val updated = _progress.value.toMutableMap()
            // Keep a previous listen's timestamp so Continue listening sorts
            // by the latest episode opened, not just the latest sample.
            val previous = updated[id]
            val updatedAt = previous?.updatedAtMs?.takeIf { finished } ?: nowMs
            updated[id] = EpisodeState(
                positionMs = if (finished) 0L else positionMs,
                durationMs = durationMs.coerceAtLeast(previous?.durationMs ?: 0L),
                updatedAtMs = updatedAt,
            )
            if (finished || positionMs <= 0L) {
                // Completed episodes leave Continue listening.
                if (finished) updated[id] = updated[id]!!.copy(positionMs = 0L)
            }
            _progress.value = updated
            updated
        }
        val text = next.entries.joinToString("\n") {
            "${it.key}\t${it.value.positionMs}\t${it.value.durationMs}\t${it.value.updatedAtMs}"
        }
        ensureLoaded()?.edit()?.putString("progress", text)?.apply()
    }

    /** Where playback of [videoId] should start, or null for the start. */
    fun resumePositionMs(videoId: String): Long? {
        val id = videoId.removePrefix("podcast:")
        val state = _progress.value[id] ?: return null
        if (state.positionMs <= 1_000L) return null
        if (state.durationMs > 0 && state.positionMs >= state.durationMs - 5_000L) return null
        return state.positionMs
    }

    fun markOpened(videoId: String) {
        val id = videoId.removePrefix("podcast:")
        initIfNeeded()
        val next = synchronized(stateLock) {
            val updated = _progress.value.toMutableMap()
            val old = updated[id] ?: EpisodeState()
            updated[id] = old.copy(updatedAtMs = System.currentTimeMillis())
            _progress.value = updated
            updated
        }
        val text = next.entries.joinToString("\n") {
            "${it.key}\t${it.value.positionMs}\t${it.value.durationMs}\t${it.value.updatedAtMs}"
        }
        ensureLoaded()?.edit()?.putString("progress", text)?.apply()
    }

    /** Episodes with a saved position, newest first. */
    fun continueListening(episodes: List<PodcastEpisode>): List<PodcastEpisode> {
        val states = _progress.value
        return episodes.filter { episode ->
            val state = states[episode.id] ?: return@filter false
            state.positionMs > 0L && (state.durationMs <= 0L || state.positionMs < state.durationMs - 5_000L)
        }.sortedByDescending { states[it.id]?.updatedAtMs ?: 0L }
    }

    fun downloadFile(context: Context, episode: PodcastEpisode): String? {
        init(context)
        val dir = File(context.filesDir, "podcast_downloads").apply { mkdirs() }
        val digest = MessageDigest.getInstance("SHA-1")
            .digest(episode.id.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val target = File(dir, "$digest.audio")
        if (target.isFile && target.length() > 0L) {
            updateDownloaded(episode.id, target.absolutePath)
            return target.absolutePath
        }
        val request = okhttp3.Request.Builder()
            .url(episode.audioUrl)
            .header("User-Agent", "BitChord/1.0")
            .build()
        val ok = runCatching {
            Http.transportClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use false
                val body = response.body ?: return@use false
                val temp = File(dir, "$digest.part")
                temp.outputStream().use { out -> body.byteStream().copyTo(out) }
                if (temp.length() <= 0L) {
                    temp.delete()
                    return@use false
                }
                if (target.exists()) target.delete()
                temp.renameTo(target)
            }
        }.getOrDefault(false)
        if (!ok) return null
        updateDownloaded(episode.id, target.absolutePath)
        return target.absolutePath
    }

    private fun initIfNeeded() {
        if (preferences == null) appContext?.let { init(it) }
    }
}
