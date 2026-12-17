package com.music.bitchord.data.listentogether.servers

import com.music.bitchord.data.listentogether.ListenTogether
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerPoolCompatibilityTest {
    private val custom = ServerEntry("customid", "My server", "https://custom.example", true, false)
    private val default = ServerEntry("default1", "Default", "https://default.example", true, true)

    private fun pool(entries: List<ServerEntry>) = ServerPool(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        InMemoryServerListStore(entries),
        probe = { ProbeResult.Up(10L) },
        clock = { 1_000L },
    )

    @Test
    fun `custom ok behaves like old custom first`() = runTest {
        val called = mutableListOf<String>()
        val result = pool(listOf(custom, default)).createWithFallback { address ->
            called.add(address)
            CreateOutcome.Success("party")
        }
        result as PoolCreateResult.Created
        assertEquals(custom.address, result.address)
        assertEquals(listOf(custom.address), called)
    }

    @Test
    fun `custom fails then default ok behaves like old fallback`() = runTest {
        val called = mutableListOf<String>()
        val result = pool(listOf(custom, default)).createWithFallback { address ->
            called.add(address)
            if (address == custom.address) CreateOutcome.Failover("network")
            else CreateOutcome.Success("party")
        }
        result as PoolCreateResult.Created
        assertEquals(default.address, result.address)
        assertEquals(2, result.attempts)
        assertEquals(listOf(custom.address, default.address), called)
    }

    @Test
    fun `custom client error is not retried`() = runTest {
        val called = mutableListOf<String>()
        val result = pool(listOf(custom, default)).createWithFallback { address ->
            called.add(address)
            CreateOutcome.ClientError("bad")
        }
        result as PoolCreateResult.ClientError
        assertEquals("bad", result.value)
        assertEquals(listOf(custom.address), called)
    }

    @Test
    fun `default only is used when there is no custom`() = runTest {
        val called = mutableListOf<String>()
        val result = pool(listOf(default)).createWithFallback { address ->
            called.add(address)
            CreateOutcome.Success("party")
        }
        result as PoolCreateResult.Created
        assertEquals(default.address, result.address)
        assertEquals(1, result.attempts)
        assertEquals(listOf(default.address), called)
    }

    @Test
    fun `failure classification reuses existing eligibility and server full answers`() {
        val eligible: (Throwable) -> Boolean = { ListenTogether.isEligibleForFallback(it) }

        assertTrue(
            createOutcomeForFailure(
                ListenTogether.PartyException("server_full", "full", 503),
                eligible,
            ) is CreateOutcome.ServerFull,
        )
        assertTrue(
            createOutcomeForFailure(
                ListenTogether.PartyException("code_exhausted", "full", 503),
                eligible,
            ) is CreateOutcome.ServerFull,
        )
        assertTrue(
            createOutcomeForFailure(
                ListenTogether.PartyException("other", "oops", 503),
                eligible,
            ) is CreateOutcome.Failover,
        )
        assertTrue(
            createOutcomeForFailure(
                ListenTogether.PartyException("bad_request", "bad", 400),
                eligible,
            ) is CreateOutcome.ClientError,
        )
        assertTrue(createOutcomeForFailure(java.net.ConnectException("refused"), eligible) is CreateOutcome.Failover)
        assertTrue(createOutcomeForFailure(IllegalStateException("local"), eligible) is CreateOutcome.ClientError)
    }
}
