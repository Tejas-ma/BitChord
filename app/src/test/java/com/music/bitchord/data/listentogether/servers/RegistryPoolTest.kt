package com.music.bitchord.data.listentogether.servers

import com.music.bitchord.data.listentogether.registry.RegistryServer
import com.music.bitchord.data.listentogether.registry.RegistryServerStatus
import com.music.bitchord.data.listentogether.registry.RegistryTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryPoolTest {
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
        probe: suspend (String) -> ProbeResult = { ProbeResult.Up(10L) },
    ) = ServerPool(scope, store, probe = probe, clock = { 1_000L })

    @Test
    fun `old stored JSON without source and tier still loads`() {
        val legacy = "[{\"id\":\"a\",\"label\":\"A\",\"address\":\"https://a.example\",\"enabled\":true,\"builtIn\":true}]"
        val decoded = ServerListJson.decode(legacy)
        assertEquals(1, decoded!!.size)
        val entry = decoded[0]
        assertEquals("a", entry.id)
        assertTrue(entry.builtIn)
        assertEquals(ServerSource.USER, entry.source)
        assertEquals(ServerTier.OFFICIAL, entry.tier)
    }

    @Test
    fun `registry entries are shown but never written to the user list`() = runTest {
        val user = ServerEntry("u1", "Mine", "https://mine.example", true, false)
        val store = InMemoryServerListStore(listOf(user))
        val pool = pool(this, store)
        pool.setRegistryEntries(listOf(reg("official-1"), reg("community-1", RegistryTier.COMMUNITY)))
        assertEquals(listOf("u1"), store.load()!!.map { it.id })
        assertEquals(listOf("u1", "official-1", "community-1"), pool.servers.value.map { it.entry.id })
        assertEquals(ServerSource.REGISTRY, pool.servers.value[1].entry.source)
        assertEquals(ServerSource.BUILTIN, ServerEntry.create("Default", "https://d.example", builtIn = true).source)
    }

    @Test
    fun `defaults per tier and status and inactive never used`() = runTest {
        val pool = pool(this)
        val official = reg("official-1")
        val community = reg("community-1", RegistryTier.COMMUNITY)
        val inactive = reg("inactive-1", RegistryTier.OFFICIAL, RegistryServerStatus.INACTIVE)
        pool.setRegistryEntries(listOf(official, community, inactive))
        val byId = pool.servers.value.associateBy { it.entry.id }
        assertTrue(byId.getValue("official-1").entry.enabled)
        assertFalse(byId.getValue("community-1").entry.enabled)
        assertTrue(byId.getValue("inactive-1") != null)
        assertEquals(listOf("official-1"), pool.candidatesForCreate().map { it.id })

        pool.setEnabled("community-1", true)
        assertEquals(listOf("official-1", "community-1"), pool.candidatesForCreate().map { it.id })
        pool.setEnabled("inactive-1", true)
        assertEquals(listOf("official-1", "community-1"), pool.candidatesForCreate().map { it.id })
    }

    @Test
    fun `user overrides persist by registry id across list updates`() = runTest {
        val pool = pool(this)
        val entries = listOf(reg("official-1"), reg("community-1", RegistryTier.COMMUNITY))
        pool.setRegistryEntries(entries)
        pool.setEnabled("community-1", true)
        pool.setEnabled("official-1", false)
        assertTrue(pool.servers.value.first { it.entry.id == "community-1" }.entry.enabled)
        assertFalse(pool.servers.value.first { it.entry.id == "official-1" }.entry.enabled)

        pool.setRegistryEntries(entries)
        assertTrue(pool.servers.value.first { it.entry.id == "community-1" }.entry.enabled)
        assertFalse(pool.servers.value.first { it.entry.id == "official-1" }.entry.enabled)
        assertEquals(listOf("community-1"), pool.candidatesForCreate().map { it.id })
    }

    @Test
    fun `candidate order is user list then official then enabled community`() = runTest {
        val user1 = ServerEntry("u1", "U1", "https://u1.example")
        val user2 = ServerEntry("u2", "U2", "https://u2.example")
        val pool = pool(this, InMemoryServerListStore(listOf(user1, user2)))
        pool.setRegistryEntries(
            listOf(
                reg("community-1", RegistryTier.COMMUNITY),
                reg("official-2"),
                reg("inactive-1", RegistryTier.OFFICIAL, RegistryServerStatus.INACTIVE),
                reg("official-1"),
                reg("community-2", RegistryTier.COMMUNITY),
            ),
        )
        pool.setEnabled("community-1", true)
        assertEquals(
            listOf("u1", "u2", "official-2", "official-1", "community-1"),
            pool.candidatesForCreate().map { it.id },
        )
    }

    @Test
    fun `probe cap of eight prefers user then official then enabled community`() = runTest {
        val user = listOf(
            ServerEntry("u1", "U1", "https://u1.example"),
            ServerEntry("u2", "U2", "https://u2.example"),
        )
        val official = (1..3).map { reg("official-$it") }
        val community = (1..8).map { reg("community-$it", RegistryTier.COMMUNITY) }
        val probed = mutableListOf<String>()
        val pool = pool(
            this,
            InMemoryServerListStore(user),
            probe = { address -> probed += address; ProbeResult.Up(10L) },
        )
        pool.setRegistryEntries(official + community)
        community.forEach { pool.setEnabled(it.id, true) }
        pool.setRegistryEntries(official + community)

        pool.refresh()
        assertEquals(8, probed.size)
        assertEquals(8, probed.distinct().size)
        assertTrue(probed.containsAll(user.map { it.address }))
        assertTrue(probed.containsAll(official.map { it.address }))
        val communityProbed = community.count { probed.contains(it.address) }
        assertEquals(3, communityProbed)
        val registryServers = pool.servers.value.filter { it.entry.source == ServerSource.REGISTRY }
        assertEquals(5, registryServers.count { it.status == ServerStatus.Unknown })
    }

    @Test
    fun `inactive registry entry is not probed`() = runTest {
        val probed = mutableListOf<String>()
        val pool = pool(this, probe = { address -> probed += address; ProbeResult.Up(10L) })
        val active = reg("active-1")
        val inactive = reg("inactive-1", RegistryTier.OFFICIAL, RegistryServerStatus.INACTIVE)
        pool.setRegistryEntries(listOf(active, inactive))
        pool.refresh()
        assertEquals(listOf(active.address), probed)
    }

    @Test
    fun `trusted flag is true for user builtin and official only`() {
        val user = ServerEntry("u", "U", "https://u.example", source = ServerSource.USER)
        val builtIn = ServerEntry("b", "B", "https://b.example", source = ServerSource.BUILTIN)
        val official = ServerEntry("o", "O", "https://o.example", source = ServerSource.REGISTRY, tier = ServerTier.OFFICIAL)
        val community = ServerEntry("c", "C", "https://c.example", source = ServerSource.REGISTRY, tier = ServerTier.COMMUNITY)
        assertTrue(user.trustedByDefault)
        assertTrue(builtIn.trustedByDefault)
        assertTrue(official.trustedByDefault)
        assertFalse(community.trustedByDefault)
    }

    @Test
    fun `registry server toString prints only the label`() {
        val server = reg("secret-id")
        assertEquals("Label secret-id", server.toString())
        assertFalse(server.toString().contains("secret-id.example"))
    }
}
