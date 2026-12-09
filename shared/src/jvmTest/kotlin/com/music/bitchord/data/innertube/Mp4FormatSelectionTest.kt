package com.music.bitchord.data.innertube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What [InnerTubeXResolver.selectMp4Format] does with a player response.
 *
 * The highlight cut needs a fragmented MP4 in avc1 that a decoder can start on
 * and that is not a montage: the selection is by container and codec first,
 * then by height (largest wins), then by frame rate (slowest wins), then by
 * itag (oldest wins) so one video always resolves the same way.
 */
class Mp4FormatSelectionTest {

    private fun body(vararg entries: String): String =
        "{\"streamingData\":{\"adaptiveFormats\":[" + entries.joinToString(",") + "]}}"

    private fun entry(
        itag: Int,
        mimeType: String = "video/mp4",
        codecs: String = "avc1.4d401f",
        width: Int = 854,
        height: Int = 480,
        fps: Int? = 30,
        url: String? = null,
        cipher: Boolean = false,
    ): String {
        val parts = mutableListOf(
            "\"itag\":$itag",
            "\"mimeType\":\"$mimeType\"",
            "\"codecs\":\"$codecs\"",
            "\"width\":$width",
            "\"height\":$height",
        )
        if (fps != null) parts += "\"fps\":$fps"
        if (cipher) parts += "\"signatureCipher\":\"s=abc\""
        else parts += "\"url\":\"" + (url ?: "https://example.test/$itag") + "\""
        return "{" + parts.joinToString(",") + "}"
    }

    @Test
    fun `picks the tallest avc1 mp4 that fits the height limit`() {
        val pick = InnerTubeXResolver.selectMp4Format(
            body(
                entry(137, height = 1080),
                entry(248, mimeType = "video/webm", codecs = "vp9", height = 480),
                entry(247, mimeType = "video/webm", codecs = "vp09.00.10.08", height = 480),
                entry(136, height = 720),
                entry(135, height = 480),
                entry(18, codecs = "avc1.42001E", height = 360),
            ),
            maxHeight = 480,
        )

        assertEquals(135, pick!!.itag)
        assertEquals(480, pick.height)
        assertEquals("video/mp4", pick.mimeType)
    }

    @Test
    fun `prefers the slowest frame rate at the chosen height`() {
        val pick = InnerTubeXResolver.selectMp4Format(
            body(
                entry(135, height = 480, fps = 30),
                entry(134, height = 480, fps = 25),
                entry(133, height = 480, fps = 60),
            ),
            maxHeight = 480,
        )

        assertEquals(134, pick!!.itag)
        assertEquals(25, pick.fps)
    }

    @Test
    fun `breaks a height and frame-rate tie on the lowest itag`() {
        val pick = InnerTubeXResolver.selectMp4Format(
            body(
                entry(300, height = 480, fps = 30),
                entry(135, height = 480, fps = 30),
            ),
            maxHeight = 480,
        )

        assertEquals(135, pick!!.itag)
    }

    @Test
    fun `an absent frame rate counts as thirty, so a slower format still wins`() {
        val pick = InnerTubeXResolver.selectMp4Format(
            body(
                entry(135, height = 480, fps = null),
                entry(134, height = 480, fps = 25),
            ),
            maxHeight = 480,
        )

        assertEquals(134, pick!!.itag)
    }

    @Test
    fun `a ciphered or non-avc1 format is no pick at all`() {
        assertNull(
            InnerTubeXResolver.selectMp4Format(
                body(entry(135, height = 480, cipher = true)),
                maxHeight = 480,
            ),
        )
        assertNull(
            InnerTubeXResolver.selectMp4Format(
                body(entry(248, mimeType = "video/webm", codecs = "vp9", height = 480)),
                maxHeight = 480,
            ),
        )
        assertNull(
            InnerTubeXResolver.selectMp4Format(
                body(entry(137, height = 1080)),
                maxHeight = 480,
            ),
        )
        assertNull(InnerTubeXResolver.selectMp4Format("{\"playabilityStatus\":{}}", 480))
    }
}
