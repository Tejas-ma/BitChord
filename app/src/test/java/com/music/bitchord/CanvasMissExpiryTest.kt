package com.music.bitchord

import com.music.bitchord.data.canvas.CanvasRepository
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
}
