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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyShareLifecycleTest {
    private val hostId = "m_host01"
    private val aliceId = "m_alice01"
    private val bobId = "m_bob01"
    private val carolId = "m_carol01"
    private val daveId = "m_dave01"

    private fun eventsFor(drained: List<Pair<String, Outputs>>, id: String): List<KeyShareEvent> =
        drained.filter { it.first == id }.flatMap { it.second.events }

    @Test
    fun `code only joiner gets the first room key`() {
        val clock = FakeClock()
        val host = newSession(hostId, clock, 1, createKey = true)
        val alice = newSession(aliceId, clock, 2)
        val roster = listOf(RosterMember(hostId, true), RosterMember(aliceId, false))
        val relay = Relay(mutableMapOf(hostId to host, aliceId to alice))

        relay.publish(hostId, host.start(roster))
        relay.publish(aliceId, alice.start(roster))
        relay.drain()
        clock.advance(500)
        relay.publish(hostId, host.tick())
        relay.drain()

        assertTrue(alice.holdsKey())
        assertEquals(1, alice.currentKeyVersion())
        assertEquals(host.currentSafetyCode(), alice.currentSafetyCode())
    }

    @Test
    fun `nine joiners get one batched key`() {
        val clock = FakeClock()
        val host = newSession(hostId, clock, 1, createKey = true)
        val joiners = (1..9).map { newSession("m_j$it", clock, it + 10) }
        val sessions = mutableMapOf(hostId to host)
        val roster = mutableListOf(RosterMember(hostId, true))
        for ((index, joiner) in joiners.withIndex()) {
            val id = "m_j${index + 1}"
            sessions[id] = joiner
            roster.add(RosterMember(id, false))
        }
        val relay = Relay(sessions)
        relay.publish(hostId, host.start(roster))
        for ((index, joiner) in joiners.withIndex()) relay.publish("m_j${index + 1}", joiner.start(roster))
        relay.drain()

        repeat(4) {
            clock.advance(5000)
            var produced = false
            for ((id, session) in sessions) {
                val out = session.tick()
                if (out.frames.isNotEmpty()) produced = true
                relay.publish(id, out)
            }
            relay.drain()
            if (!produced) return@repeat
        }

        for (joiner in joiners) {
            assertTrue(joiner.holdsKey())
            assertEquals(1, joiner.currentKeyVersion())
        }
    }

    @Test
    fun `kick then rekey stops the removed member`() {
        val clock = FakeClock()
        val timing = DEFAULT_TIMING.copy(rekeyMinIntervalMs = 0)
        val host = newSession(hostId, clock, 1, createKey = true, timing = timing)
        val alice = newSession(aliceId, clock, 2)
        val bob = newSession(bobId, clock, 3)
        val roster = listOf(RosterMember(hostId, true), RosterMember(aliceId, false), RosterMember(bobId, false))
        val relay = Relay(mutableMapOf(hostId to host, aliceId to alice, bobId to bob))
        for ((id, session) in relay.sessions) relay.publish(id, session.start(roster))
        relay.drain()
        clock.advance(500)
        relay.publish(hostId, host.tick())
        relay.drain()
        assertTrue(alice.holdsKey())
        assertTrue(bob.holdsKey())

        val afterKick = listOf(RosterMember(hostId, true), RosterMember(aliceId, false))
        relay.publish(hostId, host.updateRoster(afterKick))
        relay.publish(aliceId, alice.updateRoster(afterKick))
        relay.publish(bobId, bob.updateRoster(afterKick))
        clock.advance(1)
        relay.publish(hostId, host.tick())
        relay.drain()

        assertEquals(2, alice.currentKeyVersion())
        val chat = host.encryptChat("new key message")
        clock.advance(10_000)
        assertTrue(chat.release())
        assertEquals("new key message", alice.decryptChat(hostId, chat.nonce, chat.ct))
        assertNull(bob.decryptChat(hostId, chat.nonce, chat.ct))
    }

    @Test
    fun `host disconnect moves the rekey to the new host`() {
        val clock = FakeClock()
        val key = ByteArray(32) { (it + 1).toByte() }
        val timing = DEFAULT_TIMING.copy(rekeyMinIntervalMs = 0)
        val host = newSession(hostId, clock, 1, initialKey = key, initialKeyVersion = 1)
        val alice = newSession(aliceId, clock, 2, initialKey = key, initialKeyVersion = 1, timing = timing)
        val bob = newSession(bobId, clock, 3, initialKey = key, initialKeyVersion = 1)
        val oldRoster = listOf(RosterMember(hostId, true), RosterMember(aliceId, false), RosterMember(bobId, false))
        val relay = Relay(mutableMapOf(hostId to host, aliceId to alice, bobId to bob))
        for ((id, session) in relay.sessions) relay.publish(id, session.start(oldRoster))
        relay.drain()

        val newRoster = listOf(RosterMember(aliceId, true), RosterMember(bobId, false))
        relay.publish(aliceId, alice.updateRoster(newRoster))
        relay.publish(bobId, bob.updateRoster(newRoster))
        assertTrue(bob.ladders.any { it.kind == LadderKind.Migration })
        relay.drain()
        clock.advance(1)
        relay.publish(aliceId, alice.tick())
        relay.drain()

        assertEquals(2, bob.currentKeyVersion())
    }

    @Test
    fun `private mode serves admitted and refuses others`() {
        val clock = FakeClock()
        val key = ByteArray(32) { (it + 7).toByte() }
        val host = newSession(hostId, clock, 1, policy = DistributionPolicy.Private, initialKey = key, initialKeyVersion = 1)
        val alice = newSession(aliceId, clock, 2, initialKey = key, initialKeyVersion = 1)
        val bob = newSession(bobId, clock, 3)
        val roster = listOf(RosterMember(hostId, true), RosterMember(aliceId, false), RosterMember(bobId, false))
        val relay = Relay(mutableMapOf(hostId to host, aliceId to alice, bobId to bob))
        for ((id, session) in relay.sessions) relay.publish(id, session.start(roster))
        val drained = relay.drain()

        assertTrue(drained.flatMap { it.second.events }.any { it is KeyRefused && it.memberId == bobId })
        assertTrue(host.isAdmitted(aliceId))

        clock.advance(61_000)
        val nonce = NonceCounter()
        val forged = HelloMessage(alice.ephemeral.publicKey.copyOf(), 1, ByteArray(KeyShareCrypto.PROOF_BYTES) { 9 })
        val forgedResult = host.receiveFrame(
            bobId,
            nonce.next(),
            Base64Url.encode(encodeMessage(forged)),
        )
        assertTrue(forgedResult.outputs.events.any { it is KeyRefused })

        val returning = HelloMessage(alice.ephemeral.publicKey.copyOf(), 0, ByteArray(KeyShareCrypto.PROOF_BYTES))
        val returningResult = host.receiveFrame(
            aliceId,
            nonce.next(),
            Base64Url.encode(encodeMessage(returning)),
        )
        assertTrue(returningResult.outputs.events.none { it is KeyRefused })
    }

    @Test
    fun `ask mode allows denies times out and batches`() {
        val clock = FakeClock()
        val timing = DEFAULT_TIMING.copy(helloBatchMs = 500)
        val host = newSession(hostId, clock, 1, policy = DistributionPolicy.Ask, createKey = true, timing = timing)
        val alice = newSession(aliceId, clock, 2)
        val bob = newSession(bobId, clock, 3)
        val roster = listOf(RosterMember(hostId, true), RosterMember(aliceId, false), RosterMember(bobId, false))
        val relay = Relay(mutableMapOf(hostId to host, aliceId to alice, bobId to bob))
        for ((id, session) in relay.sessions) relay.publish(id, session.start(roster))
        relay.drain()
        assertTrue(host.pendingAsk.containsKey(aliceId))
        assertTrue(host.pendingAsk.containsKey(bobId))

        relay.publish(hostId, host.allow(aliceId))
        relay.publish(hostId, host.allow(bobId))
        clock.advance(500)
        val batchOut = host.tick()
        relay.publish(hostId, batchOut)
        relay.drain()

        val keyFrame = batchOut.frames.map { it.message }.filterIsInstance<KeyMessage>().first()
        assertEquals(2, keyFrame.entries.size)
        assertTrue(alice.holdsKey())
        assertTrue(bob.holdsKey())

        // Deny.
        val host2 = newSession(hostId, clock, 4, policy = DistributionPolicy.Ask, createKey = true)
        val carol = newSession(carolId, clock, 5)
        val roster2 = listOf(RosterMember(hostId, true), RosterMember(carolId, false))
        val relay2 = Relay(mutableMapOf(hostId to host2, carolId to carol))
        relay2.publish(hostId, host2.start(roster2))
        relay2.publish(carolId, carol.start(roster2))
        relay2.drain()
        val denyOut = host2.deny(carolId)
        assertTrue(denyOut.events.any { it is KeyRefused && it.reasonCode == REFUSE_DECLINED })
        assertTrue(carol.keys.isEmpty())

        // Timeout after 60 s.
        val host3 = newSession(hostId, clock, 6, policy = DistributionPolicy.Ask, createKey = true)
        val dave = newSession(daveId, clock, 7)
        val roster3 = listOf(RosterMember(hostId, true), RosterMember(daveId, false))
        val relay3 = Relay(mutableMapOf(hostId to host3, daveId to dave))
        relay3.publish(hostId, host3.start(roster3))
        relay3.publish(daveId, dave.start(roster3))
        relay3.drain()
        clock.advance(60_000)
        val timeoutOut = host3.tick()
        assertTrue(timeoutOut.events.any { it is KeyRefused && it.reasonCode == REFUSE_DECLINED })
    }

    @Test
    fun `refuse stops hello retries`() {
        val clock = FakeClock()
        val joiner = newSession(aliceId, clock, 1)
        val roster = listOf(RosterMember(hostId, true), RosterMember(aliceId, false))
        joiner.start(roster)
        val result = joiner.receiveFrame(
            hostId,
            NonceCounter().next(),
            Base64Url.encode(encodeRefuse(REFUSE_PRIVATE_ROOM)),
        )
        assertTrue(result.outputs.events.any { it is KeyRefused && it.reasonCode == REFUSE_PRIVATE_ROOM })
        clock.advance(3000)
        assertTrue(joiner.tick().frames.isEmpty())
    }
}
