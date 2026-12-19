package com.music.bitchord.data.listentogether.servers

import com.music.bitchord.data.listentogether.registry.RegistryServer
import com.music.bitchord.data.listentogether.registry.RegistryServerStatus
import com.music.bitchord.data.listentogether.registry.RegistryTier
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryDedupTest {
    private fun reg(id: String, address: String, tier: RegistryTier = RegistryTier.OFFICIAL) = RegistryServer(
        id = id,
        label = "Registry $id",
        address = address,
        region = "global",
        tier = tier,
        status = RegistryServerStatus.ACTIVE,
        operator = "op-$id",
    )

    @Test
    fun `registry duplicate of a user entry is dropped in both display and candidates`() = runTest {
        val user = ServerEntry("u1", "Mine", "https://same.example", enabled = false, builtIn = false)
        val other = ServerEntry("u2", "Other", "https://other.example")
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(user, other)),
            probe = { ProbeResult.Up(10L) },
            clock = { 1_000L },
        )
        pool.setRegistryEntries(
            listOf(
                reg("reg-dup", "https://Same.Example:443/"),
                reg("reg-new", "https://new.example"),
            ),
        )
        assertEquals(listOf("u1", "u2", "reg-new"), pool.servers.value.map { it.entry.id })
        val kept = pool.servers.value.first { it.entry.id == "u1" }
        assertFalse(kept.entry.enabled)
        assertEquals(ServerSource.USER, kept.entry.source)
        assertEquals(listOf("u2", "reg-new"), pool.candidatesForCreate().map { it.id })
        assertTrue(pool.servers.value.none { it.entry.id == "reg-dup" })
    }

    @Test
    fun `registry duplicate of a built-in entry is dropped and built-in keeps position`() = runTest {
        val builtIn = ServerEntry("b1", "Built in", "https://built.example", builtIn = true, source = ServerSource.BUILTIN)
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(builtIn)),
            probe = { ProbeResult.Up(10L) },
            clock = { 1_000L },
        )
        pool.setRegistryEntries(
            listOf(
                reg("reg-new", "https://new.example"),
                reg("reg-built-dup", "https://built.example"),
            ),
        )
        assertEquals(listOf("b1", "reg-new"), pool.servers.value.map { it.entry.id })
        assertEquals(ServerSource.BUILTIN, pool.servers.value.first().entry.source)
        assertTrue(pool.servers.value.first().entry.builtIn)
        assertEquals(listOf("b1", "reg-new"), pool.candidatesForCreate().map { it.id })
    }

    @Test
    fun `registry entry with no matching user address is kept once`() = runTest {
        val user = ServerEntry("u1", "Mine", "https://mine.example")
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(user)),
            probe = { ProbeResult.Up(10L) },
            clock = { 1_000L },
        )
        pool.setRegistryEntries(
            listOf(
                reg("reg-a", "https://unique.example"),
                reg("reg-b", "https://mine.example"),
            ),
        )
        assertEquals(listOf("u1", "reg-a"), pool.servers.value.map { it.entry.id })
        assertEquals(listOf("u1", "reg-a"), pool.candidatesForCreate().map { it.id })
    }
}
