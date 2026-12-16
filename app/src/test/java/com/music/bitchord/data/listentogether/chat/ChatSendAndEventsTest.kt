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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChatSendAndEventsTest {

    private val code = "ABC123"
    private val selfId = "m-self"
    private val key = RoomKey.fromBase64Url(ChatVectorFixture.KEY)!!
    private val ready = setOf("chat", "chat-e2ee")

    @Before
    fun setUp() = InviteKeyHolder.clear()

    @After
    fun tearDown() = InviteKeyHolder.clear()

    private fun inbox() = ChatInbox(clock = { 1_000L })

    private fun readyInbox(withKey: Boolean = true): ChatInbox {
        val box = inbox()
        box.onWelcome(ready, code, null, selfId)
        if (withKey) box.setKey(key)
        return box
    }

    private fun collectEvents(box: ChatInbox, block: () -> Unit): List<ChatEvent> = runBlocking {
        val list = ArrayList<ChatEvent>()
        val job = launch(Dispatchers.Unconfined) { box.events.collect { list.add(it) } }
        block()
        job.cancel()
        list.toList()
    }

    private fun sendPlain(box: ChatInbox, text: String): Pair<SendResult, MutableList<JsonObject>> {
        val sent = mutableListOf<JsonObject>()
        val result = box.sendChat(text) { sent.add(it); true }
        return result to sent
    }

    // ------------------------------------------------------------- results --

    @Test
    fun `unavailable chat refuses before any other check`() {
        val box = inbox()
        val result = box.sendChat("hi") { true }
        assertEquals(SendResult.ChatUnavailable, result)
        box.onWelcome(setOf("chat"), code, null, selfId)
        box.onLeave()
        assertEquals(SendResult.ChatUnavailable, box.sendChat("hi") { true })
    }

    @Test
    fun `blank text is Empty and more than 300 code points is TooLong`() {
        val box = readyInbox()
        assertEquals(SendResult.Empty, box.sendChat("   ") { true })
        val ok = box.sendChat("a".repeat(300)) { true }
        assertEquals(SendResult.Sent, ok)
        val tooLong = box.sendChat("a".repeat(301)) { true }
        assertEquals(SendResult.TooLong, tooLong)
        val emoji = "\uD83D\uDE00".repeat(300)
        assertEquals(SendResult.Sent, box.sendChat(emoji) { true })
        assertEquals(SendResult.TooLong, box.sendChat(emoji + "\uD83D\uDE00") { true })
    }

    @Test
    fun `encrypted mode never downgrades to plaintext when e2ee is absent`() {
        val box = inbox()
        box.onWelcome(setOf("chat"), code, null, selfId)
        box.setKey(key)
        var sent = 0
        val result = box.sendChat("hi") { sent++; true }
        assertEquals(SendResult.EncryptionUnavailable, result)
        assertEquals(0, sent)
    }

    @Test
    fun `encrypted mode without a key needs a key and emits KeyMissing`() {
        val box = readyInbox(withKey = false)
        var sent = 0
        lateinit var result: SendResult
        val events = collectEvents(box) {
            result = box.sendChat("hi") { sent++; true }
        }
        assertEquals(SendResult.NeedsKey, result)
        assertEquals(0, sent)
        assertTrue(events.contains(ChatEvent.KeyMissing))
    }

    @Test
    fun `send lambda returning false is NotConnected`() {
        val box = readyInbox()
        assertEquals(SendResult.NotConnected, box.sendChat("hi") { false })
    }

    // ------------------------------------------------------- outgoing JSON --

    @Test
    fun `plain mode sends the exact plaintext frame`() {
        val box = inbox()
        box.onWelcome(setOf("chat"), code, null, selfId)
        box.setMode(ChatMode.Plain)
        val (result, sent) = sendPlain(box, "  a\u0000b\u202Ec  ")
        assertEquals(SendResult.Sent, result)
        val frame = sent.single()
        assertEquals(setOf("type", "text"), frame.keys)
        assertEquals("chat", (frame["type"] as JsonPrimitive).content)
        assertEquals("abc", (frame["text"] as JsonPrimitive).content)
    }

    @Test
    fun `plain mode is allowed with e2ee listed too`() {
        val box = readyInbox(withKey = false)
        box.setMode(ChatMode.Plain)
        val (result, sent) = sendPlain(box, "plain")
        assertEquals(SendResult.Sent, result)
        assertEquals(setOf("type", "text"), sent.single().keys)
    }

    @Test
    fun `encrypted frame has exact fields and decrypts with sender as associated data`() {
        val box = readyInbox()
        val sent = mutableListOf<JsonObject>()
        val result = box.sendChat("  encrypted hello  ") { sent.add(it); true }
        assertEquals(SendResult.Sent, result)
        val frame = sent.single()
        assertEquals(setOf("type", "enc", "nonce", "ct"), frame.keys)
        assertEquals("chat", (frame["type"] as JsonPrimitive).content)
        val enc = frame["enc"] as JsonPrimitive
        assertFalse(enc.isString)
        assertEquals("1", enc.content)
        val nonce = (frame["nonce"] as JsonPrimitive).content
        val ct = (frame["ct"] as JsonPrimitive).content
        assertFalse(nonce.contains('='))
        assertFalse(ct.contains('='))
        assertEquals(12, Base64Url.decode(nonce)!!.size)
        val opened = ChatCipher.decrypt(nonce, ct, code, selfId, key)
        assertEquals(ChatCipher.DecryptResult.Decrypted("encrypted hello"), opened)
        val wrongSender = ChatCipher.decrypt(nonce, ct, code, "m-other", key)
        assertEquals(
            ChatCipher.DecryptResult.Failure(ChatCipher.FailureReason.AuthFailed),
            wrongSender,
        )
    }

    // -------------------------------------------------------------- events --

    @Test
    fun `setKey emits KeyAccepted`() {
        val box = inbox()
        box.onWelcome(ready, code, null, selfId)
        val events = collectEvents(box) { box.setKey(key) }
        assertEquals(listOf<ChatEvent>(ChatEvent.KeyAccepted), events)
    }

    @Test
    fun `each chat error code is consumed and emitted`() {
        val box = readyInbox()
        val codes = listOf(
            "chat_empty",
            "chat_too_long",
            "chat_rate_limited",
            "chat_invalid",
            "chat_plaintext_refused",
        )
        for (codeName in codes) {
            var consumed = false
            val events = collectEvents(box) {
                consumed = box.onError(buildJsonObject { put("type", "error"); put("error", codeName) })
            }
            assertTrue(consumed)
            assertEquals(listOf<ChatEvent>(ChatEvent.Rejected(codeName)), events)
        }
    }

    @Test
    fun `non chat errors are not consumed`() {
        val box = readyInbox()
        val other = listOf("rate_limited", "bad_token", "no_such_party", "chat", "CHAT_EMPTY")
        for (codeName in other) {
            val events = collectEvents(box) {
                assertFalse(box.onError(buildJsonObject { put("type", "error"); put("error", codeName) }))
            }
            assertTrue(events.isEmpty())
        }
        assertFalse(box.onError(buildJsonObject { put("type", "error") }))
    }

    // --------------------------------------------------------------- leave --

    @Test
    fun `onLeave resets messages key features state and mode`() {
        val box = readyInbox()
        box.onFrame(buildJsonObject {
            put("type", "chat"); put("memberId", "m-other"); put("displayName", "B")
            put("text", "hello"); put("atMs", 1)
        })
        box.setMode(ChatMode.Plain)
        box.onLeave()
        assertTrue(box.messages.value.isEmpty())
        assertEquals(ChatAvailability.Unavailable, box.availability.value)
        assertEquals(ChatMode.Encrypted, box.mode.value)
        val sent = mutableListOf<JsonObject>()
        assertEquals(SendResult.ChatUnavailable, box.sendChat("hi") { sent.add(it); true })
        assertTrue(sent.isEmpty())
        box.onWelcome(ready, code, null, selfId)
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
    }
}
