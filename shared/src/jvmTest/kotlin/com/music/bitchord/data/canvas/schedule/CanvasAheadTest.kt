package com.music.bitchord.data.canvas.schedule

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * The prefetch scheduler's restraint: the first seconds of a track are quiet,
 * so skipping through a queue spends nothing, and a skip cancels the pending
 * window rather than letting it land on a song nobody is on any more.
 */
class CanvasAheadTest {

    @Test
    fun `a skip inside the settle window downloads nothing`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val ahead = CanvasAhead(scope, settleMs = 5_000)
        val loads = AtomicInteger()
        val upcoming = listOf<Pair<String, suspend () -> Unit>>(
            "b" to { loads.incrementAndGet() },
            "c" to { loads.incrementAndGet() },
        )
        ahead.onTrackChanged("a", upcoming)
        // The listener is already on the next track.
        ahead.onTrackChanged("b", upcoming)
        ahead.cancel()
        delay(80)
        assertEquals(0, loads.get())
        scope.cancel()
    }

    @Test
    fun `an empty queue only cancels the previous window`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val ahead = CanvasAhead(scope, settleMs = 5_000)
        val loads = AtomicInteger()
        ahead.onTrackChanged("a", listOf("b" to { loads.incrementAndGet() }))
        ahead.onTrackChanged("b", emptyList())
        delay(80)
        assertEquals(0, loads.get())
        scope.cancel()
    }

    @Test
    fun `upcoming tracks wrap and never include the current one`() {
        val ahead = CanvasAhead(CoroutineScope(Dispatchers.Default), ahead = 2)
        assertEquals(listOf("b", "c"), ahead.upcomingFrom(listOf("a", "b", "c", "d"), index = 0))
        assertEquals(listOf("a", "b"), ahead.upcomingFrom(listOf("a", "b", "c", "d"), index = 3))
        assertTrue(ahead.upcomingFrom(listOf("a"), index = 0).isEmpty())
    }
}
