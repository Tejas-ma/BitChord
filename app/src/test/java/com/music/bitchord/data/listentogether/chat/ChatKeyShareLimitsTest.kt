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

    private fun shows(hub: TestHub, id: String, text: String): Boolean =
        hub.boxes.getValue(id).messages.value.any { (it.content as? ChatContent.Text)?.text == text }

    /**
     * A message sent in the middle of a nine-member handshake, measured from
     * three points: the call, the frame leaving, and the friend on the other
     * end. Each value is -1 when the bound ran out.
     */
    private fun measureMidHandshake(model: LimiterModel, seed: Int): List<Long> {
        InviteKeyHolder.clear()
        val clock = FakeClock()
        // A party of two already listening, then nine more arrive at once.
        val hub = TestHub(clock, model, seed, maxMembers = 12)
        hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 5)
        assertTrue(hub.join("m-early", "Early"))
        assertNotNull(hub.advanceUntil(5_000L) {
            hub.boxes.getValue("m-early").availability.value == ChatAvailability.EncryptedReady
        })
        val ids = (1..9).map { "m-$it" }
        for (id in ids) assertTrue(hub.join(id, "Member $id"))
        // A beat into the handshake, so its frames are already in flight.
        hub.advanceUntil(200L) { false }

        val text = "mid handshake $model $seed"
        val callAt = clock.now()
        var outAt: Long? = null
        assertEquals(SendResult.Sent, hub.sendChatTracked("m-host", text) { outAt = it })

        // (i) The call to the frame leaving the device.
        val queueMs = hub.advanceUntil(6_000L) { outAt != null } ?: -1L
        val left = outAt ?: return listOf(queueMs, -1L, -1L)

        // (ii) The members holding a key at that moment, minus the sender.
        // Delivery follows within the relay's 20 to 150 ms of jitter, which is
        // far shorter than any handshake, so this list is arrival-accurate.
        val holdersAtSend = hub.boxes
            .filterValues { it.availability.value == ChatAvailability.EncryptedReady }
            .keys
            .filter { it != "m-host" }
        assertTrue("seed=$seed nobody was keyed at send", holdersAtSend.isNotEmpty())
        val holdersMs = hub.advanceUntil(6_000L) {
            holdersAtSend.all { shows(hub, it, text) }
        }?.let { clock.now() - left } ?: -1L

        // (iii) Every joiner reads it, some only after their own key arrived,
        // all measured from the frame leaving the device.
        val allWait = hub.advanceUntil(25_000L) { ids.all { shows(hub, it, text) } }
        val allMs = if (allWait == null) -1L else clock.now() - left

        // (iv) No message is lost or shown twice.
        for (id in ids + listOf("m-early", "m-host")) {
            val count = hub.boxes.getValue(id).messages.value
                .count { (it.content as? ChatContent.Text)?.text == text }
            if (id == "m-host") {
                assertTrue("seed=$seed host shows its own message", count == 0)
            } else {
                assertEquals("seed=$seed id=$id shows it once", 1, count)
            }
        }
        return listOf(queueMs, holdersMs, allMs)
    }

    @Test
    fun `a message crosses a nine-member handshake intact and in time`() {
        for (model in models) {
            for (seed in seeds) {
                val (queue, holders, all) = measureMidHandshake(model, seed).let {
                    Triple(it[0], it[1], it[2])
                }
                val where = "model=$model seed=$seed"
                assertTrue("$where queue=$queue", queue in 0..6_000L)
                assertTrue("$where holders=$holders", holders in 0..6_000L)
                assertTrue("$where all=$all", all in 0..25_000L)
            }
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

    // ----------------------------------------------------------- summary --

    /** (a) One code-only joiner gets the key. */
    private fun timeSingleJoiner(model: LimiterModel, seed: Int): Long {
        InviteKeyHolder.clear()
        val clock = FakeClock()
        val hub = TestHub(clock, model, seed)
        hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 5)
        assertTrue(hub.join("m-guest", "Guest"))
        return hub.advanceUntil(5_000L) {
            hub.boxes.getValue("m-guest").availability.value == ChatAvailability.EncryptedReady
        } ?: -1L
    }

    /** (b) Nine joiners at once all hold the key. */
    private fun timeNineJoiners(model: LimiterModel, seed: Int): Long {
        InviteKeyHolder.clear()
        val clock = FakeClock()
        val hub = TestHub(clock, model, seed)
        hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 5)
        val ids = (1..9).map { "m-$it" }
        for (id in ids) assertTrue(hub.join(id, "Member $id"))
        return hub.advanceUntil(25_000L) {
            ids.all { hub.boxes.getValue(it).availability.value == ChatAvailability.EncryptedReady }
        } ?: -1L
    }

    /** (c) After a kick every remaining member holds a newer key. */
    private fun timeRekey(model: LimiterModel, seed: Int): Long {
        InviteKeyHolder.clear()
        val clock = FakeClock()
        val hub = TestHub(clock, model, seed)
        hub.addBox("m-host", "Host", isHost = true)
        hub.addBox("m-guest", "Guest")
        hub.addBox("m-other", "Other")
        hub.welcome("m-host", created = true)
        hub.welcome("m-guest")
        hub.welcome("m-other")
        hub.settle(steps = 30)
        val before = (hub.boxes.getValue("m-other").keyStatus.value as? KeyStatus.Received)?.version
        hub.remove("m-guest")
        return hub.advanceUntil(8_000L) {
            val now = (hub.boxes.getValue("m-other").keyStatus.value as? KeyStatus.Received)?.version
            val hostNow = (hub.boxes.getValue("m-host").keyStatus.value as? KeyStatus.Received)?.version
            now != null && now != before && hostNow == now
        } ?: -1L
    }

    /** (e) A joiner's first message reaches the host after the key arrived. */
    private fun timeFirstMessage(model: LimiterModel, seed: Int): Long {
        InviteKeyHolder.clear()
        val clock = FakeClock()
        val hub = TestHub(clock, model, seed)
        hub.addBox("m-host", "Host", isHost = true)
        hub.welcome("m-host", created = true)
        hub.settle(steps = 5)
        assertTrue(hub.join("m-guest", "Guest"))
        val ready = hub.advanceUntil(5_000L) {
            hub.boxes.getValue("m-guest").availability.value == ChatAvailability.EncryptedReady
        } ?: return -1L
        assertEquals(ready >= 0L, true)
        assertEquals(SendResult.Sent, hub.sendChat("m-guest", "first words"))
        return hub.advanceUntil(3_000L) { shows(hub, "m-host", "first words") } ?: -1L
    }

    private fun maxAndP95(values: List<Long>): Pair<Long, Long> {
        val sorted = values.sorted()
        val index = (kotlin.math.ceil(0.95 * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted.last() to sorted[index]
    }

    @Test
    fun `every measured timing over twenty seeds and both models is inside its bound`() {
        val labels = listOf(
            "(a) single joiner key",
            "(b) nine joiners keyed",
            "(c) rekey after kick",
            "(d-i) call to frame out",
            "(d-ii) holders display",
            "(d-iii) all joiners read",
            "(e) first message",
        )
        val bounds = listOf(5_000L, 25_000L, 8_000L, 6_000L, 6_000L, 25_000L, 3_000L)
        val failures = mutableListOf<String>()
        println("SUMMARY | row | max ms | p95 ms")
        for (model in models) {
            val samples = List(labels.size) { mutableListOf<Long>() }
            for (seed in seeds) {
                InviteKeyHolder.clear()
                samples[0].add(timeSingleJoiner(model, seed))
                samples[1].add(timeNineJoiners(model, seed))
                samples[2].add(timeRekey(model, seed))
                val mid = measureMidHandshake(model, seed)
                samples[3].add(mid[0])
                samples[4].add(mid[1])
                samples[5].add(mid[2])
                samples[6].add(timeFirstMessage(model, seed))
                InviteKeyHolder.clear()
            }
            labels.forEachIndexed { i, label ->
                val (max, p95) = maxAndP95(samples[i])
                println("SUMMARY $model | $label | $max | $p95")
                if (max < 0 || max > bounds[i]) {
                    failures.add("$model $label max=$max bound=${bounds[i]}")
                }
            }
        }
        assertTrue(failures.toString(), failures.isEmpty())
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
