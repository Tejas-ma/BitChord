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

import com.music.bitchord.data.listentogether.ChatDiagnosticsLog
import com.music.bitchord.data.listentogether.PartyActivity
import com.music.bitchord.data.listentogether.chat.ChatAvailability
import com.music.bitchord.data.listentogether.chat.ChatContent
import com.music.bitchord.data.listentogether.chat.ChatInbox
import com.music.bitchord.data.listentogether.chat.ChatMessage
import com.music.bitchord.data.listentogether.crypto.RoomKey
import com.music.bitchord.data.listentogether.chat.parseChatFeatures
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatUi3LogicTest {

    private fun message(id: Long, member: String, atMs: Long, text: String = "hi") = ChatMessage(
        localId = id,
        memberId = member,
        displayName = member,
        atMs = atMs,
        receivedAtMs = atMs,
        isSelf = false,
        content = ChatContent.Text(text, encrypted = false),
    )

    private fun activity(by: String, atMs: Long, detail: String, action: String = "act") =
        PartyActivity(action = action, by = by, atMs = atMs, detail = detail)

    private fun welcomeFeatures(vararg names: String) = buildJsonObject {
        put("features", JsonArray(names.map { JsonPrimitive(it) }))
    }

    @Test
    fun `preview keeps the last four chat messages only`() {
        val messages = (1L..6L).map { message(it, "m$it", it * 1000) }
        val activity = listOf(activity("Alice", 5000, "Changed the party size"))
        val merged = mergeChatFeed(messages, activity)
        assertTrue(merged.any { it is ChatFeedItem.System })

        val preview = chatPreviewMessages(messages)
        assertEquals(listOf(3L, 4L, 5L, 6L), preview.map { it.localId })
        assertTrue(preview.all { row -> messages.any { it.localId == row.localId } })
    }

    @Test
    fun `system rows collapse consecutive identical actions with last time and count`() {
        val entries = listOf(
            activity("Alice", 5000, "Changed the party size"),
            activity("Alice", 4000, "Changed the party size"),
            activity("Alice", 3000, "Changed the party size"),
            activity("Bob", 2000, "Started playback"),
            activity("Alice", 1000, "Changed the party size"),
        )
        val rows = buildChatSystemRows(entries)
        assertEquals(3, rows.size)
        assertEquals("Alice Changed the party size", rows[0].text)
        assertEquals(1000L, rows[0].atMs)
        assertEquals(1, rows[0].count)
        assertEquals("Bob Started playback", rows[1].text)
        assertEquals(2000L, rows[1].atMs)
        assertEquals(1, rows[1].count)
        assertEquals("Alice Changed the party size", rows[2].text)
        assertEquals(5000L, rows[2].atMs)
        assertEquals(3, rows[2].count)
    }

    @Test
    fun `system rows keep only the last 30 activity entries`() {
        val entries = (1L..35L).map { index -> activity("Alice", (36L - index) * 1000, "Played $index") }
        val rows = buildChatSystemRows(entries)
        assertEquals(30, rows.size)
        assertTrue(rows.all { it.atMs >= 6000L })
    }

    @Test
    fun `merge orders chat messages and system rows by time`() {
        val messages = listOf(
            message(1, "Alice", 1500),
            message(2, "Bob", 4500),
        )
        val activity = listOf(
            activity("Bob", 3000, "Paused playback"),
            activity("Alice", 1000, "Started playback"),
        )
        val merged = mergeChatFeed(messages, activity)
        assertEquals(4, merged.size)
        assertEquals(listOf(1000L, 1500L, 3000L, 4500L), merged.map { it.atMs })
        assertTrue(merged[0] is ChatFeedItem.System)
        assertEquals(1L, (merged[1] as ChatFeedItem.Message).row.message.localId)
        assertTrue(merged[2] is ChatFeedItem.System)
        assertEquals(2L, (merged[3] as ChatFeedItem.Message).row.message.localId)
        assertEquals(merged.size, merged.map { it.key }.toSet().size)
    }

    @Test
    fun `system rows do not change unread count`() {
        val tracker = ChatUnreadTracker()
        val messages = listOf(message(1, "Alice", 1000), message(2, "Bob", 3000))
        tracker.markSeen(messages)
        val activity = listOf(
            activity("Alice", 2000, "Started playback"),
            activity("Alice", 2500, "Started playback"),
        )
        val merged = mergeChatFeed(messages, activity)
        assertTrue(merged.any { it is ChatFeedItem.System })
        assertEquals(0, tracker.unreadCount(messages))

        val later = messages + message(3, "Alice", 5000)
        assertEquals(1, tracker.unreadCount(later))
    }

    @Test
    fun `features are parsed as an exact case sensitive array of strings`() {
        val absent = parseChatFeatures(buildJsonObject { })
        assertFalse(absent.present)
        assertEquals(emptySet<String>(), absent.values)
        assertEquals("absent", absent.summary)

        val empty = parseChatFeatures(welcomeFeatures())
        assertTrue(empty.present)
        assertEquals(emptySet<String>(), empty.values)
        assertEquals("[]", empty.summary)

        val plain = parseChatFeatures(welcomeFeatures("chat"))
        assertEquals(setOf("chat"), plain.values)
        assertEquals("[\"chat\"]", plain.summary)

        val full = parseChatFeatures(welcomeFeatures("chat", "chat-e2ee"))
        assertEquals(setOf("chat", "chat-e2ee"), full.values)
        assertEquals("[\"chat\", \"chat-e2ee\"]", full.summary)

        val upper = parseChatFeatures(welcomeFeatures("Chat", "CHAT-E2EE"))
        assertFalse("chat" in upper.values)
        assertFalse("chat-e2ee" in upper.values)
    }

    @Test
    fun `chat section visibility follows availability`() {
        assertFalse(chatSectionVisible(ChatAvailability.Unavailable))
        assertTrue(chatSectionVisible(ChatAvailability.PlainOnly))
        assertTrue(chatSectionVisible(ChatAvailability.EncryptedNeedsKey))
        assertTrue(chatSectionVisible(ChatAvailability.EncryptedReady))
    }

    @Test
    fun `onWelcome never sets Unavailable when chat is listed`() {
        val box = ChatInbox()
        box.onWelcome(setOf("chat"), "ABC123", null, "m1", emptyList(), "[\"chat\"]")
        assertEquals(ChatAvailability.PlainOnly, box.availability.value)
        assertTrue(box.availability.value != ChatAvailability.Unavailable)

        box.onWelcome(
            setOf("chat", "chat-e2ee"),
            "ABC123",
            null,
            "m1",
            emptyList(),
            "[\"chat\", \"chat-e2ee\"]",
        )
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        assertTrue(box.availability.value != ChatAvailability.Unavailable)
    }

    @Test
    fun `welcome diagnostics log names only and cover each branch`() {
        val box = ChatInbox(onDiagnostic = ChatDiagnosticsLog::log)
        val keys = listOf("type", "you", "party", "serverMs", "features")

        box.onWelcome(emptySet(), "ABC123", null, "m1", keys, "absent")
        assertEquals(ChatAvailability.Unavailable, box.availability.value)
        assertEquals("no_features", box.diagnostics.value.reason)

        box.onWelcome(emptySet(), "ABC123", null, "m1", keys, "[]")
        assertEquals(ChatAvailability.Unavailable, box.availability.value)
        assertEquals("chat_missing", box.diagnostics.value.reason)

        box.onWelcome(setOf("chat"), "ABC123", null, "m1", keys, "[\"chat\"]")
        assertEquals(ChatAvailability.PlainOnly, box.availability.value)
        assertEquals("plain_only", box.diagnostics.value.reason)

        box.onWelcome(
            setOf("chat", "chat-e2ee"),
            "ABC123",
            null,
            "m1",
            keys,
            "[\"chat\", \"chat-e2ee\"]",
        )
        assertEquals(ChatAvailability.EncryptedNeedsKey, box.availability.value)
        assertEquals("e2ee_needs_key", box.diagnostics.value.reason)

        box.setKey(RoomKey.generate())
        assertEquals(ChatAvailability.EncryptedReady, box.availability.value)

        box.onWelcome(setOf("chat"), "ABC123", null, "m1", emptyList(), "[\"chat\"]")
        assertEquals(ChatAvailability.PlainOnly, box.availability.value)
        assertEquals("key_dropped", box.diagnostics.value.reason)

        val log = ChatDiagnosticsLog.snapshot()
        assertNotNull(log)
        assertTrue(log.contains("chat: welcome topLevelKeys=[type, you, party, serverMs, features]"))
        assertTrue(log.contains("availability=PlainOnly->EncryptedNeedsKey reason=e2ee_needs_key"))
        assertFalse(log.contains("ABC123"))
    }
}
