package com.music.bitchord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverVideoGeometryTest {

    private data class Video(val width: Int, val height: Int, val rotation: Int, val name: String)

    private val videos = listOf(
        Video(1080, 1920, 0, "portrait"),
        Video(1920, 1080, 0, "landscape"),
        Video(1080, 1080, 0, "square"),
        Video(1920, 1080, 90, "rotated portrait"),
    )

    private val headerBounds = listOf(
        // Full-bleed header: square phone, 3:4 portrait video header, wide tablet band.
        1080 to 1080,
        1080 to 1440,
        1600 to 600,
        // Framed header: square sleeve and full-width 3:4 portrait header.
        900 to 900,
        1080 to 1440,
    )

    @Test
    fun orientationFollowsDisplayedDimensions() {
        assertTrue(CoverVideoGeometry.isPortrait(1080, 1920, 0))
        assertFalse(CoverVideoGeometry.isPortrait(1920, 1080, 0))
        assertFalse(CoverVideoGeometry.isPortrait(1080, 1080, 0))
        assertTrue(CoverVideoGeometry.isPortrait(1920, 1080, 90))
        assertFalse(CoverVideoGeometry.isPortrait(1080, 1920, 270))
        assertTrue(CoverVideoGeometry.isPortrait(1920, 1080, 270))
        assertFalse(CoverVideoGeometry.isPortrait(1920, 1080, 180))
        assertEquals(9f / 16f, CoverVideoGeometry.aspectRatio(1920, 1080, 90), 0.0001f)
    }

    @Test
    fun centerCropCoversEveryHeaderWithoutStretching() {
        for (video in videos) {
            val sourceAspect = CoverVideoGeometry.aspectRatio(video.width, video.height, video.rotation)
            for ((viewW, viewH) in headerBounds) {
                val scale = CoverVideoGeometry.centerCropScale(
                    video.width, video.height, video.rotation, viewW, viewH,
                )
                assertNotNull("${video.name} $viewW x $viewH", scale)
                scale!!
                // Uniform proportions: displayed width / height equals the source.
                val displayedW = viewW * scale.x
                val displayedH = viewH * scale.y
                assertEquals(
                    "${video.name} $viewW x $viewH stretched",
                    sourceAspect,
                    displayedW / displayedH,
                    0.0001f,
                )
                // No gaps: both axes cover the header bounds.
                assertTrue("${video.name} $viewW x $viewH width gap", displayedW >= viewW - 0.01f)
                assertTrue("${video.name} $viewW x $viewH height gap", displayedH >= viewH - 0.01f)
                // Only one axis is scaled; the other stays at the bounds size.
                assertTrue(scale.x >= 1f && scale.y >= 1f)
            }
        }
    }

    @Test
    fun invalidVideoOrBoundsKeepIdentity() {
        assertEquals(null, CoverVideoGeometry.centerCropScale(0f, 1080, 1080))
        assertEquals(null, CoverVideoGeometry.centerCropScale(16f / 9f, 0, 1080))
        assertEquals(null, CoverVideoGeometry.centerCropScale(-1f, 1080, 1080))
    }

    @Test
    fun videosLongerThanTheTrimLimitAreTrimmedToMp4() {
        val max = PlaylistCoverVideoStore.MAX_DURATION_MS
        assertEquals(20_000L, max)
        val long = CoverVideoGeometry.writePlan(25_000L, "webm", max)
        assertTrue(long.trim)
        assertEquals("mp4", long.extension)
        val exact = CoverVideoGeometry.writePlan(20_000L, "webm", max)
        assertFalse(exact.trim)
        assertEquals("webm", exact.extension)
        val shortPortrait = CoverVideoGeometry.writePlan(8_000L, "mov", max)
        assertFalse(shortPortrait.trim)
        assertEquals("mov", shortPortrait.extension)
    }

    @Test
    fun menuAndPageReadTheSameVideoKey() {
        // Online playlist: menu may hold the VL page id, page reads its browse id.
        assertEquals("PL123", PlaylistCoverVideoStore.keyFor("VLPL123"))
        assertEquals("PL123", PlaylistCoverVideoStore.keyFor("PL123"))
        // Local playlist: model id and page id both normalize to the same key.
        assertEquals("PL123", PlaylistCoverVideoStore.keyFor("local:playlist:PL123"))
        assertEquals("PL123", PlaylistCoverVideoStore.keyFor("local:playlist:VLPL123"))
        // Online and local albums keep one album namespace.
        assertEquals(
            PlaylistCoverVideoStore.keyFor(PlaylistCoverStore.albumKeyFor("MPREb_abc")),
            PlaylistCoverVideoStore.keyFor("album:MPREb_abc"),
        )
        assertEquals(
            PlaylistCoverVideoStore.keyFor(PlaylistCoverStore.albumKeyFor("local:album:xyz")),
            PlaylistCoverVideoStore.keyFor("album:local:album:xyz"),
        )
        assertEquals("album:MPREb_abc", PlaylistCoverVideoStore.keyFor(" album:MPREb_abc "))
    }
}
