package com.music.bitchord.tv

import kotlinx.serialization.Serializable

/**
 * What an Apple TV shelf row is, in the terms a remote can act on.
 *
 * Kept apart from the phone's models on purpose: a TV card is a browse target
 * or a playable track, never a queue entry, and the SwiftUI side only ever
 * needs these five fields. The same classes are produced by the Darwin client
 * and by the Top Shelf snapshot the app writes to the App Group.
 */
@Serializable
enum class TvItemType { TRACK, ALBUM, ARTIST, PLAYLIST, VIDEO }

@Serializable
data class TvItem(
    /** A YouTube Music video id for tracks, a browse id for everything else. */
    val id: String,
    val type: TvItemType,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
) {
    /** `bitchord://play/<type>/<id>` — what a Top Shelf card opens. */
    fun playUrl(): String = "bitchord://play/${type.name.lowercase()}/$id"

    /** `bitchord://open/<type>/<id>` — what a card opens without playing. */
    fun openUrl(): String = "bitchord://open/${type.name.lowercase()}/$id"
}

@Serializable
data class TvShelf(
    val title: String,
    val items: List<TvItem> = emptyList(),
    /**
     * The page's own cover art, when the response carries one: an album or a
     * playlist header has it, a plain shelf of cards does not. The TV header
     * paints it behind the title.
     */
    val artworkUrl: String? = null,
    /**
     * A title logo, when the header draws the name as artwork instead of text.
     * Null is the common case; [title] is always set either way.
     */
    val logoUrl: String? = null,
)

@Serializable
data class TvSearchResults(
    val songs: List<TvItem> = emptyList(),
    val albums: List<TvItem> = emptyList(),
    val artists: List<TvItem> = emptyList(),
    val playlists: List<TvItem> = emptyList(),
) {
    val isEmpty: Boolean
        get() = songs.isEmpty() && albums.isEmpty() &&
            artists.isEmpty() && playlists.isEmpty()
}

/** Synced lines in LRC form when the provider has them, plain text otherwise. */
@Serializable
data class TvLyrics(
    val plain: String? = null,
    val synced: String? = null,
)

/** A `bitchord://` link resolved into the item it names. */
data class TvDeepLink(
    val play: Boolean,
    val type: TvItemType,
    val id: String,
)
