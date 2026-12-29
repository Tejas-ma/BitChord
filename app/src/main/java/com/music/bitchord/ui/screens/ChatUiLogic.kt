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

import com.music.bitchord.data.listentogether.PartyActivity
import com.music.bitchord.data.listentogether.chat.ChatAvailability
import com.music.bitchord.data.listentogether.chat.ChatEvent
import com.music.bitchord.data.listentogether.chat.ChatInbox
import com.music.bitchord.data.listentogether.chat.ChatMessage
import com.music.bitchord.data.listentogether.chat.SendResult
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.music.bitchord.ui.screens.settings.Badge

/** Debug label shown with the hidden-chat diagnostic only. */
const val CHAT_UI_BUILD = "fix-e4e86b38"

/** One message row with the grouping flags of the chat feed. */
data class ChatMessageRow(
    val message: ChatMessage,
    val showSenderName: Boolean,
    val showAvatar: Boolean,
)

/**
 * Groups consecutive messages from the same sender within [windowMs].
 * The first row of a group shows the sender name; the last shows the avatar.
 */
fun groupChatMessages(
    messages: List<ChatMessage>,
    windowMs: Long = 2 * 60 * 1000L,
): List<ChatMessageRow> {
    if (messages.isEmpty()) return emptyList()
    val rows = ArrayList<ChatMessageRow>(messages.size)
    for (index in messages.indices) {
        val current = messages[index]
        val previous = messages.getOrNull(index - 1)
        val next = messages.getOrNull(index + 1)
        val followsPrevious = previous != null &&
            previous.memberId == current.memberId &&
            current.atMs - previous.atMs <= windowMs
        val leadsToNext = next != null &&
            next.memberId == current.memberId &&
            next.atMs - current.atMs <= windowMs
        rows.add(
            ChatMessageRow(
                message = current,
                showSenderName = !followsPrevious,
                showAvatar = !leadsToNext,
            )
        )
    }
    return rows
}

/** The bubble background and sender label colours of one palette slot. */
data class ChatTintSlot(
    val darkBubble: Long,
    val darkLabel: Long,
    val lightBubble: Long,
    val lightLabel: Long,
)

/** The eight deterministic sender tints from the chat design. */
val CHAT_TINTS: List<ChatTintSlot> = listOf(
    ChatTintSlot(0xFF0F3D2E, 0xFF34D399, 0xFFDCFCE7, 0xFF047857),
    ChatTintSlot(0xFF4A1D2B, 0xFFFB7185, 0xFFFFE4E6, 0xFFBE123C),
    ChatTintSlot(0xFF4A3510, 0xFFFBBF24, 0xFFFEF3C7, 0xFFB45309),
    ChatTintSlot(0xFF2E1F5C, 0xFFA78BFA, 0xFFEDE9FE, 0xFF6D28D9),
    ChatTintSlot(0xFF0B3A44, 0xFF22D3EE, 0xFFCFFAFE, 0xFF0E7490),
    ChatTintSlot(0xFF4A2410, 0xFFFB923C, 0xFFFFEDD5, 0xFFC2410C),
    ChatTintSlot(0xFF2B3D10, 0xFFA3E635, 0xFFECFCCB, 0xFF4D7C0F),
    ChatTintSlot(0xFF12324F, 0xFF38BDF8, 0xFFE0F2FE, 0xFF0369A1),
)

/**
 * A stable palette slot for a member id, independent of the session.
 * Uses FNV-1a so the mapping does not depend on platform hash seeds.
 */
fun chatTintSlot(memberId: String): Int {
    var hash = 0x811C9DC5u
    for (byte in memberId.encodeToByteArray()) {
        hash = hash xor byte.toUInt()
        hash *= 0x01000193u
    }
    return (hash % CHAT_TINTS.size.toUInt()).toInt()
}

/** Counts messages newer than [lastSeenLocalId], capped at the engine history size. */
fun chatUnreadCount(messages: List<ChatMessage>, lastSeenLocalId: Long): Int =
    messages.count { it.localId > lastSeenLocalId }.coerceAtMost(ChatInbox.MAX_MESSAGES)

/** Badge text: null at zero, "99+" above 99. */
fun unreadBadgeText(count: Int): String? = when {
    count <= 0 -> null
    count > 99 -> "99+"
    else -> count.toString()
}

/**
 * UI-side unread holder. It resets on leave and keeps the last seen local id,
 * which is monotonic in the engine even after the 200-message cap drops rows.
 */
class ChatUnreadTracker {
    var lastSeenLocalId: Long = 0L
        private set

    fun markSeen(messages: List<ChatMessage>) {
        val newest = messages.maxOfOrNull { it.localId } ?: return
        if (newest > lastSeenLocalId) lastSeenLocalId = newest
    }

    fun unreadCount(messages: List<ChatMessage>): Int =
        chatUnreadCount(messages, lastSeenLocalId)

    fun reset() {
        lastSeenLocalId = 0L
    }
}

/** The inline notices the chat screen can show above the composer. */
enum class ChatNotice {
    Empty,
    TooLong,
    RateLimited,
    Invalid,
    PlaintextRefused,
    ChatUnavailable,
    EncryptionUnavailable,
    NeedsKey,
    NotConnected,
    UnavailableClosed,
}

