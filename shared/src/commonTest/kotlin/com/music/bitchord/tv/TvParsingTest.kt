package com.music.bitchord.tv

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The parsing the tvOS client and the Top Shelf snapshot both depend on. */
class TvParsingTest {

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private val shelfResponse = json(
        """
        {
          "header": { "musicHeaderRenderer": { "title": { "runs": [ { "text": "Quick Picks" } ] } } },
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [
                { "tabRenderer": { "content": { "sectionListRenderer": { "contents": [
                  { "itemSectionRenderer": { "contents": [
                    { "musicTwoRowItemRenderer": {
                        "title": { "runs": [ { "text": "Album B" } ] },
                        "subtitle": { "runs": [ { "text": "Artist B" } ] },
                        "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb123" } },
                        "thumbnailRenderer": { "musicThumbnailRenderer": { "thumbnail": {
                          "thumbnails": [ { "url": "https://img/small" }, { "url": "https://img/large" } ]
                        } } }
                    } }
                  ] } }
                ] } } } }
              ]
            }
          }
        }
        """.trimIndent(),
    )

    private val searchResponse = json(
        """
        {
          "contents": {
            "searchResultsRenderer": {
              "tabs": [
                { "tabRenderer": { "content": { "sectionListRenderer": { "contents": [
                  { "itemSectionRenderer": { "contents": [
                    { "musicResponsiveListItemRenderer": {
                        "flexColumns": [
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Song A" } ] } } },
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Artist A" }, { "text": " \u2022 " }, { "text": "Album A" } ] } } }
                        ],
                        "playlistItemData": { "videoId": "vid1" },
                        "thumbnail": { "musicThumbnailRenderer": { "thumbnail": {
                          "thumbnails": [ { "url": "https://img/song" } ]
                        } } }
                    } },
                    { "musicTwoRowItemRenderer": {
                        "title": { "runs": [ { "text": "Artist C" } ] },
                        "subtitle": { "runs": [ { "text": "Artist" } ] },
                        "navigationEndpoint": { "browseEndpoint": { "browseId": "UCartist" } }
                    } }
                  ] } }
                ] } } } }
              ]
            }
          }
        }
        """.trimIndent(),
    )

    @Test
    fun `a shelf takes its header and classifies its cards`() {
        val shelf = TvParsing.shelf(shelfResponse, fallbackTitle = "Home")
        assertEquals("Quick Picks", shelf.title)
        assertEquals(1, shelf.items.size)
        val album = shelf.items.single()
        assertEquals(TvItemType.ALBUM, album.type)
        assertEquals("MPREb123", album.id)
        assertEquals("Album B", album.title)
        assertEquals("Artist B", album.subtitle)
        assertEquals("https://img/large", album.artworkUrl)
    }

    @Test
    fun `a response without a header keeps the caller's title`() {
        val shelf = TvParsing.shelf(json("{}"), fallbackTitle = "Explore")
        assertEquals("Explore", shelf.title)
        assertTrue(shelf.items.isEmpty())
    }

    @Test
    fun `search splits songs from artists and drops id-less rows`() {
        val results = TvParsing.search(searchResponse)
        assertEquals(listOf("vid1"), results.songs.map { it.id })
        assertEquals("Song A", results.songs.single().title)
        assertEquals("Artist A • Album A", results.songs.single().subtitle)
        assertEquals(TvItemType.ARTIST, results.artists.single().type)
        assertTrue(results.albums.isEmpty())
        assertTrue(results.playlists.isEmpty())
    }

    @Test
    fun `the highest-bitrate audio-only format wins`() {
        val player = json(
            """
            { "streamingData": { "adaptiveFormats": [
              { "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": "128000", "url": "https://a/low" },
              { "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": "256000", "url": "https://a/high" },
              { "mimeType": "video/mp4", "bitrate": "900000", "url": "https://a/video" },
              { "mimeType": "audio/mp4", "bitrate": "300000", "signatureCipher": "c=1" }
            ] } }
            """.trimIndent(),
        )
        assertEquals("https://a/high", TvParsing.audioUrl(player))
    }

    @Test
    fun `a cipher-only player response resolves to no url`() {
        val player = json(
            """{ "streamingData": { "adaptiveFormats": [
                { "mimeType": "audio/mp4", "bitrate": "128000", "signatureCipher": "c=1" }
            ] } }""",
        )
        assertNull(TvParsing.audioUrl(player))
    }

    @Test
    fun `deep links resolve play and open for every item type`() {
        assertEquals(TvDeepLink(true, TvItemType.TRACK, "vid1"), TvParsing.deepLink("bitchord://play/track/vid1"))
        assertEquals(
            TvDeepLink(false, TvItemType.PLAYLIST, "VL123"),
            TvParsing.deepLink("bitchord://open/playlist/VL123?src=shelf"),
        )
        assertEquals(TvDeepLink(true, TvItemType.ALBUM, "MPRE1"), TvParsing.deepLink("bitchord://play/album/MPRE1"))
        assertNull(TvParsing.deepLink("https://example.com/play/track/vid1"))
        assertNull(TvParsing.deepLink("bitchord://play/song/vid1"))
        assertNull(TvParsing.deepLink("bitchord://play/track/"))
    }

    @Test
    fun `cards build the urls the Top Shelf actions use`() {
        val item = TvItem(id = "vid1", type = TvItemType.TRACK, title = "Song")
        assertEquals("bitchord://play/track/vid1", item.playUrl())
        assertEquals("bitchord://open/track/vid1", item.openUrl())
    }
}
