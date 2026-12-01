package com.music.bitchord.data.discord

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DiscordArtworkTest {

    @AfterTest
    fun tearDown() = DiscordArtwork.clear()

    @Test
    fun `public https cover passes through`() {
        val url = "https://lh3.googleusercontent.com/cover=w480-h480"
        assertEquals(url, DiscordArtwork.forSong(url))
    }

    @Test
    fun `old youtube maxres cover falls back to the copy every video has`() {
        val url = "https://i.ytimg.com/vi/abc/maxresdefault.jpg"
        assertEquals(
            "https://i.ytimg.com/vi/abc/hqdefault.jpg",
            DiscordArtwork.forSong(url),
        )
    }

    @Test
    fun `local file cover is omitted when nothing hosts it`() {
        assertNull(DiscordArtwork.forSong("file:///data/cache/embedded_art/cover.img", "file:///data/cache/embedded_art/cover.img"))
        assertNull(DiscordArtwork.forSong("content://media/external/audio/media/42/albumart", "content://media/external/audio/media/42/albumart"))
    }

    @Test
    fun `a hosted local cover is returned by its art key`() {
        DiscordArtwork.remember("content://media/external/audio/media/42/albumart", "https://cdn.example/cover.jpg")
        assertEquals(
            "https://cdn.example/cover.jpg",
            DiscordArtwork.forSong("content://media/external/audio/media/42/albumart", "content://media/external/audio/media/42/albumart"),
        )
        // The same cover asked again with only the artwork field still resolves.
        assertEquals(
            "https://cdn.example/cover.jpg",
            DiscordArtwork.forSong("content://media/external/audio/media/42/albumart"),
        )
    }

    @Test
    fun `a non-http registration is rejected`() {
        DiscordArtwork.remember("key", "file:///tmp/cover.png")
        assertNull(DiscordArtwork.forSong(null, "key"))
        DiscordArtwork.remember("key", "https://cdn.example/cover.jpg")
        DiscordArtwork.remember("key", null)
        assertNull(DiscordArtwork.forSong(null, "key"))
    }

    @Test
    fun `no artwork is no asset`() {
        assertNull(DiscordArtwork.forSong(null))
        assertNull(DiscordArtwork.forSong("   "))
    }
}
