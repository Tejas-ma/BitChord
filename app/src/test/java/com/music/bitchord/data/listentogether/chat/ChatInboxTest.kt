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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChatInboxTest {

    private val code = "ABC123"
    private val selfId = "m-self"
    private val key = RoomKey.fromBase64Url(ChatVectorFixture.KEY)!!
    private val wrongKey = RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32) { 7 }))!!
    private var now = 1_000L

    @Before
    fun setUp() = InviteKeyHolder.clear()

    @After
    fun tearDown() = InviteKeyHolder.clear()

    private fun inbox() = ChatInbox(clock = { now })

    private fun inboxWithKey(): ChatInbox {
        val box = inbox()
        box.onWelcome(readyFeatures(), code, "https://s.example", selfId)
        box.setKey(key)
        return box
    }

    private fun readyFeatures() = setOf("chat", "chat-e2ee")

    private fun plainFrame(
        memberId: String = selfId,
        text: String = "hello",
        atMs: Long = 10,
        name: String = "Alice",
    ): JsonObject = buildJsonObject {
        put("type", "chat")
        put("memberId", memberId)
        put("displayName", name)
        put("text", text)
        put("atMs", atMs)
    }

    private fun encryptedFrame(
        memberId: String,
        nonce: String,
        ct: String,
        atMs: Long = 10,
        name: String = "Alice",
    ): JsonObject = buildJsonObject {
        put("type", "chat")
        put("memberId", memberId)
        put("displayName", name)
        put("enc", 1)
        put("nonce", nonce)
        put("ct", ct)
        put("atMs", atMs)
    }

    private fun encryptFor(
        text: String,
        memberId: String,
        partyCode: String = code,
        roomKey: RoomKey = key,
    ): ChatCipher.EncryptResult.Encrypted =
        ChatCipher.encrypt(text, partyCode, memberId, roomKey) as ChatCipher.EncryptResult.Encrypted

    // -------------------------------------------------------- availability --

    @Test
    fun `availability covers every feature and key combination`() {
        val box = inboxWithKey()
        box.onWelcome(emptySet(), code, null, selfId)
        assertEquals(ChatAvailability.Unavailable, box.availability.value)
        box.onWelcome(setOf("other"), code, null, selfId)
        assertEquals(ChatAvailability.Unavailable, box.availability.value)

        box.onWelcome(setOf("chat"), code, null, selfId)
        assertEquals(ChatAvailability.PlainOnly, box.availability.value)
        box.setKey(key)
        assertEquals(ChatAvailability.PlainOnly, box.availability.value)
        box.clearKey()

        box.onWelcome(readyFeatures(), code, null, selfId)
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        box.setKey(key)
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        box.clearKey()
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
    }

    @Test
    fun `welcome takes a key from the invite holder`() {
        InviteKeyHolder.put(code, "https://s.example", key)
        val box = inbox()
        box.onWelcome(readyFeatures(), code, "https://s.example", selfId)
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
    }

    @Test
    fun `welcome for a different party clears old messages and pending ciphertexts`() {
        val box = inbox()
        box.onWelcome(readyFeatures(), code, null, selfId)
        val encrypted = encryptFor("before", "m-other")
        box.onFrame(encryptedFrame("m-other", encrypted.nonce, encrypted.ct))
        box.onFrame(plainFrame(memberId = "m-other", text = "plain"))
        assertEquals(2, box.messages.value.size)
        box.onWelcome(readyFeatures(), "OTHER1", null, selfId)
        assertTrue(box.messages.value.isEmpty())
        box.setKey(key)
        assertTrue(box.messages.value.isEmpty())
    }

    @Test
    fun `reconnect to the same party keeps messages guard key and mode`() {
        val server = "https://s.example"
        val box = inbox()
        box.onWelcome(readyFeatures(), code, server, selfId)
        box.setKey(key)
        box.setMode(ChatMode.Plain)
        val e = encryptFor("once", "m-other")
        val encrypted = encryptedFrame("m-other", e.nonce, e.ct)
        box.onFrame(encrypted)
        for (i in 1..4) {
            box.onFrame(plainFrame(memberId = "m-other", text = "msg$i"))
        }
        assertEquals(5, box.messages.value.size)

        box.onWelcome(readyFeatures(), code, server, selfId)

        assertEquals(5, box.messages.value.size)
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        assertEquals(ChatMode.Plain, box.mode.value)
        box.onFrame(encrypted)
        assertEquals(5, box.messages.value.size)
    }

    @Test
    fun `reconnect takes a new key from the invite holder when one is waiting`() {
        val server = "https://s.example"
        val box = inbox()
        box.onWelcome(readyFeatures(), code, server, selfId)
        box.setKey(wrongKey)
        box.onFrame(plainFrame(memberId = "m-other", text = "kept"))
        InviteKeyHolder.put(code, server, key)

        box.onWelcome(readyFeatures(), code, server, selfId)

        assertEquals(1, box.messages.value.size)
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)
        val sent = mutableListOf<JsonObject>()
        assertEquals(SendResult.Sent, box.sendChat("hi") { sent.add(it); true })
        val frame = sent.single()
        val nonce = (frame["nonce"] as kotlinx.serialization.json.JsonPrimitive).content
        val ct = (frame["ct"] as kotlinx.serialization.json.JsonPrimitive).content
        val opened = ChatCipher.decrypt(nonce, ct, code, selfId, key)
        assertEquals(ChatCipher.DecryptResult.Decrypted("hi"), opened)
    }

    @Test
    fun `same code on a different server clears messages guard and key`() {
        val box = inbox()
        box.onWelcome(readyFeatures(), code, "https://a.example", selfId)
        box.setKey(key)
        val e = encryptFor("once", "m-other")
        val encrypted = encryptedFrame("m-other", e.nonce, e.ct)
        box.onFrame(encrypted)
        box.onFrame(plainFrame(memberId = "m-other", text = "hello"))
        assertEquals(2, box.messages.value.size)

        box.onWelcome(readyFeatures(), code, "https://b.example", selfId)

        assertTrue(box.messages.value.isEmpty())
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        box.setKey(key)
        box.onFrame(encrypted)
        assertEquals(1, box.messages.value.size)
    }

    @Test
    fun `different code on the same server clears messages guard and key`() {
        val server = "https://s.example"
        val box = inbox()
        box.onWelcome(readyFeatures(), code, server, selfId)
        box.setKey(key)
        val e = encryptFor("once", "m-other")
        val encrypted = encryptedFrame("m-other", e.nonce, e.ct)
        box.onFrame(encrypted)
        box.onFrame(plainFrame(memberId = "m-other", text = "hello"))
        assertEquals(2, box.messages.value.size)

        box.onWelcome(readyFeatures(), "XYZ789", server, selfId)

        assertTrue(box.messages.value.isEmpty())
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
    }

    @Test
    fun `reconnect without chat feature hides messages from sending`() {
        val server = "https://s.example"
        val box = inbox()
        box.onWelcome(readyFeatures(), code, server, selfId)
        box.setKey(key)
        box.onFrame(plainFrame(memberId = "m-other", text = "kept"))
        assertEquals(1, box.messages.value.size)

        box.onWelcome(setOf("chat-e2ee"), code, server, selfId)

        assertEquals(ChatAvailability.Unavailable, box.availability.value)
        assertEquals(1, box.messages.value.size)
        val sent = mutableListOf<JsonObject>()
        assertEquals(SendResult.ChatUnavailable, box.sendChat("hi") { sent.add(it); true })
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `messages after a reconnect keep ordering and the 200 cap`() {
        val server = "https://s.example"
        val box = inbox()
        box.onWelcome(readyFeatures(), code, server, selfId)
        for (i in 1..150) {
            box.onFrame(plainFrame(memberId = "m-$i", text = "msg$i", atMs = i.toLong()))
        }
        box.onWelcome(readyFeatures(), code, server, selfId)
        for (i in 151..250) {
            box.onFrame(plainFrame(memberId = "m-$i", text = "msg$i", atMs = i.toLong()))
        }
        val messages = box.messages.value
        assertEquals(200, messages.size)
        assertEquals("m-51", messages.first().memberId)
        assertEquals("m-250", messages.last().memberId)
        assertEquals((51..250).map { "m-$it" }, messages.map { it.memberId })
        assertEquals(messages.map { it.localId }.sorted(), messages.map { it.localId })
    }

    // ------------------------------------------------------------- receive --

    @Test
    fun `plain message is cleaned and marked not encrypted`() {
        val box = inboxWithKey()
        box.onFrame(plainFrame(memberId = "m-other", text = "  a\u0000b\u202Ec  ", atMs = 55, name = "Bob"))
        val message = box.messages.value.single()
        assertEquals("abc", (message.content as ChatContent.Text).text)
        assertFalse((message.content as ChatContent.Text).encrypted)
        assertEquals("m-other", message.memberId)
        assertEquals("Bob", message.displayName)
        assertEquals(55L, message.atMs)
        assertEquals(1_000L, message.receivedAtMs)
        assertFalse(message.isSelf)
    }

    @Test
    fun `isSelf compares the member id with the welcome self id`() {
        val box = inboxWithKey()
        box.onFrame(plainFrame(memberId = selfId, text = "mine"))
        box.onFrame(plainFrame(memberId = "m-other", text = "theirs"))
        assertEquals(listOf(true, false), box.messages.value.map { it.isSelf })
    }

    @Test
    fun `messages keep arrival order and the 200 cap drops oldest`() {
        val box = inboxWithKey()
        for (i in 1..205) {
            box.onFrame(plainFrame(memberId = "m-$i", text = "msg$i", atMs = i.toLong()))
        }
        val messages = box.messages.value
        assertEquals(200, messages.size)
        assertEquals("m-6", messages.first().memberId)
        assertEquals("m-205", messages.last().memberId)
        assertEquals(messages.map { it.localId }.sorted(), messages.map { it.localId })
    }

    @Test
    fun `encrypted message decrypts with the held key`() {
        val box = inboxWithKey()
        val e = encryptFor("secret hello", "m-other")
        box.onFrame(encryptedFrame("m-other", e.nonce, e.ct))
        val content = box.messages.value.single().content as ChatContent.Text
        assertEquals("secret hello", content.text)
        assertTrue(content.encrypted)
    }

    @Test
    fun `encrypted message without a key becomes readable after setKey`() {
        val box = inbox()
        box.onWelcome(readyFeatures(), code, null, selfId)
        val e = encryptFor("waiting", "m-other")
        box.onFrame(encryptedFrame("m-other", e.nonce, e.ct))
        assertEquals(
            ChatContent.Unreadable(ChatContent.Unreadable.Reason.NoKey),
            box.messages.value.single().content,
        )
        box.setKey(key)
        val content = box.messages.value.single().content as ChatContent.Text
        assertEquals("waiting", content.text)
        assertTrue(content.encrypted)
    }

    @Test
    fun `wrong key gives AuthFailed and setKey with the right key decrypts it`() {
        val box = inbox()
        box.onWelcome(readyFeatures(), code, null, selfId)
        box.setKey(wrongKey)
        val e = encryptFor("recoverable", "m-other")
        box.onFrame(encryptedFrame("m-other", e.nonce, e.ct))
        assertEquals(
            ChatContent.Unreadable(ChatContent.Unreadable.Reason.AuthFailed),
            box.messages.value.single().content,
        )
        box.setKey(wrongKey)
        assertEquals(
            ChatContent.Unreadable(ChatContent.Unreadable.Reason.AuthFailed),
            box.messages.value.single().content,
        )
        box.setKey(key)
        assertEquals("recoverable", (box.messages.value.single().content as ChatContent.Text).text)
    }

    @Test
    fun `tampered ciphertext gives AuthFailed`() {
        val box = inboxWithKey()
        val e = encryptFor("original", "m-other")
        val sealed = Base64Url.decode(e.ct)!!
        sealed[0] = (sealed[0].toInt() xor 1).toByte()
        box.onFrame(encryptedFrame("m-other", e.nonce, Base64Url.encode(sealed)))
        assertEquals(
            ChatContent.Unreadable(ChatContent.Unreadable.Reason.AuthFailed),
            box.messages.value.single().content,
        )
    }

    @Test
    fun `bad ciphertext format gives BadFormat`() {
        val box = inboxWithKey()
        val e = encryptFor("broken", "m-other")
        box.onFrame(encryptedFrame("m-other", "not-base64!", e.ct))
        assertEquals(
            ChatContent.Unreadable(ChatContent.Unreadable.Reason.BadFormat),
            box.messages.value.single().content,
        )
    }

    @Test
    fun `replayed nonce is dropped`() {
        val box = inboxWithKey()
        val e = encryptFor("once", "m-other")
        val frame = encryptedFrame("m-other", e.nonce, e.ct)
        box.onFrame(frame)
        box.onFrame(frame)
        assertEquals(1, box.messages.value.size)
    }

    @Test
    fun `malformed frames are ignored silently`() {
        val box = inboxWithKey()
        val e = encryptFor("x", "m-other")
        val bad = listOf(
            buildJsonObject {},
            buildJsonObject { put("type", "chat") },
            buildJsonObject { put("type", "chat"); put("memberId", "m"); put("displayName", "A") },
            buildJsonObject {
                put("type", "chat"); put("memberId", "m"); put("displayName", "A"); put("atMs", 1)
            },
            buildJsonObject {
                put("type", "chat"); put("memberId", 7); put("displayName", "A")
                put("text", "x"); put("atMs", 1)
            },
            buildJsonObject {
                put("type", "chat"); put("memberId", "m"); put("displayName", "A")
                put("text", "x"); put("atMs", "1")
            },
            buildJsonObject {
                put("type", "chat"); put("memberId", "m"); put("displayName", "A")
                put("enc", "1"); put("nonce", e.nonce); put("ct", e.ct); put("atMs", 1)
            },
            buildJsonObject {
                put("type", "chat"); put("memberId", "m"); put("displayName", "A")
                put("enc", 2); put("nonce", e.nonce); put("ct", e.ct); put("atMs", 1)
            },
            buildJsonObject {
                put("type", "chat"); put("memberId", "m"); put("displayName", "A")
                put("enc", 1); put("nonce", 5); put("ct", e.ct); put("atMs", 1)
            },
            buildJsonObject {
                put("type", "chat"); put("memberId", "m"); put("displayName", "A")
                put("enc", 1); put("nonce", e.nonce); put("atMs", 1)
            },
        )
        for (frame in bad) box.onFrame(frame)
        assertTrue(box.messages.value.isEmpty())
    }
}
