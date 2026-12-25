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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One row of the notification: who wrote and, only when the owner asked for it
 * and the message could be read, what they wrote.
 *
 * [text] is null when the setting hides it and when the message is unreadable
 * (no key yet). [toString] prints neither the name nor the text.
 */
data class ChatNotificationEntry(
    val senderDisplayName: String,
    val text: String?,
    val receivedAtMs: Long,
) {
    override fun toString(): String =
        "ChatNotificationEntry(text=${if (text == null) "null" else "hidden"}, receivedAtMs=$receivedAtMs)"
}

/**
 * What the notifier should show for the current party.
 *
 * This exists only while all of these hold: chat notifications are on, the
 * party is not muted, the app is not in the foreground and there is at least
 * one unread message. [toString] prints no message text.
 */
data class ChatNotificationState(
    val partyCode: String,
    val unreadCount: Int,
    val entries: List<ChatNotificationEntry>,
) {
    override fun toString(): String =
        "ChatNotificationState(unreadCount=$unreadCount, entries=${entries.size})"
}

/**
 * Counts other people's chat messages and decides when a notification is due.
 *
 * Pure Kotlin: no Android APIs and no logging. Message text is kept in memory
 * only and is dropped by every clear.
 *
 * [unreadCount] feeds the in-app badge. It counts only other people's messages
 * while the chat sheet is not visible — muted or not.
 *
 * [notification] is coalesced: the first message after a quiet period is
 * published at once, later ones are batched into one update per [coalesceMs].
 * Every rule change (mute, enable, foreground, visible, leave) publishes at
 * once, because a notification that must go away cannot wait.
 *
 * [scope] runs the batch timer. With no scope the timer never fires and the
 * caller must call [pump]; the production caller always passes the app scope.
 */
class ChatUnreadTracker(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val scope: CoroutineScope? = null,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val coalesceMs: Long = COALESCE_MS,
) {
    private val lock = Any()

    private val _unreadCount = MutableStateFlow(0)
    val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

    private val _notification = MutableStateFlow<ChatNotificationState?>(null)
    val notification: StateFlow<ChatNotificationState?> = _notification.asStateFlow()

    private var enabled = true
    private var showText = false
    private var foreground = true
    private var chatVisible = false
    private var party: String? = null
    private val muted = HashSet<String>()
    private val entries = ArrayDeque<ChatNotificationEntry>()
    private var unread = 0

    /** Local ids already seen, so a later decryption is never counted twice. */
    private val seen = LinkedHashSet<Long>()
    private var lastPublishAt: Long? = null
    private var pending = false
    private var timer: Job? = null

    /**
     * One message arrived from [partyCode]. [ChatMessage.isSelf] messages,
     * key-sharing frames and rejected frames never reach this method.
     */
    fun onMessage(message: ChatMessage, partyCode: String) {
        synchronized(lock) {
            if (party != partyCode) {
                resetLocked()
                party = partyCode
            }
            if (message.isSelf) return
            if (!seen.add(message.localId)) return
            if (seen.size > SEEN_LIMIT) seen.remove(seen.first())
            // Read on screen: nothing to count and nothing to show.
            if (chatVisible) return
            val text = if (showText) (message.content as? ChatContent.Text)?.text else null
            entries.addLast(ChatNotificationEntry(message.displayName, text, message.receivedAtMs))
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
            unread += 1
            _unreadCount.value = unread
            publishSoonLocked(clock())
        }
    }

    /** The chat sheet started ([visible] true) or stopped being on screen. */
    fun setChatVisible(visible: Boolean) = synchronized(lock) {
        chatVisible = visible
        if (visible) clearLocked()
        publishLocked(clock())
    }

    /** The app went to the foreground (true) or left it (false). */
    fun setAppForeground(value: Boolean) = synchronized(lock) {
        foreground = value
        if (value) clearLocked()
        publishLocked(clock())
    }

    /** Everything is read: empty badge, no notification. */
    fun markAllRead() = synchronized(lock) {
        clearLocked()
        publishLocked(clock())
    }

    /** A muted party never notifies; its messages still count for the badge. */
    fun muteParty(code: String, mute: Boolean) = synchronized(lock) {
        if (mute) muted.add(code) else muted.remove(code)
        publishLocked(clock())
    }

    fun setEnabled(value: Boolean) = synchronized(lock) {
        enabled = value
        publishLocked(clock())
    }

    /** Whether a line may carry the message text. Applies to later messages. */
    fun setShowText(value: Boolean) = synchronized(lock) {
        showText = value
        publishLocked(clock())
    }

    /** The party ended, or this device left it. Everything is dropped. */
    fun onLeave() = synchronized(lock) {
        resetLocked()
        party = null
        publishLocked(clock())
    }

    /** Publishes a batch that is due. The batch timer calls this; tests may too. */
    fun pump() = synchronized(lock) { publishIfDueLocked(clock()) }

    // ------------------------------------------------------------ internals --

    private fun publishSoonLocked(now: Long) {
        val last = lastPublishAt
        if (last == null || now - last >= coalesceMs || now < last) {
            publishLocked(now)
            return
        }
        pending = true
        if (timer != null || scope == null) return
        val wait = (last + coalesceMs - now).coerceAtLeast(0L)
        timer = scope.launch {
            delayFn(wait)
            synchronized(lock) {
                timer = null
                publishIfDueLocked(clock())
            }
        }
    }

    private fun publishIfDueLocked(now: Long) {
        if (!pending) return
        val last = lastPublishAt
        if (last == null || now - last >= coalesceMs || now < last) publishLocked(now)
    }

    private fun publishLocked(now: Long) {
        pending = false
        lastPublishAt = now
        _notification.value = visibleStateLocked()
    }

    private fun visibleStateLocked(): ChatNotificationState? {
        val code = party ?: return null
        if (!enabled || foreground || unread <= 0 || code in muted) return null
        return ChatNotificationState(code, unread, entries.toList())
    }

    private fun clearLocked() {
        entries.clear()
        unread = 0
        _unreadCount.value = 0
    }

    private fun resetLocked() {
        clearLocked()
        seen.clear()
        pending = false
        lastPublishAt = null
        timer?.cancel()
        timer = null
        _notification.value = null
    }

    companion object {
        /** At most one update per this many milliseconds while messages come in. */
        const val COALESCE_MS: Long = 2_000L

        /** Rows kept for the notification; the presenter shows the last five. */
        const val MAX_ENTRIES: Int = 5

        /** How many local ids are remembered for the duplicate check. */
        private const val SEEN_LIMIT: Int = 512
    }
}
