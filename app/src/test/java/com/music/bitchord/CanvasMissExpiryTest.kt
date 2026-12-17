package com.music.bitchord

import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.canvas.YoutubeHighlightCanvas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How long a "no canvas" answer stands.
 *
 * A miss can be a failed request rather than a track without a canvas, so it
 * is only trusted for five minutes. A hit never expires.
 */
class CanvasMissExpiryTest {

    private val fiveMinutes = 5L * 60 * 1000

    @Test
    fun `a miss stands for five minutes`() {
        val at = 1_000_000L
        assertTrue(CanvasRepository.missIsFresh(at, at))
        assertTrue(CanvasRepository.missIsFresh(at, at + fiveMinutes - 1))
        assertFalse(
            "a miss at exactly five minutes is looked up again",
            CanvasRepository.missIsFresh(at, at + fiveMinutes),
        )
        assertFalse(CanvasRepository.missIsFresh(at, at + fiveMinutes + 1))
    }

    @Test
    fun `timeout and network misses are not kept for five minutes`() {
        val at = 1_000_000L
        for (miss in listOf(YoutubeHighlightCanvas.Miss.TIMEOUT, YoutubeHighlightCanvas.Miss.NETWORK)) {
            val ttl = CanvasRepository.missTtlFor(miss)
            assertEquals(20_000L, ttl)
            assertTrue(CanvasRepository.missIsFresh(at, at + 19_999, ttl))
            assertFalse(
                "a $miss miss expires after 20 seconds",
                CanvasRepository.missIsFresh(at, at + 20_000, ttl),
            )
            assertTrue(ttl < fiveMinutes)
        }
        assertEquals(
            fiveMinutes,
            CanvasRepository.missTtlFor(YoutubeHighlightCanvas.Miss.NONE),
        )
        assertEquals(
            fiveMinutes,
            CanvasRepository.missTtlFor(YoutubeHighlightCanvas.Miss.STILL),
        )
    }
}
