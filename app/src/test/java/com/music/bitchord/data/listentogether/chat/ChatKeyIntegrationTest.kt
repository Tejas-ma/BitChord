/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.chat

import com.music.bitchord.data.listentogether.crypto.Base64Url
import com.music.bitchord.data.listentogether.crypto.ChatCipher
import com.music.bitchord.data.listentogether.crypto.ChatVectorFixture
import com.music.bitchord.data.listentogether.crypto.RoomKey
import com.music.bitchord.data.listentogether.invite.InviteKeyHolder
import com.music.bitchord.data.listentogether.invite.InviteKeyParser
import com.music.bitchord.data.listentogether.invite.InviteKeyResult
import com.music.bitchord.data.listentogether.invite.InviteLinkBuilder
import com.music.bitchord.data.listentogether.keys.InMemoryRoomKeyStorage
import com.music.bitchord.data.listentogether.keys.RoomKeyFormat
import com.music.bitchord.data.listentogether.keys.RoomKeyManager
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChatKeyIntegrationTest {

    private val code = "ABC123"
    private val otherCode = "XYZ789"
    private val server = "https://s.example"
    private val selfId = "m-self"
    private val key = RoomKey.fromBase64Url(ChatVectorFixture.KEY)!!
    private val generatedKey = RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32) { 11 }))!!
    private val ready = setOf("chat", "chat-e2ee")
    private val publicBase = "https://invites.example/invite"
    private var now = 1_000L

    @Before
    fun setUp() = InviteKeyHolder.clear()

    @After
    fun tearDown() = InviteKeyHolder.clear()

    private fun storage() = InMemoryRoomKeyStorage()

    private fun manager(storage: InMemoryRoomKeyStorage) = RoomKeyManager(
        storage = storage,
        holder = InviteKeyHolder,
        nowMs = { now },
        random = { generatedKey },
        publicInviteBase = { publicBase },
    )

    private fun box(storage: InMemoryRoomKeyStorage): ChatInbox =
        ChatInbox(clock = { now }, keyManager = manager(storage))

    private fun encryptedFrame(memberId: String, key: RoomKey = this.key): JsonObject {
        val encrypted = ChatCipher.encrypt("secret hello", code, memberId, key)
            as ChatCipher.EncryptResult.Encrypted
        return buildJsonObject {
            put("type", "chat")
            put("memberId", memberId)
            put("displayName", "Alice")
            put("enc", 1)
            put("nonce", encrypted.nonce)
            put("ct", encrypted.ct)
            put("atMs", 10)
        }
    }


    @Test
    fun `attachKeyStorage attaches persistence and purgeExpiredKeys drops old entries`() {
        val storage = storage()
        val oldKey = key
        storage.put(server, otherCode, oldKey, now - RoomKeyFormat.TTL_MS - 1)
        val inbox = ChatInbox(clock = { now })
        inbox.attachKeyStorage(storage) { publicBase }
        inbox.purgeExpiredKeys()
        assertNull(storage.get(server, otherCode, now))
        inbox.markCreatedParty()
        inbox.onWelcome(ready, code, server, selfId)
        assertEquals(ChatAvailability.EncryptedReady, inbox.availability.value)
        val stored = storage.get(server, code, now)
        assertNotNull(stored)
        val links = inbox.currentInviteLinks()
        assertNotNull(links)
        assertEquals(InviteKeyResult.Found(stored!!), InviteKeyParser.parse(links!!.webLink))
    }

    @Test
    fun `created party with e2ee gets a key at welcome and invite links`() {
        val storage = storage()
        val box = box(storage)
        box.markCreatedParty()
        box.onWelcome(ready, code, server, selfId)
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        assertEquals(generatedKey, storage.get(server, code, now))
        val links = box.currentInviteLinks()
        assertNotNull(links)
        assertTrue(links!!.webLink.startsWith("$publicBase/"))
        assertEquals(InviteKeyResult.Found(generatedKey), InviteKeyParser.parse(links.webLink))
        assertEquals(InviteKeyResult.Found(generatedKey), InviteKeyParser.parse(links.appLink))
    }

    @Test
    fun `created party without e2ee gets no key and keeps old availability`() {
        val storage = storage()
        val box = box(storage)
        box.markCreatedParty()
        box.onWelcome(setOf("chat"), code, server, selfId)
        assertEquals(ChatAvailability.PlainOnly, box.availability.value)
        assertNull(storage.get(server, code, now))
        assertNull(box.currentInviteLinks())

        box.markCreatedParty()
        box.onWelcome(emptySet(), otherCode, server, selfId)
        assertEquals(ChatAvailability.Unavailable, box.availability.value)
        assertNull(storage.get(server, otherCode, now))

        storage.put(server, otherCode, key, now)
        InviteKeyHolder.put(otherCode, server, key, now)
        box.onWelcome(setOf("chat"), otherCode, server, selfId)
        assertEquals(ChatAvailability.PlainOnly, box.availability.value)
        assertNull(storage.get(server, otherCode, now))
        assertNull(box.currentInviteLinks())
    }

    @Test
    fun `created party only creates a key in encrypted mode`() {
        val storage = storage()
        val box = box(storage)
        box.setMode(ChatMode.Plain)
        box.markCreatedParty()
        box.onWelcome(ready, code, server, selfId)
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        assertNull(storage.get(server, code, now))
        assertNull(box.currentInviteLinks())
    }

    @Test
    fun `join with a holder key persists it and enables invite links`() {
        val storage = storage()
        InviteKeyHolder.put(code, server, key, now)
        val box = box(storage)
        box.onWelcome(ready, code, server, selfId)
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        assertEquals(key, storage.get(server, code, now))
        val links = box.currentInviteLinks()
        assertNotNull(links)
        assertEquals(InviteKeyResult.Found(key), InviteKeyParser.parse(links!!.webLink))
    }

    @Test
    fun `join without a key reaches EncryptedNeedsKey`() {
        val box = box(storage())
        box.onWelcome(ready, code, server, selfId)
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        assertNull(box.currentInviteLinks())
    }

    @Test
    fun `submitKeyText accepts an invite link and decrypts retained messages`() {
        val storage = storage()
        val box = box(storage)
        box.onWelcome(ready, code, server, selfId)
        box.onFrame(encryptedFrame("m-other"))
        assertEquals(
            ChatContent.Unreadable(ChatContent.Unreadable.Reason.NoKey),
            box.messages.value.single().content,
        )
        val link = InviteLinkBuilder.build(code, server, key, publicBase).webLink
        assertTrue(box.submitKeyText(link))
        assertEquals("secret hello", (box.messages.value.single().content as ChatContent.Text).text)
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        assertEquals(key, storage.get(server, code, now))
    }

    @Test
    fun `submitKeyText accepts a bare key and decrypts retained messages`() {
        val storage = storage()
        val box = box(storage)
        box.onWelcome(ready, code, server, selfId)
        box.onFrame(encryptedFrame("m-other"))
        assertTrue(box.submitKeyText("  ${key.toBase64Url()}  "))
        assertEquals("secret hello", (box.messages.value.single().content as ChatContent.Text).text)
        assertEquals(key, storage.get(server, code, now))
    }

    @Test
    fun `wrong or malformed key text returns false and changes nothing`() {
        val storage = storage()
        val box = box(storage)
        box.onWelcome(ready, code, server, selfId)
        box.onFrame(encryptedFrame("m-other"))
        val badTexts = listOf(
            "",
            "not-a-key",
            "A".repeat(42),
            "A".repeat(42) + "!",
            "A".repeat(43) + "=",
            "https://invites.example/invite/$code#k=short",
            "https://invites.example/invite?k=${key.toBase64Url()}",
        )
        for (text in badTexts) {
            assertFalse(box.submitKeyText(text))
        }
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        assertEquals(
            ChatContent.Unreadable(ChatContent.Unreadable.Reason.NoKey),
            box.messages.value.single().content,
        )
        assertNull(storage.get(server, code, now))
    }

    @Test
    fun `clearKey removes the stored key and submitKeyText works again`() {
        val storage = storage()
        val box = box(storage)
        box.onWelcome(ready, code, server, selfId)
        assertTrue(box.submitKeyText(key.toBase64Url()))
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        assertEquals(key, storage.get(server, code, now))

        box.clearKey()

        assertNull(storage.get(server, code, now))
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        assertTrue(box.submitKeyText(key.toBase64Url()))
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        assertEquals(key, storage.get(server, code, now))
    }

    @Test
    fun `onLeave removes the stored key for the current room`() {
        val storage = storage()
        val box = box(storage)
        box.onWelcome(ready, code, server, selfId)
        assertTrue(box.submitKeyText(key.toBase64Url()))
        assertEquals(key, storage.get(server, code, now))
        box.onLeave()
        assertNull(storage.get(server, code, now))
        assertNull(box.currentInviteLinks())
        box.onWelcome(ready, code, server, selfId)
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
    }

    @Test
    fun `forgetStoredKey removes only the named room key and keeps the current state`() {
        val storage = storage()
        val oldServer = "https://old.example"
        val oldKey = RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32) { 5 }))!!
        storage.put(oldServer, otherCode, oldKey, now)
        storage.put(server, otherCode, key, now)
        val box = box(storage)
        box.onWelcome(ready, code, server, selfId)
        box.setKey(key)

        box.forgetStoredKey(otherCode, oldServer)

        assertNull(storage.get(oldServer, otherCode, now))
        assertEquals(key, storage.get(server, otherCode, now))
        assertEquals(key, storage.get(server, code, now))
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        assertNotNull(box.currentInviteLinks())
    }

    @Test
    fun `markCreatedParty is one-shot`() {
        val storage = storage()
        val box = box(storage)
        box.markCreatedParty()
        box.onWelcome(ready, code, server, selfId)
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        box.onWelcome(ready, otherCode, server, selfId)
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        assertNull(storage.get(server, otherCode, now))
    }

    @Test
    fun `onLeave clears the pending created flag`() {
        val storage = storage()
        val box = box(storage)
        box.markCreatedParty()
        box.onLeave()
        box.onWelcome(ready, code, server, selfId)
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        assertNull(storage.get(server, code, now))
    }
}
