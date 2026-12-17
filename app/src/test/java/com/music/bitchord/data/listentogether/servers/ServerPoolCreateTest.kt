package com.music.bitchord.data.listentogether.servers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerPoolCreateTest {
    private class FakeClock(var now: Long = 1_000L)

    private fun entry(id: String, enabled: Boolean = true) =
        ServerEntry(id, id, "https://$id.example", enabled = enabled)

    private fun pool(
        scope: CoroutineScope,
        clock: FakeClock,
        vararg entries: ServerEntry,
    ) = ServerPool(
        scope,
        InMemoryServerListStore(entries.toList()),
        probe = { ProbeResult.Up(10L) },
        clock = { clock.now },
    )

    @Test
    fun `first server succeeds`() = runTest {
        val pool = pool(this, FakeClock(), entry("a"), entry("b"))
        val called = mutableListOf<String>()
        val result = pool.createWithFallback { address ->
            called.add(address)
            CreateOutcome.Success("code")
        }
        assertTrue(result is PoolCreateResult.Created)
        result as PoolCreateResult.Created
        assertEquals("code", result.value)
        assertEquals("https://a.example", result.address)
        assertEquals(1, result.attempts)
        assertEquals(listOf("https://a.example"), called)
    }

    @Test
    fun `first fails then second succeeds`() = runTest {
        val pool = pool(this, FakeClock(), entry("a"), entry("b"))
        var calls = 0
        val result = pool.createWithFallback { address ->
            calls++
            if (address == "https://a.example") CreateOutcome.Failover("network")
            else CreateOutcome.Success("code")
        }
        result as PoolCreateResult.Created
        assertEquals("https://b.example", result.address)
        assertEquals(2, result.attempts)
        assertEquals(2, calls)
    }

    @Test
    fun `server full moves to next server`() = runTest {
        val pool = pool(this, FakeClock(), entry("a"), entry("b"))
        val result = pool.createWithFallback { address ->
            if (address == "https://a.example") CreateOutcome.ServerFull
            else CreateOutcome.Success("code")
        }
        result as PoolCreateResult.Created
        assertEquals("https://b.example", result.address)
        assertEquals(2, result.attempts)
        assertTrue(pool.servers.value.first().status is ServerStatus.Full)
    }

    @Test
    fun `client error is returned at once without another attempt`() = runTest {
        val pool = pool(this, FakeClock(), entry("a"), entry("b"))
        var calls = 0
        val result = pool.createWithFallback { _ ->
            calls++
            CreateOutcome.ClientError("bad_request")
        }
        result as PoolCreateResult.ClientError
        assertEquals("bad_request", result.value)
        assertEquals(1, calls)
    }

    @Test
    fun `all servers fail gives per server reasons`() = runTest {
        val pool = pool(this, FakeClock(), entry("a"), entry("b"))
        val result = pool.createWithFallback { address ->
            val name = address.substringAfter("://").substringBefore('.')
            CreateOutcome.Failover("reason-$name")
        }
        result as PoolCreateResult.AllFailed
        assertEquals(2, result.perServerReasons.size)
        assertEquals(setOf("a", "b"), result.perServerReasons.keys)
        assertEquals(setOf("reason-a", "reason-b"), result.perServerReasons.values.toSet())
    }

    @Test
    fun `attempt cap of four`() = runTest {
        val pool = pool(
            this,
            FakeClock(),
            entry("a"),
            entry("b"),
            entry("c"),
            entry("d"),
            entry("e"),
        )
        var calls = 0
        val result = pool.createWithFallback { _ ->
            calls++
            CreateOutcome.Failover("down")
        }
        result as PoolCreateResult.AllFailed
        assertEquals(ServerPoolOptions.MAX_CREATE_ATTEMPTS, calls)
        assertEquals(4, result.perServerReasons.size)
    }

    @Test
    fun `two consecutive failures put a server on the skip list`() = runTest {
        val clock = FakeClock(now = 5_000L)
        val a = entry("a")
        val pool = pool(this, clock, a)
        val first = pool.createWithFallback { CreateOutcome.Failover("down") }
        assertTrue(first is PoolCreateResult.AllFailed)
        assertEquals(ServerStatus.Unknown, pool.servers.value.single().status)

        val second = pool.createWithFallback { CreateOutcome.Failover("down") }
        assertTrue(second is PoolCreateResult.AllFailed)
        val status = pool.servers.value.single().status as ServerStatus.Down
        assertEquals(5_000L + ServerPoolOptions.SKIP_FOR_MS, status.skipUntilMs)

        var called = false
        val third = pool.createWithFallback { called = true; CreateOutcome.Success("code") }
        assertTrue(third is PoolCreateResult.AllFailed)
        assertEquals(false, called)

        clock.now = 5_000L + ServerPoolOptions.SKIP_FOR_MS + 1
        val fourth = pool.createWithFallback { CreateOutcome.Success("code") }
        assertTrue(fourth is PoolCreateResult.Created)
    }

    @Test
    fun `full state expires after full window`() = runTest {
        val clock = FakeClock(now = 20_000L)
        val pool = pool(this, clock, entry("a"))
        pool.createWithFallback { CreateOutcome.ServerFull }
        assertEquals(ServerStatus.Full(80_000L), pool.servers.value.single().status)
        clock.now = 80_001L
        val result = pool.createWithFallback { CreateOutcome.Success("code") }
        assertTrue(result is PoolCreateResult.Created)
    }
}
