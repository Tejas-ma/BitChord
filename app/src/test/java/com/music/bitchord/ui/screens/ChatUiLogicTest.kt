/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.ui.screens

import com.music.bitchord.data.listentogether.chat.ChatContent
import com.music.bitchord.data.listentogether.chat.ChatEvent
import com.music.bitchord.data.listentogether.chat.ChatInbox
import com.music.bitchord.data.listentogether.chat.ChatMessage
import com.music.bitchord.data.listentogether.chat.SendResult
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatUiLogicTest {

    private fun message(
        id: Long,
        member: String,
        atMs: Long,
        text: String = "hi",
        self: Boolean = false,
    ) = ChatMessage(
        localId = id,
        memberId = member,
        displayName = member,
        atMs = atMs,
        receivedAtMs = atMs,
        isSelf = self,
        content = ChatContent.Text(text, encrypted = false),
    )

    @Test
    fun `groups same sender within two minutes`() {
        val first = message(1, "a", 0)
        val second = message(2, "a", 60_000)
        val third = message(3, "a", 120_000)
        val rows = groupChatMessages(listOf(first, second, third))
        assertEquals(3, rows.size)
        assertTrue(rows[0].showSenderName)
        assertFalse(rows[0].showAvatar)
        assertFalse(rows[1].showSenderName)
        assertFalse(rows[1].showAvatar)
        assertFalse(rows[2].showSenderName)
        assertTrue(rows[2].showAvatar)
    }

    @Test
    fun `different sender starts a new group`() {
        val rows = groupChatMessages(
            listOf(message(1, "a", 0), message(2, "b", 30_000))
        )
        assertEquals(2, rows.size)
        assertTrue(rows[0].showSenderName)
        assertTrue(rows[0].showAvatar)
        assertTrue(rows[1].showSenderName)
        assertTrue(rows[1].showAvatar)
    }

    @Test
    fun `gap over two minutes starts a new group`() {
        val rows = groupChatMessages(
            listOf(message(1, "a", 0), message(2, "a", 2 * 60_000 + 1))
        )
        assertEquals(2, rows.size)
        assertTrue(rows[0].showSenderName)
        assertTrue(rows[0].showAvatar)
        assertTrue(rows[1].showSenderName)
        assertTrue(rows[1].showAvatar)
    }

    @Test
    fun `tint is deterministic per member id`() {
        assertEquals(chatTintSlot("member-123"), chatTintSlot("member-123"))
        assertEquals(chatTintSlot("alpha"), chatTintSlot("alpha"))
    }

    @Test
    fun `tint spreads over the palette`() {
        val slots = (1..40).map { chatTintSlot("member-$it") }.toSet()
        assertTrue(slots.size >= 4)
        assertTrue(slots.all { it in CHAT_TINTS.indices })
    }

    @Test
    fun `unread counts messages after the last seen id`() {
        val tracker = ChatUnreadTracker()
        val first = listOf(message(1, "a", 0), message(2, "a", 10))
        assertEquals(2, tracker.unreadCount(first))
        tracker.markSeen(first)
        assertEquals(0, tracker.unreadCount(first))

        val later = first + message(3, "b", 20) + message(4, "b", 30)
        assertEquals(2, tracker.unreadCount(later))
        tracker.markSeen(later)
        assertEquals(0, tracker.unreadCount(later))
    }

    @Test
    fun `unread is capped at the engine history size`() {
        val tracker = ChatUnreadTracker()
        val many = (1L..250L).map { message(it, "a", it * 1000) }
        assertEquals(ChatInbox.MAX_MESSAGES, tracker.unreadCount(many))
        assertEquals(ChatInbox.MAX_MESSAGES, chatUnreadCount(many, 0L))
    }

    @Test
    fun `reset on leave clears seen position`() {
        val tracker = ChatUnreadTracker()
        val messages = listOf(message(1, "a", 0), message(2, "a", 10))
        tracker.markSeen(messages)
        assertEquals(0, tracker.unreadCount(messages))
        tracker.reset()
        assertEquals(2, tracker.unreadCount(messages))
    }

    @Test
    fun `badge shows count with 99 plus cap`() {
        assertNull(unreadBadgeText(0))
        assertEquals("1", unreadBadgeText(1))
        assertEquals("99", unreadBadgeText(99))
        assertEquals("99+", unreadBadgeText(100))
    }

    @Test
    fun `send result maps to notices`() {
        assertNull(sendResultToNotice(SendResult.Sent))
        assertEquals(ChatNotice.Empty, sendResultToNotice(SendResult.Empty))
        assertEquals(ChatNotice.TooLong, sendResultToNotice(SendResult.TooLong))
        assertEquals(ChatNotice.ChatUnavailable, sendResultToNotice(SendResult.ChatUnavailable))
        assertEquals(
            ChatNotice.EncryptionUnavailable,
            sendResultToNotice(SendResult.EncryptionUnavailable),
        )
        assertEquals(ChatNotice.NeedsKey, sendResultToNotice(SendResult.NeedsKey))
        assertEquals(ChatNotice.NotConnected, sendResultToNotice(SendResult.NotConnected))
    }

    @Test
    fun `chat event maps to notices`() {
        assertEquals(ChatNotice.Empty, chatEventToNotice(ChatEvent.Rejected("chat_empty")))
        assertEquals(ChatNotice.TooLong, chatEventToNotice(ChatEvent.Rejected("chat_too_long")))
        assertEquals(
            ChatNotice.RateLimited,
            chatEventToNotice(ChatEvent.Rejected("chat_rate_limited")),
        )
        assertEquals(ChatNotice.Invalid, chatEventToNotice(ChatEvent.Rejected("chat_invalid")))
        assertEquals(
            ChatNotice.PlaintextRefused,
            chatEventToNotice(ChatEvent.Rejected("chat_plaintext_refused")),
        )
        assertNull(chatEventToNotice(ChatEvent.Rejected("other")))
        assertEquals(ChatNotice.NeedsKey, chatEventToNotice(ChatEvent.KeyMissing))
        assertNull(chatEventToNotice(ChatEvent.KeyAccepted))
    }

    @Test
    fun `time is local HH mm`() {
        assertEquals("00:00", formatChatTime(0L, ZoneOffset.UTC))
        assertEquals("12:34", formatChatTime(12 * 3_600_000L + 34 * 60_000L, ZoneOffset.UTC))
        assertEquals("16:34", formatChatTime(12 * 3_600_000L + 34 * 60_000L, ZoneOffset.ofHours(4)))
    }

    @Test
    fun `near bottom rule for reversed list`() {
        assertTrue(isNearBottom(firstVisibleItemIndex = 0, itemCount = 20))
        assertTrue(isNearBottom(firstVisibleItemIndex = 1, itemCount = 20))
        assertFalse(isNearBottom(firstVisibleItemIndex = 3, itemCount = 20))
        assertTrue(isNearBottom(firstVisibleItemIndex = 0, itemCount = 0))
    }
}
