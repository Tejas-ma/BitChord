package com.music.bitchord.data.suggestions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SuggestionRankerTest {

    private fun item(id: String, artist: String, kind: String = "song") =
        SuggestionItem(id = id, title = "Title $id", artist = artist, kind = kind)

    @Test
    fun rankPushesSkippedArtistDown() {
        val taste = SuggestionTaste(
            artistPlays = mapOf("loved" to 10, "meh" to 5),
            artistSkips = mapOf("meh" to 6),
            likedArtists = setOf("loved"),
        )
        val ranked = SuggestionRanker.rank(
            listOf(item("a", "meh"), item("b", "loved"), item("c", "loved")),
            taste,
        )
        assertEquals(listOf("b", "c", "a"), ranked.map { it.id })
    }

    @Test
    fun rankDeduplicatesById() {
        val ranked = SuggestionRanker.rank(
            listOf(item("a", "x"), item("a", "x"), item("b", "y")),
            SuggestionTaste(),
        )
        assertEquals(listOf("a", "b"), ranked.map { it.id })
    }

    @Test
    fun rankMixesNewArtistsIntoTheKnownOnes() {
        val taste = SuggestionTaste(artistPlays = mapOf("known" to 3))
        val candidates = (1..10).map { item("k$it", "known") } +
            (1..3).map { item("n$it", "new$it") }
        val ranked = SuggestionRanker.rank(candidates, taste, noveltyEvery = 5)
        assertEquals(13, ranked.size)
        // Index 5 (after five known items) is the first new artist.
        assertEquals("n1", ranked[5].id)
        assertEquals("n2", ranked[10].id)
    }

    @Test
    fun recentlyShownGoToTheBack() {
        val taste = SuggestionTaste(artistPlays = mapOf("a" to 5, "b" to 3, "c" to 1))
        val ranked = SuggestionRanker.rank(
            listOf(item("1", "a"), item("2", "b"), item("3", "c")),
            taste,
            recentlyShown = setOf("1"),
        )
        assertEquals(listOf("2", "3", "1"), ranked.map { it.id })
    }

    @Test
    fun mergePagesSkipsRepeatsAcrossContinuation() {
        val existing = listOf(item("1", "a"), item("2", "b"))
        val next = listOf(item("2", "b"), item("3", "c"))
        assertEquals(listOf("1", "2", "3"), SuggestionRanker.mergePages(existing, next).map { it.id })
    }

    @Test
    fun tasteUpdateAccumulatesSignals() {
        val taste = SuggestionRanker.updateTaste(
            SuggestionTaste(artistPlays = mapOf("a" to 1)),
            playedArtists = mapOf("A" to 2, "b" to 1),
            skippedArtists = mapOf("c" to 1),
            likedArtists = listOf("D"),
            searchedArtists = listOf("E"),
        )
        assertEquals(3, taste.artistPlays["a"])
        assertEquals(1, taste.artistPlays["b"])
        assertEquals(1, taste.artistSkips["c"])
        assertTrue("d" in taste.likedArtists)
        assertTrue("e" in taste.searchedArtists)
    }

    @Test
    fun cacheRoundTripsAndDetectsStaleData() {
        val page = SuggestionPage(
            items = listOf(item("1", "a")),
            continuation = "next",
            fetchedAtMs = 1_000L,
        )
        val decoded = SuggestionCache.decode(SuggestionCache.encode(page))
        assertEquals(page, decoded)
        assertTrue(SuggestionCache.isStale(decoded!!, nowMs = 1_000L + 25 * 60 * 60 * 1000L))
        assertTrue(!SuggestionCache.isStale(page, nowMs = 1_000L + 60_000L))
        assertEquals(30_000L, SuggestionCache.backoffDelayMs(1, retryAfterSeconds = 30))
    }
}
