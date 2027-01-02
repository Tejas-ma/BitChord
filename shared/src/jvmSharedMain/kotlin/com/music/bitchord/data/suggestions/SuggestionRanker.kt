package com.music.bitchord.data.suggestions

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

/** One suggestion card, as the feed builder produces it. */
@Serializable
data class SuggestionItem(
    val id: String,
    val title: String,
    val artist: String,
    val kind: String = "song",
    /** True when the artist is not in the local history yet. */
    val isNewArtist: Boolean = false,
    val artworkUrl: String? = null,
    val subtitle: String = "",
    val browseId: String? = null,
)

/**
 * What the device has learned about the listener. Kept on the device only:
 * plays and likes lift an artist, skips push it down, and a searched name
 * counts a little even before anything was played.
 */
@Serializable
data class SuggestionTaste(
    val artistPlays: Map<String, Int> = emptyMap(),
    val artistSkips: Map<String, Int> = emptyMap(),
    val likedArtists: Set<String> = emptySet(),
    val searchedArtists: Set<String> = emptySet(),
) {
    fun score(artist: String): Double {
        val key = normalize(artist)
        val plays = artistPlays[key]?.coerceAtMost(50)?.toDouble() ?: 0.0
        val skips = artistSkips[key]?.coerceAtMost(50)?.toDouble() ?: 0.0
        val liked = if (key in likedArtists.map(::normalize).toSet()) 2.0 else 0.0
        val searched = if (key in searchedArtists.map(::normalize).toSet()) 0.5 else 0.0
        return plays + liked + searched - skips * 1.5
    }

    val knownArtists: Set<String>
        get() = (artistPlays.keys + likedArtists + searchedArtists).map(::normalize).toSet()

    companion object {
        fun normalize(artist: String): String =
            artist.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()
    }
}

/**
 * Ranks anonymous-feed candidates by local taste.
 *
 * Ranking is deterministic given the same inputs except for where the new
 * artists are inserted, which is decided by [noveltyEvery] so the result can be
 * tested. Recently shown items are moved behind fresh ones, which is how the
 * feed rotates when it is pulled to refresh.
 */
object SuggestionRanker {

    /** How often (one in N) a new artist is mixed into the ranked list. */
    const val DEFAULT_NOVELTY_EVERY = 5

    fun rank(
        candidates: List<SuggestionItem>,
        taste: SuggestionTaste,
        recentlyShown: Set<String> = emptySet(),
        noveltyEvery: Int = DEFAULT_NOVELTY_EVERY,
    ): List<SuggestionItem> {
        val unique = candidates.distinctBy { it.id }.filter { it.id.isNotBlank() && it.title.isNotBlank() }
        // New artists are kept aside, then inserted at a steady interval so a
        // page never turns into nothing but strangers.
        val (known, freshUnknown) = unique.partition { item ->
            val artist = SuggestionTaste.normalize(item.artist)
            artist.isNotEmpty() && artist in taste.knownArtists
        }
        val rankedKnown = known.sortedByDescending { item -> score(item, taste) }
        val rotation = demoteRecent(rankedKnown, recentlyShown)
        val newArtists = freshUnknown.sortedByDescending { item -> score(item, taste) }.toMutableList()
        if (newArtists.isEmpty()) return rotation
        val every = noveltyEvery.coerceAtLeast(1)
        val out = mutableListOf<SuggestionItem>()
        val source = rotation.iterator()
        var index = 0
        while (source.hasNext() || newArtists.isNotEmpty()) {
            if (index > 0 && index % every == 0 && newArtists.isNotEmpty()) {
                out += newArtists.removeAt(0)
            } else if (source.hasNext()) {
                out += source.next()
            } else {
                out += newArtists.removeAt(0)
            }
            index++
        }
        return out
    }

    private fun score(item: SuggestionItem, taste: SuggestionTaste): Double {
        val base = taste.score(item.artist)
        val kindBonus = when (item.kind) {
            "album" -> 0.2
            "playlist" -> 0.1
            else -> 0.0
        }
        return base + kindBonus
    }

    /** Items already shown go after fresh ones, keeping their relative order. */
    private fun demoteRecent(
        ranked: List<SuggestionItem>,
        recentlyShown: Set<String>,
    ): List<SuggestionItem> =
        ranked.filterNot { it.id in recentlyShown } + ranked.filter { it.id in recentlyShown }

    /**
     * Appends [next] to [existing] while skipping repeats. Used by the
     * infinite-scroll feed as each continuation page arrives.
     */
    fun mergePages(existing: List<SuggestionItem>, next: List<SuggestionItem>): List<SuggestionItem> {
        val seen = existing.mapTo(HashSet()) { it.id }
        return existing + next.filter { seen.add(it.id) }
    }

    /** Turns play and skip counts into a [SuggestionTaste]. */
    fun updateTaste(
        previous: SuggestionTaste,
        playedArtists: Map<String, Int> = emptyMap(),
        skippedArtists: Map<String, Int> = emptyMap(),
        likedArtists: Collection<String> = emptyList(),
        searchedArtists: Collection<String> = emptyList(),
    ): SuggestionTaste {
        val plays = previous.artistPlays.toMutableMap()
        playedArtists.forEach { (artist, count) ->
            val key = SuggestionTaste.normalize(artist)
            if (key.isNotEmpty() && count > 0) plays[key] = (plays[key] ?: 0) + count
        }
        val skips = previous.artistSkips.toMutableMap()
        skippedArtists.forEach { (artist, count) ->
            val key = SuggestionTaste.normalize(artist)
            if (key.isNotEmpty() && count > 0) skips[key] = (skips[key] ?: 0) + count
        }
        return SuggestionTaste(
            artistPlays = plays,
            artistSkips = skips,
            likedArtists = previous.likedArtists + likedArtists.map(SuggestionTaste::normalize).filter { it.isNotEmpty() },
            searchedArtists = previous.searchedArtists + searchedArtists.map(SuggestionTaste::normalize).filter { it.isNotEmpty() },
        )
    }
}

/** On-disk cache for a suggestion page, so the feed can paint while offline. */
@Serializable
data class SuggestionPage(
    val items: List<SuggestionItem> = emptyList(),
    val continuation: String? = null,
    val fetchedAtMs: Long = 0L,
)

object SuggestionCache {
    private const val MAX_AGE_MS = 24 * 60 * 60 * 1000L
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(page: SuggestionPage): String = json.encodeToString(SuggestionPage.serializer(), page)

    fun decode(text: String): SuggestionPage? =
        runCatching { json.decodeFromString(SuggestionPage.serializer(), text) }.getOrNull()

    fun isStale(page: SuggestionPage, nowMs: Long = System.currentTimeMillis()): Boolean =
        page.fetchedAtMs <= 0L || nowMs - page.fetchedAtMs > MAX_AGE_MS

    /** Waits a polite time after a 429 or 503 before asking the source again. */
    fun backoffDelayMs(attempt: Int, retryAfterSeconds: Long? = null): Long {
        if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            return (retryAfterSeconds * 1000L).coerceAtMost(15 * 60_000L)
        }
        val clamped = attempt.coerceIn(0, 6)
        return (1_000L shl clamped).coerceAtMost(5 * 60_000L)
    }
}
