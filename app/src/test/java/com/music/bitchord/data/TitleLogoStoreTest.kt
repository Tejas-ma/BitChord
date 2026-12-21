package com.music.bitchord.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleLogoStoreTest {

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2)
    private val gif87a = "GIF87a".encodeToByteArray() + byteArrayOf(1, 2)
    private val gif89a = "GIF89a".encodeToByteArray() + byteArrayOf(1, 2)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0)

    private fun tempDir(): File = Files.createTempDirectory("title-logo-test").toFile()

    @Test
    fun signatureDetectionReadsOnlyKnownImageHeaders() {
        assertEquals(LogoFormat.PNG, detectLogoFormat(png))
        assertEquals(LogoFormat.GIF, detectLogoFormat(gif87a))
        assertEquals(LogoFormat.GIF, detectLogoFormat(gif89a))
        assertNull(detectLogoFormat(jpeg))
        assertNull(detectLogoFormat(ByteArray(0)))
        assertNull(detectLogoFormat(png.copyOf(4)))
        assertNull(detectLogoFormat("GIF8".encodeToByteArray()))
    }

    @Test
    fun replacingExtensionLeavesExactlyOneFile() {
        val dir = tempDir()
        try {
            val first = replaceLogoFile(dir, "album:1", LogoFormat.PNG, png)
            assertEquals("album_1.png", File(first.path).name)
            assertFalse(first.animated)
            assertTrue(File(dir, "album_1.png").isFile)

            val second = replaceLogoFile(dir, "album:1", LogoFormat.GIF, gif89a)
            assertEquals("album_1.gif", File(second.path).name)
            assertTrue(second.animated)
            assertFalse(File(dir, "album_1.png").exists())
            assertTrue(File(dir, "album_1.gif").isFile)
            assertEquals(listOf("album_1.gif"), dir.list()!!.toList())

            val third = replaceLogoFile(dir, "album:1", LogoFormat.PNG, png)
            assertEquals("album_1.png", File(third.path).name)
            assertEquals(listOf("album_1.png"), dir.list()!!.toList())

            File(dir, "album_1.gif").writeBytes(gif87a)
            removeLogoFiles(dir, "album:1")
            assertTrue(dir.list()!!.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun gifAndPngLimitsHaveExactErrors() {
        assertNull(logoSizeError(LogoFormat.GIF, MAX_GIF_BYTES))
        assertEquals("That GIF is too large (max 8 MB).", logoSizeError(LogoFormat.GIF, MAX_GIF_BYTES + 1))
        assertNull(logoSizeError(LogoFormat.PNG, MAX_LOGO_BYTES))
        assertEquals(
            "That image is too large. Choose a PNG smaller than 16 MB.",
            logoSizeError(LogoFormat.PNG, MAX_LOGO_BYTES + 1),
        )
        assertNull(gifDimensionError(2048, 2048))
        assertEquals("That GIF is larger than 2048 px.", gifDimensionError(2049, 100))
        assertEquals("That GIF is larger than 2048 px.", gifDimensionError(100, 2049))
        assertEquals("Choose a PNG or GIF image.", gifDimensionError(0, 100))
    }

    @Test
    fun oldPersistedJsonLoadsAndDerivesAnimationFromPath() {
        val old = """
            {
              "album:p": {"path": "/data/title_logos/album_p.png", "hash": "aaa"},
              "playlist:g": {"path": "/data/title_logos/playlist_g.gif", "hash": "bbb"}
            }
        """.trimIndent()
        val loaded = parseStoredTitleLogos(old)
        assertEquals(2, loaded.size)
        assertEquals(TitleLogo("/data/title_logos/album_p.png", "aaa", false), loaded["album:p"])
        assertEquals(TitleLogo("/data/title_logos/playlist_g.gif", "bbb", true), loaded["playlist:g"])
    }

    @Test
    fun newPersistedFlagWinsAndBadRowsAreSkipped() {
        val json = """
            {
              "a": {"path": "/x/a.png", "hash": "h1", "animated": true},
              "b": {"path": "/x/b.gif", "hash": "h2", "animated": false},
              "bad": {"path": "", "hash": "h3"},
              "missing": 42
            }
        """.trimIndent()
        val loaded = parseStoredTitleLogos(json)
        assertEquals(2, loaded.size)
        assertTrue(loaded["a"]!!.animated)
        assertFalse(loaded["b"]!!.animated)
    }

    @Test
    fun oddKeysStayInsideTheLogoDirectory() {
        val dir = tempDir()
        try {
            val key = "../../a b/../c?x#y"
            val logo = replaceLogoFile(dir, key, LogoFormat.GIF, gif89a)
            val file = File(logo.path)
            assertEquals(dir.canonicalFile, file.parentFile.canonicalFile)
            assertFalse(file.name.contains('/'))
            assertFalse(file.name.contains('?'))
            assertTrue(file.isFile)
            assertNotNull(detectLogoFormat(file.readBytes()))
        } finally {
            dir.deleteRecursively()
        }
    }
}
