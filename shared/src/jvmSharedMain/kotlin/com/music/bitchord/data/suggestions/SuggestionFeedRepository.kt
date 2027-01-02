package com.music.bitchord.data.suggestions

import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.HomeFeed
import com.music.bitchord.data.model.HomeShelf
import kotlinx.coroutines.delay
import java.io.File

/**
 * The signed-out suggestion feed.
 *
 * Candidates come from YouTube Music's anonymous public feeds (home, explore,
 * new releases, charts and moods), then local listening taste ranks them:
 * artists the listener plays stay near the front, skipped artists fall back,
 * and unfamiliar artists are mixed in at a steady interval. The first anonymous
 * home page's continuation token drives live scrolling; pages de-duplicate by
 * id and each page is cached on disk so the feed paints offline.
 *
 * A rate-limited or failed refresh backs off and retries. If every attempt
 * fails, the cached page is returned rather than emptying the feed.
 */
object SuggestionFeedRepository {

    private const val MAX_ATTEMPTS = 3

    private fun encode(page: SuggestionPage): String = SuggestionCache.encode(page)
    private fun decode(text: String): SuggestionPage? = SuggestionCache.decode(text)

    fun itemsFromShelves(shelves: List<HomeShelf>): List<SuggestionItem> =
        shelves.asSequence()
            .flatMap { it.items.asSequence() }
            .mapNotNull { item ->
                val videoId = item.videoId?.takeIf { it.isNotBlank() && !it.startsWith("podcast:") }
                val browseId = item.browseId?.takeIf { it.isNotBlank() }
                if (videoId != null && item.isVideo) return@mapNotNull null
                val id = videoId ?: browseId ?: return@mapNotNull null
                SuggestionItem(
                    id = id,
                    title = item.title.trim(),
                    artist = artistOf(item.subtitle),
                    kind = if (videoId != null) "song" else "collection",
                    artworkUrl = item.thumbnailUrl,
                    subtitle = item.subtitle.trim(),
                    browseId = browseId,
                )
            }
            .filter { it.title.isNotBlank() }
            .distinctBy { it.id }
            .toList()

    private fun artistOf(subtitle: String): String =
        subtitle.substringBefore(" • ").substringBefore(" · ").trim()

    /**
     * Loads the first suggestion page. [fetchPage] returns the anonymous feed;
     * tests substitute it. A fresh cached page is used unless [refresh] is set.
     */
    suspend fun load(
        cacheFile: File,
        refresh: Boolean = false,
        taste: SuggestionTaste = SuggestionTaste(),
        recentlyShown: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        sleep: suspend (Long) -> Unit = { delay(it) },
        fetchPage: suspend () -> Result<HomeFeed> = { YtMusicRepository.anonymousSuggestionPage() },
    ): SuggestionPage {
        val cached = runCatching {
            cacheFile.takeIf { it.isFile }?.readText()?.let(::decode)
        }.getOrNull()
        if (!refresh && cached != null && cached.items.isNotEmpty() && !SuggestionCache.isStale(cached, nowMs)) {
            return cached
        }
        val fetch = fetchWithBackoff(sleep) { fetchPage() }
        val feed = fetch.getOrNull()
        if (feed == null) {
            TrackLog.w("SuggestionFeed", "Anonymous suggestion feed failed after retries; using cache")
            return cached ?: SuggestionPage(fetchedAtMs = 0L)
        }
        val candidates = itemsFromShelves(feed.shelves)
        val ranked = SuggestionRanker.rank(candidates, taste, recentlyShown)
        val page = SuggestionPage(
            items = ranked,
            continuation = feed.continuation,
            fetchedAtMs = nowMs,
        )
        runCatching {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(encode(page))
        }
        TrackLog.d(
            "SuggestionFeed",
            "Anonymous suggestion page: ${feed.shelves.size} shelves, ${candidates.size} candidates, " +
                "${ranked.size} ranked, continuation=${feed.continuation != null}",
        )
        return page
    }

    /**
     * Appends the next page of suggestions. Returns [page] unchanged when the
     * feed is exhausted or the request fails; the continuation is only kept
     * when the page added something new.
     */
    suspend fun loadMore(
        page: SuggestionPage,
        cacheFile: File,
        taste: SuggestionTaste = SuggestionTaste(),
        nowMs: Long = System.currentTimeMillis(),
        sleep: suspend (Long) -> Unit = { delay(it) },
        fetchMore: suspend (String) -> Result<HomeFeed> = {
            YtMusicRepository.anonymousMoreFeed(it)
        },
    ): SuggestionPage {
        val token = page.continuation ?: return page
        val feed = fetchWithBackoff(sleep) { fetchMore(token) }.getOrNull() ?: return page
        val fresh = SuggestionRanker.rank(itemsFromShelves(feed.shelves), taste)
        val merged = SuggestionRanker.mergePages(page.items, fresh)
        if (merged.size == page.items.size) {
            return page.copy(continuation = null)
        }
        val next = page.copy(items = merged, continuation = feed.continuation, fetchedAtMs = nowMs)
        runCatching {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(encode(next))
        }
        return next
    }

    private suspend fun <T> fetchWithBackoff(
        sleep: suspend (Long) -> Unit,
        block: suspend () -> Result<T>,
    ): Result<T> {
        var last: Result<T> = Result.failure(IllegalStateException("No attempt made"))
        for (attempt in 0 until MAX_ATTEMPTS) {
            last = runCatching { block() }.getOrElse { Result.failure(it) }
            if (last.isSuccess) return last
            if (attempt < MAX_ATTEMPTS - 1) {
                val wait = SuggestionCache.backoffDelayMs(attempt)
                TrackLog.w("SuggestionFeed", "Suggestion fetch failed (attempt ${attempt + 1}); waiting ${wait}ms", null)
                sleep(wait)
            }
        }
        return last
    }
}
