/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.keyshare

import com.music.bitchord.data.listentogether.crypto.Base64Url
import com.music.bitchord.data.listentogether.crypto.ChatCipher
import com.music.bitchord.data.listentogether.crypto.RoomKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyShareEdgeCaseTest {
    private val hostId = "m_host01"
    private val aliceId = "m_alice01"
    private val bobId = "m_bob01"

    private fun keyFrameFor(
        distributorId: String,
        version: Int,
        roomKey: ByteArray,
        recipientId: String,
        recipientPublic: ByteArray,
        nonce: ByteArray,
    ): KeyMessage {
        val pair = KeyShareCrypto.generateKeyPair()
        val wrapped = KeyShareCrypto.wrapRoomKey(
            roomKey,
            version,
            "ABC123",
            distributorId,
            recipientId,
            pair.privateKey,
            recipientPublic,
            nonce,
        )
        val publicKey = pair.publicKey.copyOf()
        pair.zeroize()
        return KeyMessage(version, publicKey, listOf(KeyEntry(recipientId, nonce, wrapped)))
    }

    @Test
    fun `same version tie adopts the smaller distributor id`() {
        val clock = FakeClock()
        val key1 = ByteArray(32) { 1 }
        val keyA = ByteArray(32) { 2 }
        val keyB = ByteArray(32) { 3 }
        val me = newSession("m_me", clock, 1, initialKey = key1, initialKeyVersion = 1)
        val roster = listOf(RosterMember("m_me", false), RosterMember("m_a", false), RosterMember("m_b", true))
        me.start(roster)

        val nonce = NonceCounter()
        val fromB = keyFrameFor("m_b", 2, keyB, "m_me", me.ephemeral.publicKey, ByteArray(12) { 4 })
        me.receiveFrame("m_b", nonce.next(), Base64Url.encode(encodeKey(fromB)))
        assertEquals(2, me.currentKeyVersion())
        assertEquals("m_b", me.currentDistributor)

        val fromA = keyFrameFor("m_a", 2, keyA, "m_me", me.ephemeral.publicKey, ByteArray(12) { 5 })
        me.receiveFrame("m_a", nonce.next(), Base64Url.encode(encodeKey(fromA)))
        assertTrue(me.keys[0].key.contentEquals(keyA))
        assertEquals("m_a", me.currentDistributor)
    }

    @Test
    fun `key frames split by the size limit`() {
        val clock = FakeClock()
        val host = newSession(hostId, clock, 1, createKey = true, maxFrameBytes = 69 + 2 * 64)
        val ids = listOf("m_a", "m_b", "m_c")
        val roster = listOf(RosterMember(hostId, true)) + ids.map { RosterMember(it, false) }
        host.start(roster)
        for (id in ids) {
            val pair = KeyShareCrypto.generateKeyPair()
            host.knownKeys[id] = KnownMemberKey(pair.publicKey.copyOf(), 0, false)
            pair.zeroize()
        }
        host.sendKeyForRecipients(ids, 1, host.keys[0].key)
        val sizes = host.outbox.mapNotNull { (it as? KeyMessage)?.entries?.size }
        assertEquals(listOf(2, 1), sizes)

        val outputs = host.tick()
        val sent = outputs.frames.map { it.message }.filterIsInstance<KeyMessage>()
        assertEquals(listOf(2, 1), sent.map { it.entries.size })
    }

    @Test
    fun `chat too long splits a multi entry key frame`() {
        val clock = FakeClock()
        val host = newSession(hostId, clock, 1, createKey = true)
        val roster = listOf(RosterMember(hostId, true), RosterMember("m_a", false), RosterMember("m_b", false))
        host.start(roster)
        val pairA = KeyShareCrypto.generateKeyPair()
        val pairB = KeyShareCrypto.generateKeyPair()
        val message = keyFrameFor2(hostId, 1, host.keys[0].key, listOf("m_a" to pairA.publicKey, "m_b" to pairB.publicKey))
        pairA.zeroize()
        pairB.zeroize()
        host.outbox.add(message)
        host.tick()
        assertEquals(2, (host.lastAttempt as KeyMessage).entries.size)
        clock.advance(6000)

        val split = host.onServerError("chat_too_long")
        val frames = split.frames.map { it.message }.filterIsInstance<KeyMessage>()
        assertEquals(listOf(1, 1), frames.map { it.entries.size })
    }

    private fun keyFrameFor2(
        distributorId: String,
        version: Int,
        roomKey: ByteArray,
        recipients: List<Pair<String, ByteArray>>,
    ): KeyMessage {
        val pair = KeyShareCrypto.generateKeyPair()
        val entries = recipients.mapIndexed { index, (id, publicKey) ->
            val nonce = ByteArray(12) { (index + 1).toByte() }
            val wrapped = KeyShareCrypto.wrapRoomKey(
                roomKey,
                version,
                "ABC123",
                distributorId,
                id,
                pair.privateKey,
                publicKey,
                nonce,
            )
            KeyEntry(id, nonce, wrapped)
        }
        val publicKey = pair.publicKey.copyOf()
        pair.zeroize()
        return KeyMessage(version, publicKey, entries)
    }

    @Test
    fun `rate limited empties the bucket and backs off`() {
        val clock = FakeClock()
        val host = newSession(hostId, clock, 1, createKey = true)
        val roster = listOf(RosterMember(hostId, true), RosterMember(aliceId, false))
        host.start(roster)
        host.onServerError("chat_rate_limited")
        assertTrue(host.tick().frames.isEmpty())
        clock.advance(1999)
        assertTrue(host.tick().frames.isEmpty())
        clock.advance(2)
        assertTrue(host.tick().frames.isNotEmpty())
    }

    @Test
    fun `version 255 refuses to rekey`() {
        val clock = FakeClock()
        val key = ByteArray(32) { 8 }
        val timing = DEFAULT_TIMING.copy(rekeyMinIntervalMs = 0)
        val host = newSession(hostId, clock, 1, initialKey = key, initialKeyVersion = 255, timing = timing)
        val roster = listOf(RosterMember(hostId, true), RosterMember(aliceId, false))
        host.start(roster)
        host.updateRoster(listOf(RosterMember(hostId, true)))
        clock.advance(1)
        val outputs = host.tick()
        assertTrue(outputs.events.any { it is KeyVersionLimit })
        assertEquals(255, host.currentKeyVersion())
    }

    @Test
    fun `magic prefix that fails to parse falls back to chat`() {
        val clock = FakeClock()
        val key = ByteArray(32) { 12 }
        val session = newSession(hostId, clock, 1, initialKey = key, initialKeyVersion = 1)
        session.start(listOf(RosterMember(hostId, true), RosterMember(aliceId, false)))
        val nonce = KeyShareCrypto.KEY_SHARE_MAGIC + ByteArray(8) { 0 }
        val sealed = ChatCipher.encryptWithNonce(
            "plain chat",
            nonce,
            "ABC123",
            aliceId,
            RoomKey.fromBase64Url(Base64Url.encode(key))!!,
        ) as ChatCipher.EncryptResult.Encrypted
        val nonceText = Base64Url.encode(nonce)
        val result = session.receiveFrame(aliceId, nonceText, sealed.ct)
        assertFalse(result.handled)
        assertEquals("plain chat", session.decryptChat(aliceId, nonceText, sealed.ct))
    }
}
