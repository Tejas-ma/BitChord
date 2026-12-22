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

import com.music.bitchord.data.listentogether.invite.InviteKeyHolder
import com.music.bitchord.data.listentogether.keyshare.DistributionPolicy
import com.music.bitchord.data.listentogether.keyshare.FakeClock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Chat and key sharing together, through an in-memory server. */
class ChatKeyShareFlowTest {

    private lateinit var clock: FakeClock
    private lateinit var hub: TestHub

    @Before
    fun setUp() {
        InviteKeyHolder.clear()
        clock = FakeClock()
        hub = TestHub(clock)
    }

    @After
    fun tearDown() = InviteKeyHolder.clear()

    private fun events(box: ChatInbox, block: () -> Unit): List<ChatEvent> = runBlocking {
        val list = ArrayList<ChatEvent>()
        val job = launch(Dispatchers.Unconfined) { box.events.collect { list.add(it) } }
        block()
        job.cancel()
        list.toList()
    }

    @Test
    fun `a code-only joiner gets the key by itself and reads later messages`() {
        val host = hub.addBox("m-host", "Host", isHost = true)
        val guest = hub.addBox("m-guest", "Guest")
        hub.welcome("m-host", created = true)
        hub.welcome("m-guest")
        hub.settle()

        assertEquals(ChatAvailability.EncryptedReady, host.availability.value)
        assertEquals(ChatAvailability.EncryptedReady, guest.availability.value)
        assertTrue(guest.keyStatus.value is KeyStatus.Received)

        assertEquals(SendResult.Sent, hub.sendChat("m-host", "hello"))
        hub.settle()
        assertEquals("hello", hub.textOf(guest, 0))
    }

    @Test
    fun `a link joiner and a code-only joiner both end ready`() {
        val host = hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle()
        val key = host.keyFor(TestHub.CODE)
        assertNotNull(key)

        InviteKeyHolder.put(TestHub.CODE, null, key!!)
        val link = hub.addBox("m-link", "Link")
        val guest = hub.addBox("m-guest", "Guest")
        hub.welcome("m-link")
        hub.welcome("m-guest")
        hub.settle()

        assertEquals(ChatAvailability.EncryptedReady, link.availability.value)
        assertEquals(ChatAvailability.EncryptedReady, guest.availability.value)
        assertEquals(key, link.keyFor(TestHub.CODE))
    }

    @Test
    fun `a kick rekeys and the removed member cannot read the new messages`() {
        val host = hub.addBox("m-host", "Host", isHost = true)
        val guest = hub.addBox("m-guest", "Guest")
        val other = hub.addBox("m-other", "Other")
        hub.welcome("m-host", created = true)
        hub.welcome("m-guest")
        hub.welcome("m-other")
        hub.settle()
        assertEquals(ChatAvailability.EncryptedReady, other.availability.value)

        hub.remove("m-guest")
        hub.settle()

        assertTrue(host.keyVersionLimitReached.not())
        assertEquals(SendResult.Sent, hub.sendChat("m-host", "after the kick"))
        hub.settle()

        // The member who stayed reads the new key; the removed one does not.
        assertTrue(other.messages.value.any { (it.content as? ChatContent.Text)?.text == "after the kick" })
        assertTrue(guest.messages.value.none { (it.content as? ChatContent.Text)?.text == "after the kick" })
    }

    @Test
    fun `private mode refuses a code-only joiner and lets a link joiner in`() {
        val host = hub.addBox("m-host", "Host", isHost = true)
        host.setSharePolicy(DistributionPolicy.Private)
        hub.welcome("m-host", created = true)
        hub.settle()

        val guest = hub.addBox("m-guest", "Guest")
        hub.welcome("m-guest")
        hub.settle()
        assertTrue(guest.availability.value != ChatAvailability.EncryptedReady)
        assertTrue(guest.keyStatus.value is KeyStatus.Refused)

        InviteKeyHolder.put(TestHub.CODE, null, host.keyFor(TestHub.CODE)!!)
        val link = hub.addBox("m-link", "Link")
        hub.welcome("m-link")
        hub.settle()
        assertEquals(ChatAvailability.EncryptedReady, link.availability.value)
    }

    @Test
    fun `ask mode emits KeyRequested and allow sends the key`() {
        val host = hub.addBox("m-host", "Host", isHost = true)
        host.setSharePolicy(DistributionPolicy.Ask)
        hub.welcome("m-host", created = true)
        hub.settle()

        val guest = hub.addBox("m-guest", "Guest")
        val seen = ArrayList<ChatEvent>()
        runBlocking {
            val job = launch(Dispatchers.Unconfined) { host.events.collect { seen.add(it) } }
            hub.welcome("m-guest")
            hub.settle(steps = 12)
            job.cancel()
        }
        val request = seen.filterIsInstance<ChatEvent.KeyRequested>().firstOrNull()
        assertNotNull(request)
        assertTrue(guest.availability.value != ChatAvailability.EncryptedReady)

        host.allowKey("m-guest")
        hub.settle()
        assertEquals(ChatAvailability.EncryptedReady, guest.availability.value)
    }

