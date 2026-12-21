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

import com.music.bitchord.data.listentogether.crypto.ChatVectorFixture
import com.music.bitchord.data.listentogether.crypto.RoomKey
import com.music.bitchord.data.listentogether.invite.InviteKeyHolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChatStressAndSecrecyTest {

    private val code = "ABC123"
    private val selfId = "m-self"
    private val keyText = ChatVectorFixture.KEY
    private val key = RoomKey.fromBase64Url(keyText)!!
    private val secret = "top-secret-message-text"

    @Before
    fun setUp() = InviteKeyHolder.clear()

    @After
    fun tearDown() = InviteKeyHolder.clear()

    @Test
    fun `concurrent receive send and errors do not crash or lose updates`() {
        val ids = AtomicLong(0)
        // The send budget refills with time, so this test moves its clock forward.
        val now = AtomicLong(1_000L)
        val box = ChatInbox(clock = { now.get() }, nextLocalId = { ids.incrementAndGet() })
        box.onWelcome(setOf("chat", "chat-e2ee"), code, null, selfId)
        box.setKey(key)

        val threads = 6
        val perThread = 20
        val messageThreads = 4
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val errors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
        val sentCount = AtomicInteger(0)

        fun launch(work: () -> Unit) {
            pool.execute {
                try {
                    start.await()
                    work()
                } catch (t: Throwable) {
                    errors.add(t)
                } finally {
                    done.countDown()
                }
            }
        }

        repeat(messageThreads) { t ->
            launch {
                for (i in 0 until perThread) {
                    box.onFrame(buildJsonObject {
                        put("type", "chat")
                        put("memberId", "m-$t-$i")
                        put("displayName", "Member")
                        put("text", "hello $t $i")
                        put("atMs", i.toLong())
                    })
                }
            }
        }
        launch {
            for (i in 0 until perThread) {
                now.addAndGet(1_500L)
                when (box.sendChat("encrypted $i") { sentCount.incrementAndGet(); true }) {
                    SendResult.Sent -> Unit
                    else -> errors.add(IllegalStateException("send failed"))
                }
            }
        }
        launch {
            val frame = buildJsonObject { put("type", "error"); put("error", "chat_invalid") }
            for (i in 0 until perThread) {
                box.onError(frame)
            }
        }

        start.countDown()
        assertTrue(done.await(30, TimeUnit.SECONDS))
        pool.shutdownNow()

        assertTrue(errors.toString(), errors.isEmpty())
        val messages = box.messages.value
        assertEquals(messageThreads * perThread, messages.size)
        assertEquals(messages.size, messages.map { it.localId }.toSet().size)
        assertEquals(perThread, sentCount.get())
    }

    @Test
    fun `toString of messages and content prints no text`() {
        val text = ChatContent.Text(secret, encrypted = true)
        assertFalse(text.toString().contains(secret))
        val message = ChatMessage(
            localId = 1,
            memberId = "m-1",
            displayName = "Alice",
            atMs = 10,
            receivedAtMs = 20,
            isSelf = false,
            content = text,
        )
        assertFalse(message.toString().contains(secret))
        val unreadable = message.copy(
            content = ChatContent.Unreadable(ChatContent.Unreadable.Reason.NoKey),
        )
        assertFalse(unreadable.toString().contains(secret))
        assertFalse(key.toString().contains(keyText.take(8)))
        for (result in SendResult.entries) {
            assertFalse(result.toString().contains(secret))
            assertFalse(result.toString().contains(keyText.take(8)))
        }
        for (event in listOf(
            ChatEvent.Rejected("chat_invalid"),
            ChatEvent.KeyMissing,
            ChatEvent.KeyAccepted,
        )) {
            assertFalse(event.toString().contains(secret))
            assertFalse(event.toString().contains(keyText.take(8)))
        }
    }

    @Test
    fun `chat package uses no logging calls and no android imports`() {
        val relative = "com/music/bitchord/data/listentogether/chat"
        val candidates = listOf(
            File("src/main/java/$relative"),
            File("app/src/main/java/$relative"),
            File("../app/src/main/java/$relative"),
            File("src/main/kotlin/$relative"),
        )
        val directory = candidates.firstOrNull { it.isDirectory }
        assertTrue("chat source directory not found", directory != null)
        val files = directory!!.listFiles { file -> file.extension == "kt" }.orEmpty()
        assertTrue("no chat source files found", files.isNotEmpty())
        val forbidden = listOf(
            "android.",
            "println",
            "printStackTrace",
            "System.out",
            "System.err",
            "Log.",
            "Timber",
        )
        for (file in files) {
            val text = file.readText()
            for (token in forbidden) {
                assertFalse("${file.name} contains forbidden token $token", text.contains(token))
            }
        }
    }
}
