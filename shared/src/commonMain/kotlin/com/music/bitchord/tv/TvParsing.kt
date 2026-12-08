package com.music.bitchord.tv

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Turns InnerTube browse/search/player responses into the five-field cards a
 * TV shelf draws.
 *
 * The response shapes are deeply nested and change between clients, so this
 * walks the tree for the two renderers that carry rows — `musicTwoRowItemRenderer`
 * (shelves) and `musicResponsiveListItemRenderer` (lists and search) — rather
 * than binding a fixed path. A row with no id is dropped: a card that cannot
 * open anything is worse than a shorter shelf.
 *
 * Nothing here touches a platform API, so the same code is compiled for the
 * JVM (and covered by the fast tests) and for tvOS.
 */
object TvParsing {

    /** The shelf in [root], using [fallbackTitle] when the response has no header. */
    fun shelf(root: JsonObject, fallbackTitle: String): TvShelf {
        val header = root.walk()
            .firstOrNull { it.obj("musicHeaderRenderer") != null }
            ?.obj("musicHeaderRenderer")
            ?.obj("title")
            ?.text()
            ?.takeIf { it.isNotBlank() }
        return TvShelf(
            title = header ?: fallbackTitle,
            items = itemsIn(root),
            artworkUrl = headerRenderer(root)?.firstArtwork(),
            logoUrl = headerRenderer(root)?.firstLogo(),
        )
    }

    /** Every card in [root], classified by what it points at. */
    fun itemsIn(root: JsonObject): List<TvItem> = root.walk()
        .flatMap { node ->
            val list = node.obj("musicResponsiveListItemRenderer")
            val twoRow = node.obj("musicTwoRowItemRenderer")
            listOfNotNull(
                list?.let(::listItem),
                twoRow?.let(::twoRowItem),
            )
        }
        .distinctBy { it.type to it.id }
        .toList()

    fun search(root: JsonObject): TvSearchResults {
        val items = itemsIn(root)
        return TvSearchResults(
            songs = items.filter { it.type == TvItemType.TRACK || it.type == TvItemType.VIDEO },
            albums = items.filter { it.type == TvItemType.ALBUM },
            artists = items.filter { it.type == TvItemType.ARTIST },
            playlists = items.filter { it.type == TvItemType.PLAYLIST },
        )
    }

    /**
     * The best audio-only progressive URL in a player response.
     *
     * Only entries that carry a direct `url` are considered; a cipher-only
     * format is left to the caller to treat as "no loop", because deciphering
     * belongs to the player, not the shelf.
     */
    fun audioUrl(root: JsonObject): String? = root.walk()
        .firstOrNull { it.obj("streamingData") != null }
        ?.obj("streamingData")
        ?.arr("adaptiveFormats")
        ?.mapNotNull { it as? JsonObject }
        ?.filter { (it.str("mimeType") ?: "").startsWith("audio/") }
        ?.filter { it.str("url") != null }
        ?.maxByOrNull { it.str("bitrate")?.toLongOrNull() ?: 0L }
        ?.str("url")

    /** `bitchord://play|open/<type>/<id>` from a Top Shelf action or a URL open. */
    fun deepLink(url: String): TvDeepLink? {
        val prefix = "bitchord://"
        if (!url.startsWith(prefix, ignoreCase = true)) return null
        val parts = url.substring(prefix.length).split('/')
        if (parts.size < 3) return null
        val play = when (parts[0].lowercase()) {
            "play" -> true
            "open" -> false
            else -> return null
        }
        val type = when (parts[1].lowercase()) {
            "track" -> TvItemType.TRACK
            "video" -> TvItemType.VIDEO
            "album" -> TvItemType.ALBUM
            "artist" -> TvItemType.ARTIST
            "playlist" -> TvItemType.PLAYLIST
            else -> return null
        }
        val id = parts[2].substringBefore('?').takeIf { it.isNotBlank() } ?: return null
        return TvDeepLink(play = play, type = type, id = id)
    }

    // ── rows ─────────────────────────────────────────────────────────────

