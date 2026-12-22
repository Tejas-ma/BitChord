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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Every key-sharing scenario under the two real server limits, with arrival
 * jitter, over many seeds, plus the measured timings.
 */
class ChatKeyShareLimitsTest {

    private val models = listOf(LimiterModel.GoTokenBucket, LimiterModel.SlidingWindow)
    private val seeds = (1..20).toList()

    @Before
    fun setUp() = InviteKeyHolder.clear()

    @After
    fun tearDown() = InviteKeyHolder.clear()

    private fun hub(model: LimiterModel, seed: Int) = TestHub(FakeClock(), model, seed)

    private fun allReady(hub: TestHub, vararg ids: String): Boolean =
        ids.all { hub.boxes.getValue(it).availability.value == ChatAvailability.EncryptedReady }

    // ------------------------------------------------------------ matrix --

    private fun creatorAndJoiner(model: LimiterModel, seed: Int) {
        val hub = hub(model, seed)
        hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.addBox("m-guest", "Guest")
        hub.welcome("m-guest")
        hub.settle(steps = 30)
        assertTrue("model=$model seed=$seed", allReady(hub, "m-host", "m-guest"))
        assertEquals(SendResult.Sent, hub.sendChat("m-host", "hello"))
        hub.settle(steps = 5)
        assertEquals("hello", hub.textOf(hub.boxes.getValue("m-guest"), 0))
    }

