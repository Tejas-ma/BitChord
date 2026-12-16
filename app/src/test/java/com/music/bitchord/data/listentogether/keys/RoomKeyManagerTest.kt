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
import com.music.bitchord.data.listentogether.invite.InviteKeyHolder
import com.music.bitchord.data.listentogether.invite.InviteKeyParser
import com.music.bitchord.data.listentogether.invite.InviteKeyResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RoomKeyManagerTest {

    private val code = "ABC123"
    private val server = "https://s.example"
    private val key = RoomKey.fromBase64Url(ChatVectorFixture.KEY)!!
    private val newerKey = RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32) { 9 }))!!
    private val generatedKey = RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32) { 11 }))!!
    private val publicBase = "https://invites.example/invite"
    private var now = 1_000L

    @Before
    fun setUp() = InviteKeyHolder.clear()

    @After
    fun tearDown() = InviteKeyHolder.clear()

    private fun manager(storage: RoomKeyStorage, base: () -> String = { publicBase }) =
        RoomKeyManager(
            storage = storage,
            holder = InviteKeyHolder,
            nowMs = { now },
            random = { generatedKey },
            publicInviteBase = base,
        )

    @Test
    fun `resolveForJoin takes from holder persists it and returns it`() {
        val storage = InMemoryRoomKeyStorage()
        InviteKeyHolder.put(code, server, key, now)
        val manager = manager(storage)
        assertEquals(key, manager.resolveForJoin(code, server))
        assertEquals(key, storage.get(server, code, now))
    }

    @Test
    fun `resolveForJoin reads storage when holder is empty for recovery`() {
        val storage = InMemoryRoomKeyStorage()
        storage.put(server, code, key, now)
        val manager = manager(storage)
        assertEquals(key, manager.resolveForJoin(code, server))
        assertNull(InviteKeyHolder.take(code, server, now))
    }

    @Test
    fun `newer holder key replaces the stored key`() {
        val storage = InMemoryRoomKeyStorage()
        storage.put(server, code, key, now)
        InviteKeyHolder.put(code, server, newerKey, now)
        val manager = manager(storage)
        assertEquals(newerKey, manager.resolveForJoin(code, server))
        assertEquals(newerKey, storage.get(server, code, now))
    }

    @Test
    fun `createForNewParty stores the generated key`() {
        val storage = InMemoryRoomKeyStorage()
        val manager = manager(storage)
        assertEquals(generatedKey, manager.createForNewParty(code, server))
        assertEquals(generatedKey, storage.get(server, code, now))
    }

    @Test
    fun `remove deletes the stored key and purgeExpired drops old keys`() {
        val storage = InMemoryRoomKeyStorage()
        val manager = manager(storage)
        manager.storeKey(code, server, key)
        manager.remove(code, server)
        assertNull(storage.get(server, code, now))

        manager.storeKey(code, server, key)
        now += RoomKeyFormat.TTL_MS + 1
        manager.purgeExpired()
        assertNull(storage.get(server, code, now))
    }

    @Test
    fun `inviteLinks round trip through InviteKeyParser with the base lambda`() {
        val storage = InMemoryRoomKeyStorage()
        val manager = manager(storage)
        val links = manager.inviteLinks(code, server, key)
        assertTrue(links.webLink.startsWith("$publicBase/"))
        val web = InviteKeyParser.parse(links.webLink)
        assertEquals(InviteKeyResult.Found(key), web)
        assertEquals(code, InviteKeyParser.parseCode(links.webLink))
        val app = InviteKeyParser.parse(links.appLink)
        assertEquals(InviteKeyResult.Found(key), app)
        assertEquals(code, InviteKeyParser.parseCode(links.appLink))
    }

    @Test
    fun `the public invite base comes from the lambda and is not hard coded`() {
        val storage = InMemoryRoomKeyStorage()
        val first = manager(storage) { "https://one.example/invite" }.inviteLinks(code, server, key)
        val second = manager(storage) { "https://two.example/invite/" }.inviteLinks(code, server, key)
        assertTrue(first.webLink.startsWith("https://one.example/invite/"))
        assertTrue(second.webLink.startsWith("https://two.example/invite/"))
        assertEquals(InviteKeyResult.Found(key), InviteKeyParser.parse(second.webLink))
    }
}
