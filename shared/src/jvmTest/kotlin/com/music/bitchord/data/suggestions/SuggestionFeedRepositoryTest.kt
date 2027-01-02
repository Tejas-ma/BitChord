package com.music.bitchord.data.suggestions

import com.music.bitchord.data.model.HomeFeed
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuggestionFeedRepositoryTest {

    private fun item(id: String, title: String, artist: String) = ShelfItem(
        title = title,
        subtitle = artist,
        thumbnailUrl = null,
        videoId = id,
        browseId = null,
    )

    private fun shelf(vararg items: ShelfItem) = HomeShelf(title = "Mix", items = items.toList())

    private fun tempFile(): File =
        File(Files.createTempDirectory("suggest-cache").toFile(), "suggestions.json")

    @Test
    fun shelvesBecomeDeduplicatedSuggestionItemsWithoutVideos() = runBlocking {
        val shelves = listOf(
            shelf(
                item("a", "Song A", "Artist A"),
                item("a", "Song A again", "Artist A"),
                ShelfItem("Video", "Artist", null, videoId = "v", browseId = null, isVideo = true),
                item("podcast:1", "Episode", "Show"),
                ShelfItem("Album", "Artist", null, videoId = null, browseId = "MPREb1"),
            ),
        )
        val items = SuggestionFeedRepository.itemsFromShelves(shelves)
        assertEquals(listOf("a", "MPREb1"), items.map { it.id })
        assertEquals("song", items[0].kind)
        assertEquals("collection", items[1].kind)
        assertEquals("Artist A", items[0].artist)
    }

    @Test
    fun loadRanksByLocalTasteAndCaches() = runBlocking {
        val cache = tempFile()
        val shelves = listOf(
            shelf(
                item("a", "A", "Skipped"),
                item("b", "B", "Loved"),
                item("c", "C", "Loved"),
            ),
        )
        val taste = SuggestionTaste(
            artistPlays = mapOf("loved" to 10),
            artistSkips = mapOf("skipped" to 8),
        )
        var givenUp = 0
        val page = SuggestionFeedRepository.load(
            cacheFile = cache,
            taste = taste,
            nowMs = 1_000L,
            fetchPage = { givenUp++; Result.success(HomeFeed(shelves, continuation = "next")) },
        )
        assertEquals(1, givenUp)
        assertEquals(listOf("b", "c", "a"), page.items.map { it.id })
        assertEquals("next", page.continuation)
        assertTrue(cache.isFile)

        // Within its lifetime it reads the cache and asks nobody.
        val cached = SuggestionFeedRepository.load(
            cacheFile = cache,
            nowMs = 2_000L,
            fetchPage = { error("should not fetch") },
        )
        assertEquals(page.items, cached.items)
        assertEquals("next", cached.continuation)
    }

    @Test
    fun failedRefreshFallsBackToCacheAfterBackoff() = runBlocking {
        val cache = tempFile()
        val cachedPage = SuggestionPage(
            items = listOf(SuggestionItem("a", "A", "Artist")),
            continuation = null,
            fetchedAtMs = 1_000L,
        )
        cache.writeText(SuggestionCache.encode(cachedPage))
        val waits = ArrayList<Long>()
        val page = SuggestionFeedRepository.load(
            cacheFile = cache,
            refresh = true,
            nowMs = 1_000L + 30 * 60 * 60 * 1000L,
            sleep = { waits += it },
            fetchPage = { Result.failure(IllegalStateException("429")) },
        )
        assertEquals(cachedPage.items, page.items)
        assertEquals(listOf(1_000L, 2_000L), waits)
    }

    @Test
    fun loadMoreMergesDeDuplicatesAndDropsExhaustedContinuation() = runBlocking {
        val cache = tempFile()
        val page = SuggestionPage(
            items = listOf(SuggestionItem("1", "One", "A"), SuggestionItem("2", "Two", "B")),
            continuation = "tok",
            fetchedAtMs = 1_000L,
        )
        val next = SuggestionFeedRepository.loadMore(
            page = page,
            cacheFile = cache,
            nowMs = 2_000L,
            fetchMore = {
                Result.success(
                    HomeFeed(
                        shelves = listOf(shelf(item("2", "Two", "B"), item("3", "Three", "C"))),
                        continuation = "tok2",
                    ),
                )
            },
        )
        assertEquals(listOf("1", "2", "3"), next.items.map { it.id })
        assertEquals("tok2", next.continuation)

        val empty = SuggestionFeedRepository.loadMore(
            page = next,
            cacheFile = cache,
            fetchMore = {
                Result.success(
                    HomeFeed(
                        shelves = listOf(shelf(item("1", "One", "A"))),
                        continuation = "tok3",
                    ),
                )
            },
        )
        assertNull(empty.continuation)
        assertEquals(next.items, empty.items)
    }

    @Test
    fun loadMoreFailsQuietlyAndKeepsPage() = runBlocking {
        val cache = tempFile()
        val page = SuggestionPage(
            items = listOf(SuggestionItem("1", "One", "A")),
            continuation = "tok",
            fetchedAtMs = 1_000L,
        )
        val result = SuggestionFeedRepository.loadMore(
            page = page,
            cacheFile = cache,
            sleep = {},
            fetchMore = { Result.failure(IllegalStateException("offline")) },
        )
        assertNotNull(result)
        assertEquals(page, result)
    }
}