    private fun linkAndCodeJoiner(model: LimiterModel, seed: Int) {
        val hub = hub(model, seed)
        val host = hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 10)
        val key = host.keyFor(TestHub.CODE)
        assertNotNull("model=$model seed=$seed", key)
        InviteKeyHolder.put(TestHub.CODE, null, key!!)
        hub.addBox("m-link", "Link")
        hub.addBox("m-guest", "Guest")
        hub.welcome("m-link")
        hub.welcome("m-guest")
        hub.settle(steps = 30)
        assertTrue("model=$model seed=$seed", allReady(hub, "m-host", "m-link", "m-guest"))
    }

    private fun kickRekeys(model: LimiterModel, seed: Int) {
        val hub = hub(model, seed)
        hub.addBox("m-host", "Host", isHost = true)
        hub.addBox("m-guest", "Guest")
        hub.addBox("m-other", "Other")
        hub.welcome("m-host", created = true)
        hub.welcome("m-guest")
        hub.welcome("m-other")
        hub.settle(steps = 30)
        assertTrue("model=$model seed=$seed", allReady(hub, "m-host", "m-guest", "m-other"))

        hub.remove("m-guest")
        hub.settle(steps = 30)
        assertEquals(SendResult.Sent, hub.sendChat("m-host", "after the kick"))
        hub.settle(steps = 10)
        val other = hub.boxes.getValue("m-other")
        assertTrue(
            "model=$model seed=$seed",
            other.messages.value.any { (it.content as? ChatContent.Text)?.text == "after the kick" },
        )
    }

    private fun privateMode(model: LimiterModel, seed: Int) {
        val hub = hub(model, seed)
        val host = hub.addBox("m-host", "Host", isHost = true)
        host.setSharePolicy(DistributionPolicy.Private)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 10)
        hub.addBox("m-guest", "Guest")
        hub.welcome("m-guest")
        hub.settle(steps = 30)
        val guest = hub.boxes.getValue("m-guest")
        assertTrue("model=$model seed=$seed", guest.availability.value != ChatAvailability.EncryptedReady)
        assertTrue("model=$model seed=$seed", guest.keyStatus.value is KeyStatus.Refused)
    }

    private fun askAllow(model: LimiterModel, seed: Int) {
        val hub = hub(model, seed)
        val host = hub.addBox("m-host", "Host", isHost = true)
        host.setSharePolicy(DistributionPolicy.Ask)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 10)
        hub.addBox("m-guest", "Guest")
        hub.welcome("m-guest")
        hub.settle(steps = 20)
        val guest = hub.boxes.getValue("m-guest")
        assertTrue("model=$model seed=$seed", guest.availability.value != ChatAvailability.EncryptedReady)
        host.allowKey("m-guest")
        hub.settle(steps = 30)
        assertTrue("model=$model seed=$seed", allReady(hub, "m-host", "m-guest"))
    }

    private fun reconnectKeepsKey(model: LimiterModel, seed: Int) {
        val hub = hub(model, seed)
        val host = hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 10)
        val key = host.keyFor(TestHub.CODE)
        hub.welcome("m-host")
        hub.settle(steps = 10)
        assertEquals("model=$model seed=$seed", key, host.keyFor(TestHub.CODE))
        assertTrue("model=$model seed=$seed", allReady(hub, "m-host"))
    }

    @Test
    fun `every scenario holds under both real limiters over twenty seeds`() {
        val scenarios: List<Pair<String, (LimiterModel, Int) -> Unit>> = listOf(
            "creator and joiner" to ::creatorAndJoiner,
            "link and code joiner" to ::linkAndCodeJoiner,
            "kick rekeys" to ::kickRekeys,
            "private mode" to ::privateMode,
            "ask and allow" to ::askAllow,
            "reconnect keeps key" to ::reconnectKeepsKey,
        )
        val failures = mutableListOf<String>()
        for (model in models) {
            for (seed in seeds) {
                for ((name, scenario) in scenarios) {
                    try {
                        scenario(model, seed)
                    } catch (t: AssertionError) {
                        failures.add("$name under $model seed $seed: ${t.message}")
                    }
                }
                InviteKeyHolder.clear()
            }
        }
        if (failures.isNotEmpty()) {
            throw AssertionError("${failures.size} failures, first: ${failures.take(8)}")
        }
    }

    // ----------------------------------------------------------- timings --

    @Test
    fun `a code-only joiner gets the key within five seconds`() {
        for (model in models) {
            InviteKeyHolder.clear()
            val hub = hub(model, 3)
            hub.addBox("m-host", "Host", isHost = true)
            hub.welcome("m-host", created = true)
            hub.settle(steps = 5)
            hub.addBox("m-guest", "Guest")
            hub.welcome("m-guest")
            val ms = hub.advanceUntil(5_000L) {
                hub.boxes.getValue("m-guest").availability.value == ChatAvailability.EncryptedReady
            }
            println("TIMING (a) $model join-to-key = ${ms ?: "timeout"} ms")
            assertNotNull("model=$model", ms)
            assertTrue("model=$model ms=$ms", ms!! <= 5_000L)
        }
    }

    @Test
    fun `nine joiners at once all have the key within twenty-five seconds`() {
        for (model in models) {
            InviteKeyHolder.clear()
            val hub = hub(model, 5)
            hub.addBox("m-host", "Host", isHost = true)
            hub.welcome("m-host", created = true)
            hub.settle(steps = 5)
            val ids = (1..9).map { "m-$it" }
            for (id in ids) hub.addBox(id, "Member $id")
            for (id in ids) hub.welcome(id)
            val ms = hub.advanceUntil(25_000L) { allReady(hub, "m-host", *ids.toTypedArray()) }
            println("TIMING (b) $model nine joiners = ${ms ?: "timeout"} ms")
            assertNotNull("model=$model", ms)
            for (id in ids) {
                assertTrue("model=$model id=$id", allReady(hub, id))
            }
        }
    }

    @Test
    fun `after a kick every remaining member has the new key within eight seconds`() {
        for (model in models) {
            InviteKeyHolder.clear()
            val hub = hub(model, 11)
            hub.addBox("m-host", "Host", isHost = true)
            hub.addBox("m-guest", "Guest")
            hub.addBox("m-other", "Other")
            hub.welcome("m-host", created = true)
            hub.welcome("m-guest")
            hub.welcome("m-other")
            hub.settle(steps = 30)
            val versionBefore = (hub.boxes.getValue("m-other").keyStatus.value as? KeyStatus.Received)?.version

            hub.remove("m-guest")
            val ms = hub.advanceUntil(8_000L) {
                val version = (hub.boxes.getValue("m-other").keyStatus.value as? KeyStatus.Received)?.version
                version != null && version != versionBefore &&
                    hub.boxes.getValue("m-host").availability.value == ChatAvailability.EncryptedReady
            }
            println("TIMING (c) $model rekey = ${ms ?: "timeout"} ms")
            assertNotNull("model=$model", ms)
            assertTrue("model=$model", ms!! <= 8_000L)
        }
    }

    @Test
    fun `a user message waits at most six seconds during a nine-member handshake`() {
        for (model in models) {
            InviteKeyHolder.clear()
            val hub = hub(model, 13)
            hub.addBox("m-host", "Host", isHost = true)
            hub.welcome("m-host", created = true)
            hub.settle(steps = 5)
            val ids = (1..9).map { "m-$it" }
            for (id in ids) hub.addBox(id, "Member $id")
            for (id in ids) hub.welcome(id)
            // Handshake just started; the host sends a message into it.
            val text = "during handshake $model"
            assertEquals(SendResult.Sent, hub.sendChat("m-host", text))
            val ms = hub.advanceUntil(6_000L) {
                ids.any { id -> hub.boxes.getValue(id).messages.value.any { (it.content as? ChatContent.Text)?.text == text } }
            }
            println("TIMING (d) $model message during handshake = ${ms ?: "timeout"} ms")
            assertNotNull("model=$model", ms)
            assertTrue("model=$model ms=$ms", ms!! <= 6_000L)
        }
    }

    @Test
    fun `a joiner can send its first message within three seconds of having the key`() {
        for (model in models) {
            InviteKeyHolder.clear()
            val hub = hub(model, 17)
            hub.addBox("m-host", "Host", isHost = true)
            hub.welcome("m-host", created = true)
            hub.settle(steps = 5)
            hub.addBox("m-guest", "Guest")
            hub.welcome("m-guest")
            assertNotNull(hub.advanceUntil(5_000L) {
                hub.boxes.getValue("m-guest").availability.value == ChatAvailability.EncryptedReady
            })
            assertEquals(SendResult.Sent, hub.sendChat("m-guest", "first words"))
            val ms = hub.advanceUntil(3_000L) {
                hub.boxes.getValue("m-host").messages.value.any { (it.content as? ChatContent.Text)?.text == "first words" }
            }
            println("TIMING (e) $model first message = ${ms ?: "timeout"} ms")
            assertNotNull("model=$model", ms)
            assertTrue("model=$model ms=$ms", ms!! <= 3_000L)
        }
    }

    // ------------------------------------------------------------ errors --

    @Test
    fun `a server that refuses every other frame still completes the handshake`() {
        InviteKeyHolder.clear()
        val hub = TestHub(FakeClock(), LimiterModel.GoTokenBucket, 19, rateErrorEveryOther = true)
        hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.addBox("m-guest", "Guest")
        hub.welcome("m-guest")
        val ms = hub.advanceUntil(25_000L) { allReady(hub, "m-host", "m-guest") }
        println("TIMING (f) every-other-refused handshake = ${ms ?: "timeout"} ms refused=${hub.refusedFrames}")
        assertNotNull("refused so far=${hub.refusedFrames}", ms)
        assertTrue((hub.refusedFrames.values.sum()) > 0)
    }

    @Test
    fun `a KEY frame the server calls too long is split`() {
        InviteKeyHolder.clear()
        // The device builds frames of up to 1280 bytes; the server only takes 400.
        val hub = TestHub(FakeClock(), LimiterModel.GoTokenBucket, 23, maxFrameBytes = 400)
        hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 5)
        val ids = listOf("m-1", "m-2", "m-3")
        for (id in ids) hub.addBox(id, "Member $id")
        for (id in ids) hub.welcome(id)
        val ms = hub.advanceUntil(25_000L) { allReady(hub, "m-host", *ids.toTypedArray()) }
        println("TIMING (g) split KEY frame = ${ms ?: "timeout"} ms refused=${hub.refusedFrames}")
        assertNotNull("refused=${hub.refusedFrames}", ms)
        assertTrue(hub.refusedFrames.values.sum() > 0)
    }

    @Test
    fun `a HELLO the server calls too long ends in ServerLimitTooLow and the paste still works`() {
        InviteKeyHolder.clear()
        // A server that only takes 100 bytes cannot carry a HELLO.
        val hub = TestHub(FakeClock(), LimiterModel.GoTokenBucket, 29, maxFrameBytes = 100)
        val host = hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 10)
        val key = host.keyFor(TestHub.CODE)
        assertNotNull(key)

        hub.addBox("m-guest", "Guest")
        hub.welcome("m-guest")
        hub.settle(steps = 20)
        val guest = hub.boxes.getValue("m-guest")
        println("DBG hello-too-long guest status=${guest.keyStatus.value}")
        assertEquals(KeyStatus.ServerLimitTooLow, guest.keyStatus.value)

        assertTrue(guest.submitKeyText(host.keyFor(TestHub.CODE)!!.toBase64Url()))
        assertEquals(ChatAvailability.EncryptedReady, guest.availability.value)
        assertTrue(guest.keyStatus.value is KeyStatus.Received)
    }

    @Test
    fun `the budget defaults stay below both server limits`() {
        val options = ChatOptions()
        assertTrue(options.sendBurst < TestHub.GO_BURST)
        assertTrue(options.sendRefillPerSecond < TestHub.GO_REFILL_PER_SECOND)
        assertTrue(options.keyShareMaxFrames < TestHub.WINDOW_FRAMES)
        assertEquals(4.0, options.sendBurst, 0.0)
        assertEquals(0.6, options.sendRefillPerSecond, 0.0)
        assertNull(null)
    }
}
