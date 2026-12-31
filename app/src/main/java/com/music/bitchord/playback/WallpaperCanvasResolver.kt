package com.music.bitchord.playback

import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasResult
import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.canvas.YoutubeHighlightCanvas
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The live wallpaper's clip lookup, kept off the service class so it can be
 * driven in tests.
 *
 * One job runs per song id. Repeated requests for the same song — the engine
 * becoming visible, a settings change — reuse that job instead of cancelling
 * and starting again. Only a song change cancels it.
 */
internal class WallpaperCanvasResolver(
    private val scope: CoroutineScope,
    private val currentSong: () -> Song?,
    private val cached: (Song) -> CanvasArtwork?,
    private val networkAllowed: () -> Boolean,
    private val lookup: suspend (Song) -> CanvasResult,
    private val lateLookup: suspend (Song) -> CanvasArtwork?,
    /** Asks for the next cover when [failedUrl] failed to play. */
    private val nextLookup: suspend (Song, String) -> CanvasArtwork? = { _, _ -> null },
    private val publish: (String?) -> Unit,
    private val log: (String) -> Unit,
    private val timeoutMs: Long = 30_000L,
    private val waitLogsMs: List<Long> = listOf(10_000L, 20_000L),
    private val scheme: (String) -> String = ::wallpaperScheme,
    private val status: (LiveCoverStatus) -> Unit = {},
) {
    private val lock = Any()
    private var job: Job? = null
    private var jobSongId: String? = null
    private var loggedKey: String? = null
    private var publishedUrl: String? = null
    private var publishedSource: CanvasSource? = null
    private val failedUrls = HashSet<String>()

    /**
     * The queue moved to another song: cancel the old lookup but keep the last
     * frame/clip published until the new clip is ready. Publishing null here
     * flashed the fallback while the next lookup was still loading.
     */
    fun onSongChanged(newSongId: String?) {
        synchronized(lock) {
            job?.cancel()
            job = null
            jobSongId = null
            loggedKey = null
            publishedUrl = null
            publishedSource = null
            failedUrls.clear()
        }
    }

    /**
     * Asks for the current song's clip. [blocked] is a setting reason
     * ("off"/"lyrics"/"none"), or null when a lookup is allowed.
     */
    fun request(song: Song?, blocked: String?) {
        val videoId = song?.videoId
        if (blocked != null) {
            synchronized(lock) {
                job?.cancel()
                job = null
                jobSongId = null
                publishedUrl = null
                publishedSource = null
            }
            publish(null)
            status(
                when (blocked) {
                    "off" -> LiveCoverStatus.OFF
                    "lyrics" -> LiveCoverStatus.LYRICS
                    else -> LiveCoverStatus.NO_CLIP
                },
            )
            logNoCanvas(videoId, blocked)
            return
        }
        if (song == null) {
            synchronized(lock) {
                job?.cancel()
                job = null
                jobSongId = null
                publishedUrl = null
                publishedSource = null
            }
            publish(null)
            status(LiveCoverStatus.NO_CLIP)
            logNoCanvas(null, "none")
            return
        }

        val id = song.videoId
        synchronized(lock) {
            val oldId = jobSongId
            if (oldId != null && oldId != id) {
                job?.cancel()
                job = null
                jobSongId = null
                loggedKey = null
                publishedUrl = null
                publishedSource = null
                failedUrls.clear()
            }
            if (job?.isActive == true && jobSongId == id) return
        }

        val fresh = scope.launch(start = CoroutineStart.LAZY) {
            resolveAndPublish(song, id)
        }
        val accepted = synchronized(lock) {
            if (job?.isActive == true && jobSongId == id) {
                false
            } else {
                job = fresh
                jobSongId = id
                true
            }
        }
        if (!accepted) {
            fresh.cancel()
            return
        }
        fresh.invokeOnCompletion {
            synchronized(lock) { if (job === fresh) job = null }
        }
        fresh.start()
    }

    /**
     * A clip arrived after the wait ended. Show it only for the current song,
     * and never let a lower-priority YouTube clip replace a running cover.
     */
    suspend fun onClipReady(readySongId: String) {
        val current = currentSong() ?: return
        if (current.videoId != readySongId) return
        val artwork = lateLookup(current) ?: return
        if (currentSong()?.videoId != readySongId) return
        val url = clipUrl(artwork) ?: return
        if (synchronized(lock) { url == publishedUrl }) return
        if (!higherPriorityOk(artwork)) return
        publishClip(url, artwork.source)
        logCanvas(readySongId, artwork, url, late = true)
    }

    /**
     * The player error happened twice for [failedUrl]: ask the repository for
     * the next source that is not this clip and publish it for the current song.
     */
    suspend fun onClipFailed(songId: String, failedUrl: String) {
        val current = currentSong() ?: return
        if (current.videoId != songId) return
        synchronized(lock) {
            if (publishedUrl != failedUrl) return
            failedUrls += failedUrl
        }
        val artwork = nextLookup(current, failedUrl) ?: return
        if (currentSong()?.videoId != songId) return
        val url = clipUrl(artwork) ?: return
        if (url == failedUrl || url in synchronized(lock) { failedUrls }) return
        if (!higherPriorityOk(artwork)) return
        publishClip(url, artwork.source)
        logCanvas(songId, artwork, url, late = true)
    }

    /** False when a lower-priority YouTube clip would replace a cover already shown. */
    private fun higherPriorityOk(artwork: CanvasArtwork): Boolean = synchronized(lock) {
        !(artwork.source == CanvasSource.BITCHORD && publishedSource != null &&
            publishedSource != CanvasSource.BITCHORD)
    }

    private fun publishClip(url: String?, source: CanvasSource? = null) {
        synchronized(lock) {
            publishedUrl = url
            publishedSource = if (url == null) null else source
        }
        publish(url)
    }

    private suspend fun resolveAndPublish(song: Song, videoId: String) {
        val known = cached(song)
        if (known == null && !networkAllowed()) {
            publishClip(null)
            status(LiveCoverStatus.MOBILE_BLOCKED)
            logNoCanvas(videoId, "offline")
            return
        }
        status(LiveCoverStatus.LOADING)
        var answered = true
        val result = if (known != null) {
            CanvasResult(known)
        } else {
            answered = false
            val value = withWaitingLogs(videoId) {
                withTimeoutOrNull(timeoutMs) {
                    lookup(song).also { answered = true }
                }
            }
            value ?: CanvasResult(null)
        }
        if (currentSong()?.videoId != videoId) {
            logNoCanvas(videoId, "stale-song")
            return
        }
        val found = result.artwork
        val url = found?.let(::clipUrl)
        if (found == null || url == null) {
            publishClip(null)
            status(if (result.miss == YoutubeHighlightCanvas.Miss.BLOCKED) LiveCoverStatus.MOBILE_BLOCKED else LiveCoverStatus.NO_CLIP)
            val reason = when {
                !answered -> "timeout"
                result.miss == YoutubeHighlightCanvas.Miss.STILL -> "still"
                result.miss == YoutubeHighlightCanvas.Miss.NETWORK -> "network"
                result.miss == YoutubeHighlightCanvas.Miss.TIMEOUT -> "timeout"
                result.miss == YoutubeHighlightCanvas.Miss.BLOCKED -> "offline"
                else -> "none"
            }
            logNoCanvas(videoId, reason)
            return
        }
        if (!higherPriorityOk(found)) {
            logNoCanvas(videoId, "lower-priority")
            return
        }
        publishClip(url, found.source)
        logCanvas(videoId, found, url, late = false)
    }

    private suspend fun <T> withWaitingLogs(videoId: String, block: suspend () -> T): T = coroutineScope {
        val waiter = launch {
            var waited = 0L
            for (markMs in waitLogsMs) {
                val step = markMs - waited
                if (step > 0) delay(step)
                waited = markMs
                log("wallpaper: waiting for canvas $videoId ${markMs / 1000}s")
            }
        }
        try {
            block()
        } finally {
            waiter.cancel()
        }
    }

    private fun clipUrl(artwork: CanvasArtwork): String? =
        (artwork.portraitUrl ?: artwork.url).takeIf { it.isNotBlank() }

    private fun logNoCanvas(videoId: String?, reason: String) {
        val line = if (videoId == null) {
            "wallpaper: no canvas (none)"
        } else {
            "wallpaper: no canvas ($reason) for $videoId"
        }
        logOnce("$videoId|no|$reason", line)
    }

    private fun logCanvas(videoId: String, artwork: CanvasArtwork, url: String, late: Boolean) {
        val source = artwork.source.name.lowercase()
        val linkScheme = scheme(url)
        val suffix = if (late) " (late)" else ""
        val line = "wallpaper: canvas $source $linkScheme for $videoId$suffix"
        logOnce("$videoId|canvas|$source|$linkScheme|$late", line)
    }

    private fun logOnce(key: String, line: String) {
        synchronized(lock) {
            if (loggedKey == key) return
            loggedKey = key
        }
        log(line)
    }
}

internal fun wallpaperScheme(url: String): String =
    if (url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)) {
        "hls"
    } else {
        Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(url)?.groupValues?.get(1)?.lowercase() ?: "unknown"
    }
