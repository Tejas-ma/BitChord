/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.servers

import com.music.bitchord.data.listentogether.registry.RegistryServer
import com.music.bitchord.data.listentogether.registry.RegistryServerStatus
import com.music.bitchord.data.listentogether.registry.RegistryTier
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A registry entry for an address already listed is shown and used once only. */
class RegistryDedupTest {

    private fun reg(
        id: String,
        address: String,
        tier: RegistryTier = RegistryTier.OFFICIAL,
    ) = RegistryServer(
        id = id,
        label = "Label $id",
        address = address,
        region = "global",
        tier = tier,
        status = RegistryServerStatus.ACTIVE,
        operator = "op-$id",
    )

    private fun pool(store: ServerListStore) = ServerPool(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        store,
        probe = { ProbeResult.Up(10L) },
        clock = { 1_000L },
    )

    @Test
    fun `a registry duplicate of a user entry is dropped and the user entry keeps its place`() = runTest {
        val mine = ServerEntry("u1", "Mine", "https://hub.example.test", enabled = true, builtIn = false)
        val other = ServerEntry("u2", "Other", "https://other.example.test", enabled = false, builtIn = false)
        val store = InMemoryServerListStore(listOf(mine, other))
        val pool = pool(store)

        pool.setRegistryEntries(
            listOf(
                reg("dup-1", "https://hub.example.test"),
                reg("fresh-1", "https://fresh.example.test"),
            ),
        )

        assertEquals(
            listOf("u1", "u2", "fresh-1"),
            pool.servers.value.map { it.entry.id },
        )
        val kept = pool.servers.value.first { it.entry.id == "u1" }
        assertEquals(ServerSource.USER, kept.entry.source)
        assertTrue(kept.entry.enabled)
        assertEquals(0, pool.servers.value.indexOfFirst { it.entry.id == "u1" })
        assertFalse(pool.servers.value.any { it.entry.id == "dup-1" })
        assertEquals(listOf("u1", "fresh-1"), pool.candidatesForCreate().map { it.id })
        assertEquals(listOf("u1", "u2"), store.load()!!.map { it.id })
    }

    @Test
    fun `a registry duplicate of a built-in entry is dropped and the built-in flags win`() = runTest {
        val builtIn = ServerEntry(
            id = "b1",
            label = "Default",
            address = "https://default.example.test",
            enabled = true,
            builtIn = true,
            source = ServerSource.BUILTIN,
        )
        val pool = pool(InMemoryServerListStore(listOf(builtIn)))
        pool.setRegistryEntries(listOf(reg("dup-1", "https://default.example.test", RegistryTier.COMMUNITY)))

        assertEquals(listOf("b1"), pool.servers.value.map { it.entry.id })
        val kept = pool.servers.value.single()
        assertTrue(kept.entry.builtIn)
        assertEquals(ServerSource.BUILTIN, kept.entry.source)
        assertEquals(ServerTier.OFFICIAL, kept.entry.tier)
    }

    @Test
    fun `dedup compares normalised addresses not raw text`() = runTest {
        val mine = ServerEntry("u1", "Mine", "https://hub.example.test:443", enabled = false)
        val pool = pool(InMemoryServerListStore(listOf(mine)))
        pool.setRegistryEntries(listOf(reg("dup-1", "https://HUB.example.test")))

        assertEquals(listOf("u1"), pool.servers.value.map { it.entry.id })
        assertFalse(pool.servers.value.single().entry.enabled)
        assertTrue(pool.candidatesForCreate().isEmpty())
    }

    @Test
    fun `a user entry added later removes the registry duplicate`() = runTest {
        val store = InMemoryServerListStore()
        val pool = pool(store)
        pool.setRegistryEntries(listOf(reg("reg-1", "https://later.example.test")))
        assertEquals(listOf("reg-1"), pool.servers.value.map { it.entry.id })

        pool.add("Mine", "https://later.example.test")
        pool.setRegistryEntries(listOf(reg("reg-1", "https://later.example.test")))

        val registryEntries = pool.servers.value.filter { it.entry.source == ServerSource.REGISTRY }
        assertTrue(registryEntries.isEmpty())
        assertEquals(1, pool.servers.value.size)
        assertEquals(ServerSource.USER, pool.servers.value.single().entry.source)
    }

    @Test
    fun `different addresses are both kept with registry order after the user list`() = runTest {
        val pool = pool(InMemoryServerListStore(listOf(ServerEntry("u1", "Mine", "https://mine.example.test"))))
        pool.setRegistryEntries(
            listOf(
                reg("reg-1", "https://one.example.test"),
                reg("reg-2", "https://two.example.test", RegistryTier.COMMUNITY),
            ),
        )
        assertEquals(listOf("u1", "reg-1", "reg-2"), pool.servers.value.map { it.entry.id })
        assertFalse(pool.servers.value.first { it.entry.id == "reg-2" }.entry.enabled)
    }
}
