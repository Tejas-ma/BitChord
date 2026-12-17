package com.music.bitchord.data.listentogether.servers

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerPoolSelectionTest {
    private class FakeClock(var now: Long = 1_000L)

    private fun entry(id: String, enabled: Boolean = true) =
        ServerEntry(id, id, "https://$id.example", enabled = enabled)

    private fun pool(
        scope: kotlinx.coroutines.CoroutineScope,
        clock: FakeClock,
        vararg entries: ServerEntry,
        latencies: Map<String, Long> = emptyMap(),
    ) = ServerPool(
        scope,
        InMemoryServerListStore(entries.toList()),
        probe = { address -> ProbeResult.Up(latencies[address] ?: 100L) },
        clock = { clock.now },
    )

    @Test
    fun `unknown servers keep list order and disabled are never returned`() {
        val clock = FakeClock()
        val pool = pool(
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            clock,
            entry("a"),
            entry("b", enabled = false),
            entry("c"),
        )
        assertEquals(listOf("a", "c"), pool.candidatesForCreate().map { it.label })
    }

    @Test
    fun `preferred server stays first inside switch margin`() = runTest {
        val clock = FakeClock()
        val pool = pool(
            this,
            clock,
            entry("custom"),
            entry("default"),
            latencies = mapOf("https://custom.example" to 100L, "https://default.example" to 120L),
        )
        pool.refresh()
        assertEquals(listOf("custom", "default"), pool.candidatesForCreate().map { it.label })
    }

    @Test
    fun `faster server replaces preferred only outside switch margin`() = runTest {
        val clock = FakeClock()
        val pool = pool(
            this,
            clock,
            entry("custom"),
            entry("default"),
            latencies = mapOf("https://custom.example" to 100L, "https://default.example" to 40L),
        )
        pool.refresh()
        assertEquals(listOf("default", "custom"), pool.candidatesForCreate().map { it.label })
    }

    @Test
    fun `hysteresis stops flip flopping inside margin`() = runTest {
        val clock = FakeClock()
        val latencies = mutableMapOf(
            "https://custom.example" to 100L,
            "https://default.example" to 40L,
        )
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(entry("custom"), entry("default"))),
            probe = { address -> ProbeResult.Up(latencies.getValue(address)) },
            clock = { clock.now },
        )
        pool.refresh()
        assertEquals(listOf("default", "custom"), pool.candidatesForCreate().map { it.label })

        // custom becomes faster, but not by more than the 50 ms margin: default stays first
        latencies["https://custom.example"] = 10L
        latencies["https://default.example"] = 40L
        pool.refresh()
        assertEquals(listOf("default", "custom"), pool.candidatesForCreate().map { it.label })

        // custom wins by more than the margin and takes over
        latencies["https://default.example"] = 100L
        pool.refresh()
        assertEquals(listOf("custom", "default"), pool.candidatesForCreate().map { it.label })
    }

    @Test
    fun `unknown server keeps its position next to up server`() {
        val clock = FakeClock()
        val servers = listOf(
            PoolServer(entry("unknown")),
            PoolServer(entry("up"), ServerStatus.Up(10L, clock.now)),
        )
        val selection = selectCandidates(servers, clock.now, null, 50L)
        assertEquals(listOf("unknown", "up"), selection.candidates.map { it.label })
    }

    @Test
    fun `down server is skipped until skip time expires`() = runTest {
        val clock = FakeClock(now = 10_000L)
        val a = entry("a")
        val b = entry("b")
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(a, b)),
            probe = { ProbeResult.Up(10L) },
            clock = { clock.now },
        )
        repeat(2) {
            pool.createWithFallback { address ->
                if (address == a.address) CreateOutcome.Failover("down")
                else CreateOutcome.Success("ok")
            }
        }
        assertTrue(pool.servers.value.first().status is ServerStatus.Down)
        assertEquals(listOf("b"), pool.candidatesForCreate().map { it.label })
        clock.now = 10_000L + ServerPoolOptions.SKIP_FOR_MS + 1
        assertEquals(listOf("a", "b"), pool.candidatesForCreate().map { it.label })
    }

    @Test
    fun `full servers go last and expire after full window`() = runTest {
        val clock = FakeClock(now = 10_000L)
        val a = entry("a")
        val b = entry("b")
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(a, b)),
            probe = { ProbeResult.Up(10L) },
            clock = { clock.now },
        )
        val result = pool.createWithFallback { address ->
            if (address == a.address) CreateOutcome.ServerFull else CreateOutcome.Success("ok")
        }
        assertTrue(result is PoolCreateResult.Created)
        assertEquals(ServerStatus.Full(70_000L), pool.servers.value.first().status)
        assertEquals(listOf("b", "a"), pool.candidatesForCreate().map { it.label })
        clock.now = 70_001L
        assertEquals(listOf("a", "b"), pool.candidatesForCreate().map { it.label })
    }

    @Test
    fun `empty list gives empty candidates`() {
        val pool = ServerPool(
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            InMemoryServerListStore(),
            probe = { ProbeResult.Up(1L) },
            clock = { 0L },
        )
        assertTrue(pool.candidatesForCreate().isEmpty())
        assertTrue(pool.best.value == null)
    }
}
