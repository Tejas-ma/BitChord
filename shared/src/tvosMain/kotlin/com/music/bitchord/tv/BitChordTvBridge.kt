package com.music.bitchord.tv

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Everything the Apple TV app and the Top Shelf extension need from shared
 * code, in one Swift-friendly object.
 *
 * Suspend functions bridge to Swift as `async throws`; the shelf snapshot is
 * plain Kotlin/JSON so both processes agree on the format without a protobuf
 * or a database.
 */
class BitChordTvBridge {

    private val client = InnerTubeTvClient()
    private val json = Json { ignoreUnknownKeys = true }

    /** Home shelf, built from the same WEB_REMIX browse the phone uses. */
    suspend fun home(): TvShelf = client.browse("FEmusic_home", "Home")

    /** Explore: new releases, charts and moods, flattened into one shelf. */
    suspend fun explore(): TvShelf = client.browse("FEmusic_explore", "Explore")

    /** A saved playlist, album or artist page by browse id. */
    suspend fun page(browseId: String, title: String): TvShelf =
        client.browse(browseId, title)

    /** Saved music: the listener's own library, as the phone's Library tab shows it. */
    suspend fun library(): TvShelf = client.browse("FEmusic_library_landing", "Library")

    /**
     * An album or playlist page: header cover art, title logo when there is
     * one, and the release's or list's rows.
     */
    suspend fun detail(browseId: String, title: String): TvShelf =
        client.browse(browseId, title)

    suspend fun search(query: String): TvSearchResults = client.search(query)

    /** A playable audio URL, or null when the format is cipher-only. */
    suspend fun streamUrl(videoId: String): String? = client.streamUrl(videoId)

    suspend fun lyrics(title: String, artist: String, durationSeconds: Int? = null): TvLyrics? =
        client.lyrics(title, artist, durationSeconds)

    /**
     * Publishes what the app is showing so the Top Shelf extension can draw it
     * without a network call or a launch.
     */
    fun publishShelf(shelves: List<TvShelf>) {
        runCatching { TvStorage.saveShelfSnapshot(json.encodeToString(shelves)) }
    }

    /**
     * Publishes the cards the Top Shelf draws, and nothing else.
     *
     * The extension gets a short launch window and no network, so it is handed
     * exactly the five fields a card needs rather than the shelves behind them.
     */
    fun publishTopShelf(items: List<TvItem>) {
        runCatching { TvStorage.saveItemsSnapshot(json.encodeToString(items)) }
    }

    /** The Top Shelf cards the app last published; empty until it publishes once. */
    fun topShelfItems(): List<TvItem> = TvStorage.itemsSnapshot()
        ?.let { stored -> runCatching { json.decodeFromString<List<TvItem>>(stored) }.getOrNull() }
        .orEmpty()

    /** The snapshot the app last published; empty until it publishes once. */
    fun shelfSnapshot(): List<TvShelf> = TvStorage.shelfSnapshot()
        ?.let { stored -> runCatching { json.decodeFromString<List<TvShelf>>(stored) }.getOrNull() }
        .orEmpty()

    /** A `bitchord://play|open/<type>/<id>` link from a Top Shelf card. */
    fun deepLink(url: String): TvDeepLink? = TvParsing.deepLink(url)

    /** Resolves a link's item into the card the UI opens. */
    suspend fun itemFor(link: TvDeepLink): TvItem? = when (link.type) {
        TvItemType.TRACK, TvItemType.VIDEO -> TvItem(
            id = link.id,
            type = link.type,
            title = "",
        )
        else -> page(link.id, fallbackTitleFor(link.type)).items
            .firstOrNull { it.id == link.id }
    }

    /** Whether this build can share storage with the extension. */
    fun sharedStorageAvailable(): Boolean = TvStorage.shared

    fun close() = client.close()

    private fun fallbackTitleFor(type: TvItemType): String = when (type) {
        TvItemType.ALBUM -> "Album"
        TvItemType.ARTIST -> "Artist"
        TvItemType.PLAYLIST -> "Playlist"
        TvItemType.TRACK, TvItemType.VIDEO -> "Track"
    }
}