    private fun listItem(renderer: JsonObject): TvItem? {
        val flex = renderer.arr("flexColumns") ?: return null
        val title = flex.firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")
            ?.text()
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val subtitle = flex.drop(1)
            .mapNotNull { column ->
                (column as? JsonObject)
                    ?.obj("musicResponsiveListItemFlexColumnRenderer")
                    ?.obj("text")
                    ?.text()
                    ?.takeIf { it.isNotBlank() }
            }
            .joinToString(" • ")

        val videoId = renderer.obj("playlistItemData")?.str("videoId")
            ?: renderer.firstWatchVideoId()
        val browseId = renderer.firstBrowseId()
        val id = videoId ?: browseId ?: return null
        val type = when {
            videoId != null -> TvItemType.TRACK
            else -> typeForBrowseId(browseId)
        }
        return TvItem(
            id = id,
            type = type,
            title = title,
            subtitle = subtitle,
            artworkUrl = renderer.firstArtwork(),
        )
    }

    private fun twoRowItem(renderer: JsonObject): TvItem? {
        val title = renderer.obj("title")?.text()?.takeIf { it.isNotBlank() } ?: return null
        val subtitle = renderer.obj("subtitle")?.text().orEmpty()
        val videoId = renderer.obj("navigationEndpoint")
            ?.obj("watchEndpoint")
            ?.str("videoId")
            ?: renderer.firstWatchVideoId()
        val browseId = renderer.obj("navigationEndpoint")
            ?.obj("browseEndpoint")
            ?.str("browseId")
            ?: renderer.firstBrowseId()
        val id = videoId ?: browseId ?: return null
        val type = if (videoId != null) TvItemType.TRACK else typeForBrowseId(browseId)
        return TvItem(
            id = id,
            type = type,
            title = title,
            subtitle = subtitle,
            artworkUrl = renderer.firstArtwork(),
        )
    }

    /** Browse ids are namespaced: `MPRE…` releases, `VL…` playlists, `UC…` channels. */
    private fun typeForBrowseId(browseId: String?): TvItemType = when {
        browseId == null -> TvItemType.ARTIST
        browseId.startsWith("MPRE") -> TvItemType.ALBUM
        browseId.startsWith("VL") || browseId.startsWith("MPLA") -> TvItemType.PLAYLIST
        else -> TvItemType.ARTIST
    }

    // ── tree helpers ─────────────────────────────────────────────────────

    private fun JsonElement.walk(): Sequence<JsonObject> = sequence {
        when (val node = this@walk) {
            is JsonObject -> {
                yield(node)
                for (value in node.values) yieldAll(value.walk())
            }
            is JsonArray -> for (entry in node) yieldAll(entry.walk())
            else -> Unit
        }
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.text(): String {
        str("simpleText")?.let { return it }
        val runs = arr("runs") ?: return ""
        return runs.mapNotNull { (it as? JsonObject)?.str("text") }.joinToString("")
    }

    private fun JsonObject.firstWatchVideoId(): String? = walk()
        .mapNotNull { it.obj("watchEndpoint")?.str("videoId") }
        .firstOrNull()

    private fun JsonObject.firstBrowseId(): String? = walk()
        .mapNotNull { it.obj("browseEndpoint")?.str("browseId") }
        .firstOrNull()

    /**
     * The header of a release or playlist page, whichever renderer names it.
     *
     * An album page answers with `musicDetailHeaderRenderer`, a playlist with
     * `musicResponsiveHeaderRenderer`, and a curated mix with
     * `musicVisualHeaderRenderer`; all three carry the artwork the TV header
     * wants, and a plain shelf carries none of them.
     */
    private fun headerRenderer(root: JsonObject): JsonObject? = root.walk()
        .firstNotNullOfOrNull { node ->
            HEADER_RENDERERS.firstNotNullOfOrNull { key -> node.obj(key) }
        }

    /** A title drawn as artwork, when the header has one instead of text. */
    private fun JsonObject.firstLogo(): String? = walk()
        .mapNotNull { it.obj("logo") }
        .mapNotNull { logo -> logo.firstArtwork() }
        .firstOrNull()

    private val HEADER_RENDERERS = listOf(
        "musicDetailHeaderRenderer",
        "musicResponsiveHeaderRenderer",
        "musicVisualHeaderRenderer",
    )

    private fun JsonObject.firstArtwork(): String? = walk()
        .mapNotNull { node ->
            node.arr("thumbnails")
                ?.mapNotNull { (it as? JsonObject)?.str("url") }
                ?.lastOrNull()
        }
        .firstOrNull()
}