fun sendResultToNotice(result: SendResult): ChatNotice? = when (result) {
    SendResult.Sent -> null
    SendResult.Empty -> ChatNotice.Empty
    SendResult.TooLong -> ChatNotice.TooLong
    SendResult.ChatUnavailable -> ChatNotice.ChatUnavailable
    SendResult.EncryptionUnavailable -> ChatNotice.EncryptionUnavailable
    SendResult.NeedsKey -> ChatNotice.NeedsKey
    SendResult.NotConnected -> ChatNotice.NotConnected
    SendResult.RateLimited -> ChatNotice.RateLimited
}

fun rejectionToNotice(code: String): ChatNotice? = when (code) {
    "chat_empty" -> ChatNotice.Empty
    "chat_too_long" -> ChatNotice.TooLong
    "chat_rate_limited" -> ChatNotice.RateLimited
    "chat_invalid" -> ChatNotice.Invalid
    "chat_plaintext_refused" -> ChatNotice.PlaintextRefused
    else -> null
}

fun chatEventToNotice(event: ChatEvent): ChatNotice? = when (event) {
    is ChatEvent.Rejected -> rejectionToNotice(event.code)
    ChatEvent.KeyMissing -> ChatNotice.NeedsKey
    ChatEvent.KeyAccepted -> null
    is ChatEvent.KeyRequested, is ChatEvent.SafetyCode -> null
}

private val CHAT_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** Local wall-clock time of a message, as HH:mm. */
fun formatChatTime(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(atMs).atZone(zone).format(CHAT_TIME_FORMAT)

/** The chat card is hidden only when the server does not offer chat. */
fun chatSectionVisible(availability: ChatAvailability): Boolean =
    availability != ChatAvailability.Unavailable

/** The last [limit] chat messages for the party-screen preview. System rows are separate. */
fun chatPreviewMessages(messages: List<ChatMessage>, limit: Int = 4): List<ChatMessage> =
    messages.takeLast(limit)

/** One collapsed activity entry rendered as a centered system row in the full feed. */
data class ChatSystemRow(
    val text: String,
    val atMs: Long,
    val count: Int,
    val identity: String,
)

/** One row of the full-screen feed: a grouped chat message or a collapsed system row. */
sealed interface ChatFeedItem {
    val key: String
    val atMs: Long

    data class Message(val row: ChatMessageRow) : ChatFeedItem {
        override val key: String = "m-${row.message.localId}"
        override val atMs: Long = row.message.atMs
    }

    data class System(val row: ChatSystemRow, override val key: String) : ChatFeedItem {
        override val atMs: Long = row.atMs
    }
}

/**
 * Takes the last [limit] activity entries, sorts them oldest first, and collapses
 * consecutive identical actions into one row with the last time and a count.
 * Never reads chat text, keys or links.
 */
fun buildChatSystemRows(activity: List<PartyActivity>, limit: Int = 30): List<ChatSystemRow> {
    if (activity.isEmpty()) return emptyList()
    val ordered = activity.take(limit).asReversed().sortedBy { it.atMs }
    val rows = ArrayList<ChatSystemRow>(ordered.size)
    for (entry in ordered) {
        val action = entry.detail.ifBlank { entry.action }
        val identity = "${entry.by}|$action"
        val text = "${entry.by} $action"
        val previous = rows.lastOrNull()
        if (previous != null && previous.identity == identity) {
            rows[rows.lastIndex] = previous.copy(atMs = entry.atMs, count = previous.count + 1)
        } else {
            rows.add(ChatSystemRow(text = text, atMs = entry.atMs, count = 1, identity = identity))
        }
    }
    return rows
}

/** Merges chat messages and system rows by time, oldest first. */
fun mergeChatFeed(
    messages: List<ChatMessage>,
    activity: List<PartyActivity>,
    activityLimit: Int = 30,
): List<ChatFeedItem> {
    val grouped = groupChatMessages(messages)
    val untimed = ArrayList<Triple<Long, Int, ChatFeedItem>>(grouped.size)
    grouped.forEachIndexed { index, row ->
        untimed.add(Triple(row.message.atMs, index, ChatFeedItem.Message(row)))
    }
    val systemRows = buildChatSystemRows(activity, activityLimit)
    systemRows.forEachIndexed { index, row ->
        val placeholderKey = "s-0-${row.atMs}-$index"
        untimed.add(Triple(row.atMs, grouped.size + index, ChatFeedItem.System(row, placeholderKey)))
    }
    untimed.sortWith(compareBy<Triple<Long, Int, ChatFeedItem>> { it.first }.thenBy { it.second })
    return untimed.mapIndexed { index, item ->
        when (val feed = item.third) {
            is ChatFeedItem.Message -> feed
            is ChatFeedItem.System -> feed.copy(key = "s-$index-${feed.row.atMs}")
        }
    }
}

/**
 * "Near bottom" rule for a reversed LazyColumn, where item 0 is the newest.
 * [firstVisibleItemIndex] is the lazy list state's first visible item index.
 */
fun isNearBottom(
    firstVisibleItemIndex: Int,
    itemCount: Int,
    thresholdItems: Int = 1,
): Boolean = itemCount <= 0 || firstVisibleItemIndex <= thresholdItems
