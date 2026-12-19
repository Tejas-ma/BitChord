package com.music.bitchord.data.listentogether.servers

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerPoolOnForegroundTest {
    private class FakeClock(var now: Long = 1_000L)

    private fun entry(id: String) = ServerEntry(id, id, "https://$id.example")

    @Test
    fun `refreshes when stale and not when fresh`() = runTest {
        val clock = FakeClock()
        var calls = 0
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(entry("a"))),
            probe = { calls++; ProbeResult.Up(10L) },
            clock = { clock.now },
        )
        pool.refresh()
        assertEquals(1, calls)

        pool.onForeground()
        advanceUntilIdle()
        assertEquals("fresh results are not probed again", 1, calls)

        clock.now += ServerPool.STALE_ON_RESUME_MS
        pool.onForeground()
        advanceUntilIdle()
        assertEquals("exactly 30 seconds is not older", 1, calls)

        clock.now += 1L
        pool.onForeground()
        advanceUntilIdle()
        assertEquals(2, calls)
    }

    @Test
    fun `repeated foreground calls cause one refresh`() = runTest {
        val clock = FakeClock()
        var calls = 0
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(entry("a"))),
            probe = { calls++; ProbeResult.Up(10L) },
            clock = { clock.now },
        )
        pool.refresh()
        clock.now += ServerPool.STALE_ON_RESUME_MS + 1L
        pool.onForeground()
        pool.onForeground()
        pool.onForeground()
        advanceUntilIdle()
        assertEquals(2, calls)
    }

    @Test
    fun `does not refresh when there are no enabled servers`() = runTest {
        var calls = 0
        val disabled = ServerPool(
            this,
            InMemoryServerListStore(listOf(entry("a").copy(enabled = false))),
            probe = { calls++; ProbeResult.Up(10L) },
            clock = { 1_000L },
        )
        disabled.onForeground()
        advanceUntilIdle()
        val empty = ServerPool(
            this,
            InMemoryServerListStore(emptyList()),
            probe = { calls++; ProbeResult.Up(10L) },
            clock = { 1_000L },
        )
        empty.onForeground()
        advanceUntilIdle()
        assertEquals(0, calls)
    }

    @Test
    fun `never probed pool refreshes on foreground`() = runTest {
        var calls = 0
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(entry("a"))),
            probe = { calls++; ProbeResult.Up(10L) },
            clock = { 1_000L },
        )
        pool.onForeground()
        advanceUntilIdle()
        assertEquals(1, calls)
    }
}
