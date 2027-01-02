package com.music.bitchord.data

import android.content.Context
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.podcast.ApplePodcastSearch
import com.music.bitchord.data.podcast.PodcastEpisode
import com.music.bitchord.data.podcast.PodcastFeedData
import com.music.bitchord.data.podcast.PodcastIndexClient
import com.music.bitchord.data.podcast.PodcastMerge
import com.music.bitchord.data.podcast.PodcastRssParser
import com.music.bitchord.data.podcast.PodcastShow
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File

/**
 * Podcast discovery and episode feeds for the Radio tab.
 *
 * Uses Podcast Index when a key and secret are configured, then falls back to
 * Apple's podcast search. Episodes always come from each show's own RSS feed.
 * Results are cached on disk so the page paints offline, and a failed or
 * rate-limited refresh keeps the cached items on screen.
 */
object PodcastRepository {

    @Serializable
    data class Snapshot(
        val shows: List<PodcastShow> = emptyList(),
        val episodes: List<PodcastEpisode> = emptyList(),
        val categories: List<String> = emptyList(),
        val fetchedAtMs: Long = 0L,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** Apple search terms used when no Podcast Index key is set. */
    private val DISCOVERY_TERMS = listOf(
        "podcasts", "news", "comedy", "true crime", "technology", "science", "music", "history",
    )

    suspend fun load(context: Context, force: Boolean = false): Snapshot = withContext(Dispatchers.IO) {
        val cacheFile = File(context.filesDir, "podcast_feed.json")
        val cached = runCatching {
            if (cacheFile.exists()) json.decodeFromString(Snapshot.serializer(), cacheFile.readText()) else null
        }.getOrNull()
        val now = System.currentTimeMillis()
        if (!force && cached != null && cached.shows.isNotEmpty() && now - cached.fetchedAtMs < STALE_MS) {
            return@withContext cached
        }
        val key = AppSettings.podcastIndexKey.value
        val secret = AppSettings.podcastIndexSecret.value
        val shows = if (key.isNotBlank() && secret.isNotBlank()) {
            PodcastIndexClient.trending(key, secret, 24).ifEmpty {
                PodcastIndexClient.search("podcast", key, secret, 24)
            }
        } else {
            discoverWithApple()
        }
        if (shows.isEmpty()) {
            // Keep whatever we had instead of emptying the screen.
            return@withContext cached ?: Snapshot()
        }
        val mergedShows = PodcastMerge.mergeShows(shows)
        val episodes = fetchEpisodes(mergedShows.take(MAX_RSS_SHOWS))
        val snapshot = Snapshot(
            shows = mergedShows,
            episodes = PodcastMerge.mergeEpisodes(episodes),
            categories = mergedShows.flatMap { it.categories }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .take(24),
            fetchedAtMs = now,
        )
        PodcastStore.rememberEpisodes(snapshot.episodes)
        runCatching { cacheFile.writeText(json.encodeToString(Snapshot.serializer(), snapshot)) }
        snapshot
    }

    private fun discoverWithApple(): List<PodcastShow> =
        DISCOVERY_TERMS.flatMap { term -> ApplePodcastSearch.search(term, 8) }
            .let(PodcastMerge::mergeShows)

    private suspend fun fetchEpisodes(shows: List<PodcastShow>): List<PodcastEpisode> = coroutineScope {
        shows.map { show ->
            async { show.feedUrl?.let(::fetchFeed)?.episodes.orEmpty() }
        }.awaitAll().flatten()
    }

    /** Reads one RSS feed. Returns null on any network or parse failure. */
    fun fetchFeed(feedUrl: String): PodcastFeedData? {
        val request = Request.Builder()
            .url(feedUrl)
            .header("User-Agent", "BitChord/1.0")
            .build()
        val body = runCatching {
            Http.transportClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull() ?: return null
        return PodcastRssParser.parse(body, feedUrl)?.also { data ->
            PodcastStore.rememberEpisodes(data.episodes)
        }
    }

    /** Fetches a publisher transcript and turns it into plain text. */
    fun fetchTranscript(episode: PodcastEpisode): String? {
        val url = episode.transcriptUrl?.takeIf { it.isNotBlank() } ?: return null
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "BitChord/1.0")
            .build()
        val body = runCatching {
            Http.transportClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull() ?: return null
        return com.music.bitchord.data.podcast.PodcastTranscript.parse(body, episode.transcriptType)
            .takeIf { it.isNotBlank() }
    }

    /** Episodes as playable rows. A downloaded copy wins over the enclosure URL. */
    fun episodesAsSongs(episodes: List<PodcastEpisode>, context: Context? = null): List<Song> =
        episodes.map { episode ->
            val downloaded = PodcastStore.downloadedPath(context, episode.id)
            Song(
                videoId = "podcast:${episode.id}",
                title = episode.title,
                artist = episode.showTitle,
                thumbnailUrl = episode.artworkUrl,
                durationText = episode.durationMs?.let(::formatDuration),
                localUri = downloaded?.let {
                    android.net.Uri.fromFile(File(it)).toString()
                } ?: podcastStreamUri(episode.audioUrl),
                isPodcast = true,
            )
        }

    /**
     * Wraps an RSS enclosure URL so the player can tell it apart from YouTube
     * rows without losing track of the real address or its query string. The
     * stream resolver unwraps it and adds the podcast user agent before the
     * first request, which also keeps redirects and cleartext URLs on the
     * ordinary OkHttp path instead of the YouTube resolver.
     */
    private fun podcastStreamUri(audioUrl: String): String {
        val normalized = audioUrl.trim().let { if (it.startsWith("//")) "https:$it" else it }
        return android.net.Uri.Builder()
            .scheme("bitchord")
            .authority("podcast")
            .appendQueryParameter("u", normalized)
            .build()
            .toString()
    }

    private fun formatDuration(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val hours = total / 3600L
        val minutes = (total % 3600L) / 60L
        val seconds = total % 60L
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
        else "%d:%02d".format(minutes, seconds)
    }

    private const val STALE_MS = 30 * 60 * 1000L
    private const val MAX_RSS_SHOWS = 8
}
