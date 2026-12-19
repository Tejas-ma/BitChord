package com.music.bitchord.data.listentogether.servers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerPoolLegacyTest {
    private fun pool(scope: CoroutineScope, vararg entries: ServerEntry) = ServerPool(
        scope,
        InMemoryServerListStore(entries.toList()),
        probe = { ProbeResult.Up(10L) },
        clock = { 1_000L },
    )

    @Test
    fun `setLegacyServer updates My server and keeps order stable`() = runTest {
        val a = ServerEntry("a", "Alpha", "https://a.example")
        val my = ServerEntry("m", ServerEntry.MY_SERVER_LABEL, "https://old.example")
        val b = ServerEntry("b", "Beta", "https://b.example")
        val pool = pool(this, a, my, b)
        pool.setLegacyServer("https://new.example")
        val next = pool.servers.value.map { it.entry }
        assertEquals(listOf("a", "m", "b"), next.map { it.id })
        assertEquals("https://new.example", next[1].address)
        assertEquals("https://a.example", next[0].address)
        assertEquals("https://b.example", next[2].address)
    }

    @Test
    fun `setLegacyServer does not rename or remove a hand-made entry`() = runTest {
        val home = ServerEntry("h", "Home", "https://home.example")
        val pool = pool(this, home)
        pool.setLegacyServer("https://new.example")
        assertEquals(listOf("My server", "Home"), pool.servers.value.map { it.entry.label })
        assertEquals("Home", pool.servers.value[1].entry.label)
        assertEquals("https://home.example", pool.servers.value[1].entry.address)
        pool.setLegacyServer("")
        assertEquals(listOf("Home"), pool.servers.value.map { it.entry.label })
    }

    @Test
    fun `setLegacyServer does not duplicate an address already in the list`() = runTest {
        val default = ServerEntry("d", "Default", "https://default.example", true, true)
        val home = ServerEntry("h", "Home", "https://home.example")
        val pool = pool(this, default, home)
        pool.setLegacyServer("https://home.example")
        assertEquals(listOf("d", "h"), pool.servers.value.map { it.entry.id })
        assertEquals(
            listOf("https://default.example", "https://home.example"),
            pool.servers.value.map { it.entry.address },
        )
    }

    @Test
    fun `duplicate address keeps the hand-made entry and removes only My server`() = runTest {
        val my = ServerEntry("m", ServerEntry.MY_SERVER_LABEL, "https://old.example")
        val home = ServerEntry("h", "Home", "https://home.example")
        val pool = pool(this, my, home)
        pool.setLegacyServer("https://home.example")
        assertEquals(listOf("h"), pool.servers.value.map { it.entry.id })
    }
}
