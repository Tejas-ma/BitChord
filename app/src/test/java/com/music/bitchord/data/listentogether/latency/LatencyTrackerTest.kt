package com.music.bitchord.data.listentogether.latency

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatencyTrackerTest {

    @Test
    fun `null before any samples`() {
        val tracker = LatencyTracker()
        assertNull(tracker.latencyMs.value)
        tracker.setLive(true)
        assertEquals(LatencyLevel.Disconnected, tracker.latencyLevel.value)
    }

    @Test
    fun `median of one two three and six samples keeps a window of five`() {
        val tracker = LatencyTracker()
        tracker.onPong(10, 1)
        assertEquals(10L, tracker.latencyMs.value)
        tracker.onPong(20, 2)
        assertEquals(15L, tracker.latencyMs.value)
        tracker.onPong(30, 3)
        assertEquals(20L, tracker.latencyMs.value)
        tracker.onPong(40, 4)
        tracker.onPong(50, 5)
        assertEquals(30L, tracker.latencyMs.value)
        tracker.onPong(60, 6)
        assertEquals("the oldest sample is dropped", 40L, tracker.latencyMs.value)
    }

    @Test
    fun `an outlier does not dominate the median`() {
        val tracker = LatencyTracker()
        tracker.onPong(20, 1)
        tracker.onPong(21, 2)
        tracker.onPong(19, 3)
        tracker.onPong(20, 4)
        tracker.onPong(10_000, 5)
        assertEquals(20L, tracker.latencyMs.value)
    }

    @Test
    fun `reset and disconnect clear samples`() {
        val tracker = LatencyTracker()
        tracker.setLive(true)
        tracker.onPong(20, 100)
        assertEquals(20L, tracker.latencyMs.value)
        tracker.reset()
        assertNull(tracker.latencyMs.value)
        assertEquals(0L, tracker.lastPongAtMs)

        tracker.onPong(30, 200)
        tracker.onDisconnected()
        assertNull(tracker.latencyMs.value)
        assertEquals(LatencyLevel.Disconnected, tracker.latencyLevel.value)
    }

    @Test
    fun `negative and over sixty second values are discarded`() {
        val tracker = LatencyTracker()
        tracker.onPong(-1, 100)
        assertNull(tracker.latencyMs.value)
        tracker.onPong(60_001, 200)
        assertNull(tracker.latencyMs.value)
        tracker.onPong(60_000, 300)
        assertEquals(60_000L, tracker.latencyMs.value)
    }

    @Test
    fun `lastPongAt updates on every pong`() {
        val tracker = LatencyTracker()
        tracker.onPong(10, 1_234)
        assertEquals(1_234L, tracker.lastPongAtMs)
        tracker.onPong(-5, 2_345)
        assertEquals(2_345L, tracker.lastPongAtMs)
    }

    @Test
    fun `level boundaries at 99 100 250 251 null and not live`() {
        assertEquals(LatencyLevel.Good, LatencyLevel.from(99, true))
        assertEquals(LatencyLevel.Fair, LatencyLevel.from(100, true))
        assertEquals(LatencyLevel.Fair, LatencyLevel.from(250, true))
        assertEquals(LatencyLevel.Poor, LatencyLevel.from(251, true))
        assertEquals(LatencyLevel.Disconnected, LatencyLevel.from(null, true))
        assertEquals(LatencyLevel.Disconnected, LatencyLevel.from(50, false))
        assertEquals(LatencyLevel.Disconnected, LatencyLevel.from(null, false))
    }

    @Test
    fun `latencyLevel flow changes with setLive`() {
        val tracker = LatencyTracker()
        tracker.onPong(50, 1)
        assertEquals(LatencyLevel.Disconnected, tracker.latencyLevel.value)
        tracker.setLive(true)
        assertEquals(LatencyLevel.Good, tracker.latencyLevel.value)
        tracker.setLive(false)
        assertEquals(LatencyLevel.Disconnected, tracker.latencyLevel.value)
    }
}
