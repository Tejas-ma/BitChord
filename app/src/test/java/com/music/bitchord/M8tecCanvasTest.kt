package com.music.bitchord

import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.canvas.M8tecCanvas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class M8tecCanvasTest {

    @Test
    fun `parses square and tall m3u8 urls`() {
        val art = M8tecCanvas.parse(
            """{"url":"https://cdn.example/square.m3u8","url_tall":"https://cdn.example/tall.m3u8","artist":"Artist","album":"Album","isCached":false}""",
            "Song", "Artist", "Album",
        )
        assertNotNull(art)
        assertEquals("https://cdn.example/square.m3u8", art!!.url)
        assertEquals("https://cdn.example/tall.m3u8", art.portraitUrl)
        assertEquals("https://cdn.example/tall.m3u8", art.fallbackUrl)
        assertEquals(CanvasSource.APPLE, art.source)
    }

    @Test
    fun `falls back to tall when square is missing`() {
        val art = M8tecCanvas.parse(
            """{"url":null,"url_tall":"https://cdn.example/tall.m3u8","artist":"Artist","album":"Album"}""",
            "Song", "Artist", "Album",
        )
        assertNotNull(art)
        assertEquals("https://cdn.example/tall.m3u8", art!!.url)
        assertNull(art.fallbackUrl)
    }

    @Test
    fun `rejects missing urls and malformed bodies`() {
        assertNull(M8tecCanvas.parse("""{"url":null,"url_tall":null}""", "Song", "Artist", "Album"))
        assertNull(M8tecCanvas.parse("not json", "Song", "Artist", "Album"))
    }

    @Test
    fun `a parsed result must match the requested album`() {
        val art = M8tecCanvas.parse(
            """{"url":"https://cdn.example/square.m3u8","artist":"Other Artist","album":"Other Album"}""",
            "Song", "Artist", "Album",
        )
        assertNotNull(art)
        assertEquals(false, art!!.matches("Song", "Artist", "Album"))
    }
}
