package com.music.bitchord.data.listentogether.servers

import com.music.bitchord.data.listentogether.registry.RegistryServer
import com.music.bitchord.data.listentogether.registry.RegistryServerStatus
import com.music.bitchord.data.listentogether.registry.RegistryTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryOverridesTest {
    private class FakeClock(var now: Long = 1_000L)

    private fun reg(
        id: String,
        tier: RegistryTier = RegistryTier.OFFICIAL,
        status: RegistryServerStatus = RegistryServerStatus.ACTIVE,
    ) = RegistryServer(
        id = id,
        label = "Label $id",
        address = "https://$id.example",
        region = "global",
        tier = tier,
        status = status,
        operator = "op-$id",
    )

    private fun pool(
        scope: CoroutineScope,
        store: ServerListStore = InMemoryServerListStore(),
        overrides: RegistryOverrideStore = InMemoryRegistryOverrideStore(),
        clock: FakeClock = FakeClock(),
    ) = ServerPool(scope, store, probe = { ProbeResult.Up(10L) }, clock = { clock.now }, overrideStore = overrides)

    @Test
    fun `save and load round trip`() {
        val store = InMemoryRegistryOverrideStore()
        val map = mapOf("official-1" to false, "community-1" to true)
        store.save(map)
        assertEquals(map, store.load())
    }

    @Test
    fun `saved override beats tier default in both directions`() = runTest {
        val overrides = InMemoryRegistryOverrideStore(
            mapOf("official-1" to false, "community-1" to true),
        )
        val pool = pool(this, overrides = overrides)
        pool.setRegistryEntries(
            listOf(reg("official-1"), reg("community-1", RegistryTier.COMMUNITY)),
        )
        val byId = pool.servers.value.associateBy { it.entry.id }
        assertFalse(byId.getValue("official-1").entry.enabled)
        assertTrue(byId.getValue("community-1").entry.enabled)
        assertEquals(listOf("community-1"), pool.candidatesForCreate().map { it.id })
    }

    @Test
    fun `invalid ids rejected on save and load`() {
        val store = InMemoryRegistryOverrideStore()
        store.save(
            mapOf(
                "ab" to true,
                "UPPER" to true,
                "has space" to true,
                "a".repeat(33) to true,
                "ok-id-1" to false,
            ),
        )
        assertEquals(mapOf("ok-id-1" to false), store.load())

        val json = """{"ab":true,"UPPER":true,"ok-id-2":true}"""
        assertEquals(mapOf("ok-id-2" to true), RegistryOverrideJson.decode(json))
    }

    @Test
    fun `at most 200 entries kept`() {
        val many = (1..250).associate { "id-$it" to (it % 2 == 0) }
        val store = InMemoryRegistryOverrideStore()
        store.save(many)
        assertEquals(200, store.load().size)
        val decoded = RegistryOverrideJson.decode(RegistryOverrideJson.encode(many))
        assertEquals(200, decoded.size)
    }

    @Test
    fun `corrupt JSON gives empty map`() {
        assertEquals(emptyMap<String, Boolean>(), RegistryOverrideJson.decode("{not json"))
        assertEquals(emptyMap<String, Boolean>(), RegistryOverrideJson.decode(""))
        assertEquals(emptyMap<String, Boolean>(), RegistryOverrideJson.decode("[1,2]"))
        assertEquals(emptyMap<String, Boolean>(), RegistryOverrideJson.decode("""{"ok-id": "yes"}"""))
    }

    @Test
    fun `overrides for ids absent from latest registry are pruned`() = runTest {
        val overrides = InMemoryRegistryOverrideStore()
        val pool = pool(this, overrides = overrides)
        pool.setRegistryEntries(
            listOf(reg("official-1"), reg("community-1", RegistryTier.COMMUNITY)),
        )
        pool.setEnabled("community-1", true)
        pool.setEnabled("official-1", false)
        assertEquals(mapOf("community-1" to true, "official-1" to false), overrides.load())

        pool.setRegistryEntries(listOf(reg("official-1")))
        assertEquals(mapOf("official-1" to false), overrides.load())
    }

    @Test
    fun `override map survives entry updates and pool re-creation`() = runTest {
        val overrides = InMemoryRegistryOverrideStore()
        val listStore = InMemoryServerListStore()
        val entries = listOf(reg("official-1"), reg("community-1", RegistryTier.COMMUNITY))
        val first = pool(this, listStore, overrides)
        first.setRegistryEntries(entries)
        first.setEnabled("community-1", true)
        first.setEnabled("official-1", false)
        first.setRegistryEntries(entries)
        assertEquals(mapOf("community-1" to true, "official-1" to false), overrides.load())

        val second = pool(this, listStore, overrides)
        second.setRegistryEntries(entries)
        val byId = second.servers.value.associateBy { it.entry.id }
        assertTrue(byId.getValue("community-1").entry.enabled)
        assertFalse(byId.getValue("official-1").entry.enabled)
        // Registry entries are never added to the saved user list.
        assertNull(listStore.load())

        // After the user adds one server, only that entry is saved.
        assertEquals(AddResult.Added, second.add("Mine", "https://mine.example"))
        val saved = listStore.load()
        assertEquals(1, saved?.size)
        assertEquals("https://mine.example", saved?.single()?.address)
        assertFalse(saved.orEmpty().any { it.source == ServerSource.REGISTRY })
    }

    @Test
    fun `full registry servers go last within their group`() = runTest {
        val clock = FakeClock(now = 1_000L)
        val user = ServerEntry("u1", "U1", "https://u1.example")
        val pool = pool(this, InMemoryServerListStore(listOf(user)), clock = clock)
        pool.setRegistryEntries(
            listOf(
                reg("official-1"),
                reg("official-2"),
                reg("official-3"),
                reg("community-1", RegistryTier.COMMUNITY),
                reg("community-2", RegistryTier.COMMUNITY),
                reg("inactive-1", RegistryTier.OFFICIAL, RegistryServerStatus.INACTIVE),
            ),
        )
        pool.setEnabled("community-1", true)
        pool.setEnabled("community-2", true)
        pool.updateStatusLocked("official-1") { it.copy(status = ServerStatus.Full(5_000L)) }
        pool.updateStatusLocked("community-1") { it.copy(status = ServerStatus.Full(5_000L)) }

        assertEquals(
            listOf("u1", "official-2", "official-3", "official-1", "community-2", "community-1"),
            pool.candidatesForCreate().map { it.id },
        )
        assertFalse(pool.candidatesForCreate().any { it.id == "inactive-1" })

        clock.now = 6_000L
        assertEquals(
            listOf("u1", "official-1", "official-2", "official-3", "community-1", "community-2"),
            pool.candidatesForCreate().map { it.id },
        )
    }
}
