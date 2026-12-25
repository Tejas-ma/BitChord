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

import com.music.bitchord.data.listentogether.chat.ChatInbox
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The hooks between the chat engine and the unread tracker. */
class ChatInboxNotifyHookTest {

    private val code = "ABC123"
    private val selfId = "m-self"
    private var now = 1_000L

    private fun plainFrame(memberId: String, text: String, atMs: Long): JsonObject =
        buildJsonObject {
            put("type", "chat")
            put("memberId", memberId)
            put("displayName", "member-$memberId")
            put("text", text)
            put("atMs", atMs)
        }

    private fun wired(): Pair<ChatInbox, ChatUnreadTracker> {
        val tracker = ChatUnreadTracker(clock = { now })
        tracker.setAppForeground(false)
        val inbox = ChatInbox(clock = { now }).also { it.attachUnreadTracker(tracker) }
        inbox.onWelcome(setOf("chat"), code, null, selfId)
        return inbox to tracker
    }

    @Test
    fun `a message from another member counts`() {
        val (inbox, tracker) = wired()

        inbox.onFrame(plainFrame("m-other", "hello", 5))

        assertEquals(1, tracker.unreadCount.value)
        assertEquals(1, inbox.unreadCount.value)
        assertEquals(code, tracker.notification.value?.partyCode)
    }

    @Test
    fun `a message from yourself does not count`() {
        val (inbox, tracker) = wired()

        inbox.onFrame(plainFrame(selfId, "mine", 5))

        assertEquals(0, tracker.unreadCount.value)
        assertNull(tracker.notification.value)
    }

    @Test
    fun `the chat being visible stops the counting`() {
        val (inbox, tracker) = wired()

        inbox.setChatVisible(true)
        inbox.onFrame(plainFrame("m-other", "hello", 5))

        assertEquals(0, tracker.unreadCount.value)
    }

    @Test
    fun `markAllRead empties the badge`() {
        val (inbox, tracker) = wired()

        inbox.onFrame(plainFrame("m-other", "hello", 5))
        inbox.markAllRead()

        assertEquals(0, tracker.unreadCount.value)
        assertNull(tracker.notification.value)
    }

    @Test
    fun `leaving the party clears the tracker`() {
        val (inbox, tracker) = wired()

        inbox.onFrame(plainFrame("m-other", "hello", 5))
        inbox.onLeave()

        assertEquals(0, tracker.unreadCount.value)
        assertNull(tracker.notification.value)
    }

    @Test
    fun `without a tracker the badge stays zero`() {
        val inbox = ChatInbox(clock = { now })
        inbox.onWelcome(setOf("chat"), code, null, selfId)

        inbox.onFrame(plainFrame("m-other", "hello", 5))

        assertEquals(0, inbox.unreadCount.value)
    }
}
