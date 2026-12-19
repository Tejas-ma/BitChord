package com.music.bitchord.data.listentogether.servers

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerPoolListTest {
    private fun pool(scope: kotlinx.coroutines.CoroutineScope, vararg entries: ServerEntry) =
        ServerPool(
            scope,
            InMemoryServerListStore(entries.toList()),
            probe = { ProbeResult.Up(10L) },
            clock = { 1_000L },
        )

    @Test
    fun `add validates duplicates and list size`() = runTest {
        val pool = pool(this)
        assertTrue(pool.add("One", "https://one.example") is AddResult.Added)
        assertTrue(pool.add("Dup", "HTTPS://ONE.EXAMPLE/") is AddResult.Duplicate)
        assertTrue(pool.add("Bad", "http://two.example") is AddResult.Invalid)
        assertTrue(pool.add("Clear", "http://two.example", allowCleartext = true) is AddResult.Added)
        repeat(10) { pool.add("S$it", "https://s$it.example") }
        assertEquals(12, pool.servers.value.size)
        assertEquals(AddResult.ListFull, pool.add("Over", "https://over.example"))
    }

    @Test
    fun `remove reorder rename and enable update order`() = runTest {
        val a = ServerEntry("a", "A", "https://a.example")
        val b = ServerEntry("b", "B", "https://b.example")
        val c = ServerEntry("c", "C", "https://c.example")
        val pool = pool(this, a, b, c)
        pool.reorder(listOf("c", "a", "b"))
        assertEquals(listOf("c", "a", "b"), pool.candidatesForCreate().map { it.id })
        pool.rename("a", "Renamed")
        assertEquals("Renamed", pool.servers.value.first { it.entry.id == "a" }.entry.label)
        pool.setEnabled("c", false)
        assertEquals(listOf("a", "b"), pool.candidatesForCreate().map { it.id })
        pool.remove("b")
        assertEquals(listOf("c", "a"), pool.servers.value.map { it.entry.id })
    }

    @Test
    fun `legacy setting syncs my server entry set change and clear`() = runTest {
        val default = ServerEntry("d", "Default", "https://default.example", true, true)
        val pool = pool(this, default)
        pool.setLegacyServer("https://custom.example")
        assertEquals(listOf("My server", "Default"), pool.servers.value.map { it.entry.label })
        pool.setLegacyServer("https://changed.example")
        assertEquals("https://changed.example", pool.servers.value.first().entry.address)
        pool.setLegacyServer("https://default.example")
        assertEquals(listOf("Default"), pool.servers.value.map { it.entry.label })
        pool.setLegacyServer("")
        assertEquals(listOf("Default"), pool.servers.value.map { it.entry.label })
    }

    @Test
    fun `pool does no background probing unless auto refresh is started`() = runTest {
        var calls = 0
        val pool = ServerPool(
            this,
            InMemoryServerListStore(listOf(ServerEntry("a", "A", "https://a.example"))),
            probe = { calls++; ProbeResult.Up(5L) },
            clock = { 1_000L },
        )
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(0, calls)
        pool.startAutoRefresh(1_000L)
        advanceTimeBy(2_000L)
        runCurrent()
        assertTrue(calls >= 2)
        pool.stopAutoRefresh()
        val afterStop = calls
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(afterStop, calls)
    }
}