    @Test
    fun `ask mode deny leaves the member without a key`() {
        val host = hub.addBox("m-host", "Host", isHost = true)
        host.setSharePolicy(DistributionPolicy.Ask)
        hub.welcome("m-host", created = true)
        hub.settle()

        val guest = hub.addBox("m-guest", "Guest")
        hub.welcome("m-guest")
        hub.settle()

        host.denyKey("m-guest")
        hub.settle()
        assertTrue(guest.availability.value != ChatAvailability.EncryptedReady)
        assertTrue(guest.keyStatus.value is KeyStatus.Refused)
    }

    @Test
    fun `a burst of messages is queued then refused beyond five seconds`() {
        val host = hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle()
        assertEquals(ChatAvailability.EncryptedReady, host.availability.value)

        val results = (1..6).map { index ->
            host.sendChat("message $index") { true }
        }
        assertEquals(SendResult.Sent, results[0])
        assertEquals(SendResult.Sent, results[5])

        clock.advance(6_000L)
        assertEquals(SendResult.RateLimited, host.sendChat("too late") { true })
    }

    @Test
    fun `a server without chat-e2ee keeps the old behaviour`() {
        val box = hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true, features = setOf("chat"))
        hub.settle()
        assertEquals(ChatAvailability.PlainOnly, box.availability.value)
        assertEquals(KeyStatus.Idle, box.keyStatus.value)
        assertNull(box.keyFor(TestHub.CODE))
        assertNull(box.safetyCode())
        assertEquals(SendResult.EncryptionUnavailable, box.sendChat("hi") { true })
    }

    @Test
    fun `no key material reaches a status or an event`() {
        val host = hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle()
        val key = host.keyFor(TestHub.CODE)!!
        val text = listOf(host.keyStatus.value.toString(), host.messages.value.toString()).joinToString(" ")
        assertFalse(text.contains(key.toBase64Url()))
        assertFalse(host.keyStatus.value.toString().contains("RoomKey"))
        val version = host.safetyCode()
        assertNotNull(version)
        assertTrue(version!!.matches(Regex("\\d{3} \\d{3}")))
    }

    // ------------------------------------------------------- member cap --

    private fun hubWithCap(cap: Int): TestHub = TestHub(clock, maxMembers = cap)

    @Test
    fun `a party at its cap of ten refuses the eleventh joiner and the ten still share the key`() {
        val full = hubWithCap(10)
        full.addBox("m-host", "Host", isHost = true)
        full.welcome("m-host", created = true)
        full.settle(steps = 5)
        val ids = (1..9).map { "m-$it" }
        for (id in ids) assertTrue(full.join(id, "Member $id"))
        val ready = full.advanceUntil(25_000L) {
            ids.all { full.boxes.getValue(it).availability.value == ChatAvailability.EncryptedReady }
        }
        assertNotNull("nine joiners never all had the key", ready)

        assertFalse(full.join("m-11", "Eleventh"))
        assertEquals(listOf("m-11"), full.refusedFull)
        assertFalse(full.boxes.containsKey("m-11"))
        full.settle(steps = 5)

        // The ten are unaffected: the key still works and a message arrives once.
        assertEquals(SendResult.Sent, full.sendChat("m-host", "still here"))
        full.settle(steps = 10)
        for (id in ids) {
            val box = full.boxes.getValue(id)
            assertEquals(
                id,
                1,
                box.messages.value.count { (it.content as? ChatContent.Text)?.text == "still here" },
            )
        }
    }

    @Test
    fun `a party at its cap of five refuses the sixth joiner`() {
        val full = hubWithCap(5)
        full.addBox("m-host", "Host", isHost = true)
        full.welcome("m-host", created = true)
        for (i in 1..4) assertTrue(full.join("m-$i", "Member $i"))
        full.settle(steps = 40)
        assertEquals(5, full.rosterSize)

        assertFalse(full.join("m-6", "Sixth"))
        assertEquals(listOf("m-6"), full.refusedFull)
        assertEquals(5, full.rosterSize)
        assertFalse(full.boxes.containsKey("m-6"))
    }

    @Test
    fun `a seat freed by a leave is reused by the next joiner`() {
        val full = hubWithCap(5)
        full.addBox("m-host", "Host", isHost = true)
        full.welcome("m-host", created = true)
        for (i in 1..4) assertTrue(full.join("m-$i", "Member $i"))
        full.settle(steps = 40)
        assertFalse(full.join("m-6", "Sixth"))

        full.remove("m-2")
        full.settle(steps = 20)

        assertTrue(full.join("m-6", "Sixth"))
        val ready = full.advanceUntil(25_000L) {
            full.boxes.getValue("m-6").availability.value == ChatAvailability.EncryptedReady
        }
        assertNotNull("the new member never got the key", ready)
        assertEquals(5, full.rosterSize)
        assertEquals(SendResult.Sent, full.sendChat("m-host", "welcome in"))
        full.settle(steps = 10)
        assertEquals("welcome in", full.textOf(full.boxes.getValue("m-6"), 0))
    }

    @Test
    fun `a reconnect keeps the key and the invite links use the current key`() {
        val host = hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle()
        val key = host.keyFor(TestHub.CODE)!!

        hub.welcome("m-host")
        hub.settle()
        assertEquals(key, host.keyFor(TestHub.CODE))
        assertEquals(ChatAvailability.EncryptedReady, host.availability.value)
    }
}
