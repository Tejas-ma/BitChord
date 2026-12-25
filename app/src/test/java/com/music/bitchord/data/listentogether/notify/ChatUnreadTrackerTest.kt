/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.notify

import com.music.bitchord.data.listentogether.chat.ChatContent
import com.music.bitchord.data.listentogether.chat.ChatMessage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class ChatUnreadTrackerTest {

    private val code = "ABC123"
    private var now = 10_000L
    private lateinit var tracker: ChatUnreadTracker

    @Before
    fun setUp() {
        now = 10_000L
        tracker = ChatUnreadTracker(clock = { now })
        // Start in the background, so a notification may exist at all.
        tracker.setAppForeground(false)
    }

    private fun message(
        id: Long,
        name: String = "Alex",
        text: String? = "hello",
        isSelf: Boolean = false,
    ) = ChatMessage(
        localId = id,
        memberId = if (isSelf) "me" else "them",
        displayName = name,
        atMs = id,
        receivedAtMs = id,
        isSelf = isSelf,
        content = if (text == null) {
            ChatContent.Unreadable(ChatContent.Unreadable.Reason.NoKey)
        } else {
            ChatContent.Text(text, encrypted = true)
        },
    )

    @Test
    fun `a message from someone else counts and shows a notification`() {
        tracker.onMessage(message(1), code)

        assertEquals(1, tracker.unreadCount.value)
        val state = tracker.notification.value
        assertNotNull(state)
        assertEquals(code, state!!.partyCode)
        assertEquals(1, state.unreadCount)
        assertEquals(1, state.entries.size)
        assertEquals("Alex", state.entries.first().senderDisplayName)
    }

    @Test
    fun `a message from yourself never counts`() {
        tracker.onMessage(message(1, isSelf = true), code)

        assertEquals(0, tracker.unreadCount.value)
        assertNull(tracker.notification.value)
    }

    @Test
    fun `the chat being visible suppresses counting and notification`() {
        tracker.setChatVisible(true)
        tracker.onMessage(message(1), code)

        assertEquals(0, tracker.unreadCount.value)
        assertNull(tracker.notification.value)
    }

    @Test
    fun `the app being in the foreground stops the notification but not the badge`() {
        tracker.setAppForeground(true)
        tracker.onMessage(message(1), code)

        assertEquals(1, tracker.unreadCount.value)
        assertNull(tracker.notification.value)

        // Going to the background shows what is still unread.
        tracker.setAppForeground(false)
        assertEquals(1, tracker.notification.value?.unreadCount)
    }

    @Test
    fun `a muted party never notifies but still counts`() {
        tracker.muteParty(code, true)
        tracker.onMessage(message(1), code)

        assertEquals(1, tracker.unreadCount.value)
        assertNull(tracker.notification.value)

        tracker.muteParty(code, false)
        assertEquals(1, tracker.notification.value?.unreadCount)
    }

    @Test
    fun `turning notifications off hides the state and turning them on brings it back`() {
        tracker.onMessage(message(1), code)
        assertNotNull(tracker.notification.value)

        tracker.setEnabled(false)
        assertNull(tracker.notification.value)
        assertEquals(1, tracker.unreadCount.value)

        tracker.setEnabled(true)
        assertEquals(1, tracker.notification.value?.unreadCount)
    }

    @Test
    fun `the first message after quiet is immediate and later ones are batched`() {
        now += ChatUnreadTracker.COALESCE_MS
        tracker.onMessage(message(1), code)
        assertEquals(1, tracker.notification.value?.unreadCount)

        now += 100
        tracker.onMessage(message(2), code)
        tracker.onMessage(message(3), code)
        // Not yet: the window has not passed.
        assertEquals(1, tracker.notification.value?.unreadCount)
        assertEquals(3, tracker.unreadCount.value)

        now += ChatUnreadTracker.COALESCE_MS
        tracker.pump()
        val state = tracker.notification.value
        assertEquals(3, state?.unreadCount)
        assertEquals(3, state?.entries?.size)
    }

    @Test
    fun `the batch timer publishes without another message`() {
        val started = System.nanoTime()
        val timed = ChatUnreadTracker(
            clock = { (System.nanoTime() - started) / 1_000_000L },
            scope = CoroutineScope(Dispatchers.Default),
            coalesceMs = 40L,
        )
        timed.setAppForeground(false)
        timed.onMessage(message(1), code)
        timed.onMessage(message(2), code)

        val deadline = System.currentTimeMillis() + 3_000L
        while (timed.notification.value?.unreadCount != 2 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L)
        }
        assertEquals(2, timed.notification.value?.unreadCount)
    }

    @Test
    fun `only the last five entries are kept`() {
        now += ChatUnreadTracker.COALESCE_MS
        (1L..7L).forEach { id -> tracker.onMessage(message(id, name = "S$id"), code) }

        now += ChatUnreadTracker.COALESCE_MS
        tracker.pump()
        val entries = tracker.notification.value?.entries.orEmpty()
        assertEquals(ChatUnreadTracker.MAX_ENTRIES, entries.size)
        assertEquals(listOf("S3", "S4", "S5", "S6", "S7"), entries.map { it.senderDisplayName })
    }

    @Test
    fun `an unreadable message notifies without text and a later decryption adds nothing`() {
        tracker.setShowText(true)
        tracker.onMessage(message(1, text = null), code)
        val state = tracker.notification.value
        assertEquals(1, state?.unreadCount)
        assertNull(state?.entries?.first()?.text)

        // The same message decrypted later arrives again with its local id.
        tracker.onMessage(message(1, text = "now readable"), code)
        assertEquals(1, tracker.unreadCount.value)
        assertEquals(1, tracker.notification.value?.entries?.size)
    }

    @Test
    fun `text is kept only when the owner asks for it`() {
        tracker.onMessage(message(1, text = "hello"), code)
        assertNull(tracker.notification.value?.entries?.first()?.text)

        tracker.setShowText(true)
        now += ChatUnreadTracker.COALESCE_MS
        tracker.onMessage(message(2, text = "second"), code)
        val entries = tracker.notification.value?.entries.orEmpty()
        assertEquals("second", entries.last().text)
    }

    @Test
    fun `every clear empties the badge and the list`() {
        fun seed() {
            now += ChatUnreadTracker.COALESCE_MS
            tracker.onMessage(message(1), code)
            tracker.onMessage(message(2), code)
            now += ChatUnreadTracker.COALESCE_MS
            tracker.pump()
        }

        seed()
        tracker.markAllRead()
        assertEquals(0, tracker.unreadCount.value)
        assertNull(tracker.notification.value)

        seed()
        tracker.setChatVisible(true)
        assertEquals(0, tracker.unreadCount.value)
        assertNull(tracker.notification.value)
        tracker.setChatVisible(false)

        seed()
        tracker.setAppForeground(true)
        assertEquals(0, tracker.unreadCount.value)
        assertNull(tracker.notification.value)
        tracker.setAppForeground(false)

        seed()
        tracker.onLeave()
        assertEquals(0, tracker.unreadCount.value)
        assertNull(tracker.notification.value)
    }

    @Test
    fun `a message for another party starts a new list`() {
        now += ChatUnreadTracker.COALESCE_MS
        tracker.onMessage(message(1), code)
        tracker.onMessage(message(2), "XYZ789")

        val state = tracker.notification.value
        assertEquals("XYZ789", state?.partyCode)
        assertEquals(1, state?.unreadCount)
        assertEquals(1, tracker.unreadCount.value)
    }

    @Test
    fun `muted parties are remembered per party`() {
        tracker.muteParty(code, true)
        tracker.onMessage(message(1), code)
        assertNull(tracker.notification.value)

        tracker.onMessage(message(2), "XYZ789")
        assertEquals("XYZ789", tracker.notification.value?.partyCode)
    }

    @Test
    fun `concurrent messages are all counted`() {
        val threads = 8
        val perThread = 25
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        repeat(threads) { t ->
            pool.execute {
                start.await()
                (1..perThread).forEach { i ->
                    val id = (t * perThread + i).toLong()
                    tracker.onMessage(message(id, name = "T$t"), code)
                }
                done.countDown()
            }
        }
        start.countDown()
        done.await(10, TimeUnit.SECONDS)
        pool.shutdownNow()

        assertEquals(threads * perThread, tracker.unreadCount.value)
    }

    @Test
    fun `the state prints no message text`() {
        tracker.onMessage(message(1, text = "secret words"), code)
        val printed = tracker.notification.value.toString()
        assertEquals(false, printed.contains("secret words"))
    }
}
