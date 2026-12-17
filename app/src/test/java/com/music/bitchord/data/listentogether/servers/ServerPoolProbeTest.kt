package com.music.bitchord.data.listentogether.servers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerPoolProbeTest {
    private class FakeClock(var now: Long = 1_000L)

    private fun entry(id: String, address: String = "https://$id.example") =
        ServerEntry(id, id, address)

    private fun store(vararg entries: ServerEntry) = InMemoryServerListStore(entries.toList())

    @Test
    fun `up probe records latency and checked time`() = runTest {
        val clock = FakeClock()
        var calls = 0
        val pool = ServerPool(
            this,
            store(entry("a")),
            probe = { calls++; ProbeResult.Up(42L) },
            clock = { clock.now },
        )
        pool.refresh()
        val server = pool.servers.value.single()
        assertEquals(ServerStatus.Up(42L, 1_000L), server.status)
        assertFalse(server.stale)
        assertEquals(1, calls)
        assertEquals("a", pool.best.value?.label)
    }

    @Test
    fun `timeout is retried after wake delay with waking up status`() = runTest {
        val clock = FakeClock()
        var calls = 0
        var sawWaking = false
        lateinit var pool: ServerPool
        pool = ServerPool(
            this,
            store(entry("a")),
            probe = {
                calls++
                if (calls == 1) {
                    ProbeResult.Failed("timeout")
                } else {
                    sawWaking = pool.servers.value.single().status == ServerStatus.Checking(wakingUp = true)
                    ProbeResult.Up(15L)
                }
            },
            clock = { clock.now },
        )
        pool.refresh()
        assertEquals(2, calls)
        assertTrue(sawWaking)
        assertEquals(ServerStatus.Up(15L, 1_000L), pool.servers.value.single().status)
    }

    @Test
    fun `timeout and failed retry marks server down`() = runTest {
        val clock = FakeClock()
        var calls = 0
        val pool = ServerPool(
            this,
            store(entry("a")),
            probe = { calls++; ProbeResult.Failed("timed out") },
            clock = { clock.now },
        )
        pool.refresh()
        assertEquals(2, calls)
        val status = pool.servers.value.single().status as ServerStatus.Down
        assertEquals("timeout", status.reason)
        assertEquals(1_000L, status.checkedAtMs)
        assertEquals(1_000L + ServerPoolOptions.SKIP_FOR_MS, status.skipUntilMs)
    }

    @Test
    fun `first probe after a long sleep retries and succeeds`() = runTest {
        val clock = FakeClock(now = 600_000L)
        var calls = 0
        val pool = ServerPool(
            this,
            store(entry("a")),
            probe = { calls++; if (calls == 1) ProbeResult.Failed("timeout") else ProbeResult.Up(9L) },
            clock = { clock.now },
        )
        pool.refresh()
        assertEquals(2, calls)
        assertEquals(ServerStatus.Up(9L, 600_000L), pool.servers.value.single().status)
    }

    @Test
    fun `enabled servers are probed in parallel`() = runTest {
        val clock = FakeClock()
        var active = 0
        var maxActive = 0
        val pool = ServerPool(
            this,
            store(entry("a"), entry("b"), entry("c")),
            probe = {
                active++
                maxActive = maxOf(maxActive, active)
                kotlinx.coroutines.delay(100L)
                active--
                ProbeResult.Up(10L)
            },
            clock = { clock.now },
        )
        val startedAt = testScheduler.currentTime
        pool.refresh()
        assertEquals(3, maxActive)
        assertEquals(100L, testScheduler.currentTime - startedAt)
    }

    @Test
    fun `cached result becomes stale after fresh window and invalidate refreshes`() = runTest {
        val clock = FakeClock()
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val pool = ServerPool(
            this,
            store(entry("a")),
            probe = {
                calls++
                if (calls > 1) gate.await()
                ProbeResult.Up(10L)
            },
            clock = { clock.now },
        )
        pool.refresh()
        assertFalse(pool.servers.value.single().stale)
        clock.now += ServerPoolOptions.FRESH_FOR_MS + 1
        val job = launch { pool.refresh() }
        runCurrent()
        assertTrue(pool.servers.value.single().stale)
        gate.complete(Unit)
        job.join()
        assertFalse(pool.servers.value.single().stale)

        val gate2 = CompletableDeferred<Unit>()
        var calls2 = 0
        val pool2 = ServerPool(
            this,
            store(entry("a")),
            probe = {
                calls2++
                if (calls2 > 1) gate2.await()
                ProbeResult.Up(20L)
            },
            clock = { clock.now },
        )
        pool2.refresh()
        val invalidJob = launch { pool2.invalidate() }
        runCurrent()
        assertEquals(ServerStatus.Unknown, pool2.servers.value.single().status)
        gate2.complete(Unit)
        invalidJob.join()
    }

    @Test
    fun `invalidating forgets previous results and refreshes`() = runTest {
        val clock = FakeClock()
        var latency = 10L
        val pool = ServerPool(
            this,
            store(entry("a")),
            probe = { ProbeResult.Up(latency) },
            clock = { clock.now },
        )
        pool.refresh()
        assertEquals(ServerStatus.Up(10L, 1_000L), pool.servers.value.single().status)
        latency = 25L
        pool.invalidate()
        assertEquals(ServerStatus.Up(25L, 1_000L), pool.servers.value.single().status)
    }
}
