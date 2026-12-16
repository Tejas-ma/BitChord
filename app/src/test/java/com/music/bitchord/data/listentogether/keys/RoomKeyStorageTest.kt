/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.keys

import com.music.bitchord.data.listentogether.crypto.Base64Url
import com.music.bitchord.data.listentogether.crypto.ChatVectorFixture
import com.music.bitchord.data.listentogether.crypto.RoomKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomKeyStorageTest {

    private val key = RoomKey.fromBase64Url(ChatVectorFixture.KEY)!!
    private val otherKey = RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32) { 7 }))!!

    private fun keyFor(index: Int): RoomKey =
        RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32) { index.toByte() }))!!

    private fun storage() = InMemoryRoomKeyStorage()

    @Test
    fun `put get and remove round trip`() {
        val store = storage()
        store.put("https://s.example", "ABC123", key, 1000L)
        assertEquals(key, store.get("https://s.example", "ABC123", 2000L))
        store.remove("https://s.example", "ABC123")
        assertNull(store.get("https://s.example", "ABC123", 2000L))
    }

    @Test
    fun `entry expires after 24 hours and get deletes it`() {
        val store = storage()
        val ttl = RoomKeyFormat.TTL_MS
        store.put("https://s.example", "ABC123", key, 1000L)
        assertEquals(key, store.get("https://s.example", "ABC123", 1000L + ttl))
        assertNull(store.get("https://s.example", "ABC123", 1000L + ttl + 1))
        assertTrue(store.entryNames().isEmpty())
    }

    @Test
    fun `purgeExpired keeps fresh entries and drops old ones`() {
        val store = storage()
        val ttl = RoomKeyFormat.TTL_MS
        store.put("https://s.example", "OLD111", key, 1_000L)
        store.put("https://s.example", "NEW222", otherKey, 1_000L + ttl)
        store.purgeExpired(1_000L + ttl + 1)
        assertNull(store.get("https://s.example", "OLD111", 1_000L + ttl + 1))
        assertEquals(otherKey, store.get("https://s.example", "NEW222", 1_000L + ttl + 1))
    }

    @Test
    fun `seventeenth entry evicts the oldest`() {
        val store = storage()
        for (i in 1..16) {
            store.put("https://s.example", "CODE%02d".format(i), keyFor(i), i.toLong())
        }
        store.put("https://s.example", "CODE17", keyFor(17), 17L)
        assertEquals(16, store.entryNames().size)
        assertNull(store.get("https://s.example", "CODE01", 100L))
        for (i in 2..17) {
            assertEquals(keyFor(i), store.get("https://s.example", "CODE%02d".format(i), 100L))
        }
    }

    @Test
    fun `entry names contain neither code nor server address`() {
        val store = storage()
        val server = "https://private.party.example:8443/base"
        val code = "SEKRET"
        store.put(server, code, key, 1_000L)
        val name = store.entryNames().single()
        assertFalse(name.contains(code))
        assertFalse(name.contains(code.lowercase()))
        assertFalse(name.contains("private"))
        assertFalse(name.contains("party.example"))
        assertFalse(name.contains("8443"))
        assertFalse(name.contains("base"))
        assertFalse(name.contains(":"))
        assertFalse(name.contains("/"))
    }

    @Test
    fun `same code on different servers does not collide`() {
        val store = storage()
        store.put("https://a.example", "ABC123", key, 1_000L)
        store.put("https://b.example", "ABC123", otherKey, 1_000L)
        assertEquals(key, store.get("https://a.example", "ABC123", 2_000L))
        assertEquals(otherKey, store.get("https://b.example", "ABC123", 2_000L))
    }

    @Test
    fun `server and code normalization matches equivalent forms`() {
        val store = storage()
        store.put("HTTPS://Example.COM:443/", "  abc123  ", key, 1_000L)
        assertEquals(key, store.get("https://example.com", "ABC123", 2_000L))
        assertEquals(key, store.get("https://EXAMPLE.com/", "abc123", 2_000L))

        store.put("HTTP://Host.Example:80/", "XYZ789", otherKey, 1_000L)
        assertEquals(otherKey, store.get("http://host.example", "XYZ789", 2_000L))
        assertEquals(otherKey, store.get("http://host.example:80", "XYZ789", 2_000L))

        val nonDefault = keyFor(9)
        store.put("https://host.example:8443/", "PORT99", nonDefault, 1_000L)
        assertEquals(nonDefault, store.get("https://host.example:8443", "PORT99", 2_000L))
        assertNull(store.get("https://host.example", "PORT99", 2_000L))
    }

    @Test
    fun `clear removes every entry`() {
        val store = storage()
        store.put("https://a.example", "ABC123", key, 1_000L)
        store.put("https://b.example", "ABC123", otherKey, 1_000L)
        store.clear()
        assertTrue(store.entryNames().isEmpty())
        assertNull(store.get("https://a.example", "ABC123", 2_000L))
    }

    @Test
    fun `normalized server and code hash to a deterministic name`() {
        assertEquals(
            RoomKeyFormat.entryName("HTTPS://Example.COM:443/", " abc123 "),
            RoomKeyFormat.entryName("https://example.com/", "ABC123"),
        )
    }
}
