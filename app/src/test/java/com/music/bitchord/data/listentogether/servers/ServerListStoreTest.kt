package com.music.bitchord.data.listentogether.servers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerListStoreTest {
    private fun entry(id: String, address: String = "https://$id.example", label: String = id) =
        ServerEntry(id, label, address, enabled = true, builtIn = false)

    @Test
    fun `in memory store saves and loads`() {
        val store = InMemoryServerListStore()
        assertNull(store.load())
        val list = listOf(entry("a"), entry("b"))
        store.save(list)
        assertEquals(list, store.load())
    }

    @Test
    fun `store keeps at most twelve entries`() {
        val store = InMemoryServerListStore()
        val list = (1..20).map { entry("s$it", "https://server$it.example") }
        store.save(list)
        assertEquals(12, store.load()!!.size)
        assertEquals(12, ServerListJson.decode(ServerListJson.encode(list))!!.size)
    }

    @Test
    fun `json round trip keeps entries`() {
        val list = listOf(
            entry("a", "https://a.example", "A"),
            ServerEntry("b", "B", "https://b.example", enabled = false, builtIn = true),
        )
        val encoded = ServerListJson.encode(list)
        assertEquals(list, ServerListJson.decode(encoded))
    }

    @Test
    fun `corrupt json returns null without crashing`() {
        assertNull(ServerListJson.decode("not json"))
        assertNull(ServerListJson.decode("{broken"))
        assertNull(ServerListJson.decode(""))
    }

    @Test
    fun `prefs store uses a new key and leaves server_url alone`() {
        assertEquals("bitchord_listen_together", PrefsServerListStore.PREFS_FILE)
        assertEquals("server_list_v1", PrefsServerListStore.KEY_SERVER_LIST)
        assertTrue(PrefsServerListStore.KEY_SERVER_LIST != "server_url")
    }
}

class ServerMigrationTest {
    private val default = "https://default.example"

    @Test
    fun `no custom creates only the default built in`() {
        val list = migrateIfNeeded(null, listOf(default))
        assertEquals(1, list.size)
        assertEquals("Default", list[0].label)
        assertEquals(default, list[0].address)
        assertTrue(list[0].builtIn)
        assertTrue(list[0].enabled)
    }

    @Test
    fun `custom plus default puts my server first`() {
        val list = migrateIfNeeded("https://custom.example", listOf(default))
        assertEquals(listOf("My server", "Default"), list.map { it.label })
        assertEquals("https://custom.example", list[0].address)
        assertTrue(!list[0].builtIn)
        assertTrue(list[1].builtIn)
    }

    @Test
    fun `custom equal to default makes one entry`() {
        val list = migrateIfNeeded("HTTPS://DEFAULT.EXAMPLE/", listOf(default))
        assertEquals(1, list.size)
        assertEquals("My server", list[0].label)
        assertEquals(default, list[0].address)
    }

    @Test
    fun `invalid custom is ignored`() {
        val list = migrateIfNeeded("http://bad.example", listOf(default))
        assertEquals(1, list.size)
        assertEquals("Default", list[0].label)
    }

    @Test
    fun `several defaults are numbered and deduplicated`() {
        val list = migrateIfNeeded(
            null,
            listOf("https://a.example", "https://a.example/", "https://b.example", "https://c.example"),
        )
        assertEquals(listOf("Default", "Default 2", "Default 3"), list.map { it.label })
        assertEquals(listOf("https://a.example", "https://b.example", "https://c.example"), list.map { it.address })
        assertTrue(list.all { it.builtIn })
    }

    @Test
    fun `already migrated list is unchanged and not rewritten`() {
        val existing = listOf(ServerEntry("fixedid1", "Mine", default, true, false))
        val store = InMemoryServerListStore(existing)
        var defaultsCalled = false
        val result = migrateIfNeeded(store, "https://other.example") {
            defaultsCalled = true
            listOf(default)
        }
        assertEquals(existing, result)
        assertEquals(existing, store.load())
        assertTrue(!defaultsCalled)
    }

    @Test
    fun `missing store is migrated and persisted`() {
        val store = InMemoryServerListStore()
        val result = migrateIfNeeded(store, "https://custom.example") { listOf(default) }
        assertEquals(result, store.load())
        assertEquals(2, result.size)
    }

    @Test
    fun `migration caps at twelve entries`() {
        val defaults = (1..15).map { "https://server$it.example" }
        assertEquals(12, migrateIfNeeded(null, defaults).size)
    }
}
