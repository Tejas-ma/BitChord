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

/**
 * Every English text the chat notification uses, in one place.
 *
 * OWNER ACTION: these are plain constants so this package needs no resources.
 * Move each one to `res/values/strings.xml` (and every `values-*` catalogue)
 * and read it from there. Suggested string names are listed in
 * `docs/LISTEN_UI_WIRING.md`, section "Chat notifications".
 */
object ChatNotificationTexts {
    /** Notification channel name. Suggested string: `listen_chat_channel_name`. */
    const val CHANNEL_NAME = "Party chat"

    /** Notification channel description. Suggested string: `listen_chat_channel_description`. */
    const val CHANNEL_DESCRIPTION = "Messages from people in your Listen Together party"

    /** Notification title. Suggested string: `listen_chat_title`. */
    const val TITLE = "Party chat"

    /** The only text the lock-screen version ever shows. Suggested string: `listen_chat_lock_screen`. */
    const val LOCK_SCREEN_TEXT = "New message"

    /** One line when the text is hidden or unreadable. `%1$s` is the sender name. */
    const val LINE_WITHOUT_TEXT = "%1\$s sent a message"

    /** One line when the text is shown. `%1$s` is the sender name, `%2$s` the text. */
    const val LINE_WITH_TEXT = "%1\$s: %2\$s"

    /** Sender name used when the server sent none. */
    const val SENDER_UNKNOWN = "Someone"

    /** Count text for one unread message. */
    const val COUNT_ONE = "1 new message"

    /** Count text for more than one unread message. `%1$d` is the count. */
    const val COUNT_MANY = "%1\$d new messages"

    /** The line for a sender whose message text is not shown. */
    fun lineWithoutText(sender: String): String =
        LINE_WITHOUT_TEXT.format(sender.ifBlank { SENDER_UNKNOWN })

    /** The line for a sender whose message text is shown. */
    fun lineWithText(sender: String, text: String): String =
        LINE_WITH_TEXT.format(sender.ifBlank { SENDER_UNKNOWN }, text)
}

/** The owner's display settings that the presenter needs. */
data class ChatNotificationDisplay(
    /** Show message text in the notification. Off by default. */
    val showText: Boolean = false,
)

/**
 * What one notification shows. [privateVersion] is always true: the poster
 * must attach a public version that carries only [lockScreenText].
 *
 * [toString] prints no message text.
 */
data class ChatNotificationContent(
    val title: String,
    val lines: List<String>,
    val countText: String,
    val lockScreenText: String,
    val tapTargetPartyCode: String,
    val privateVersion: Boolean = true,
) {
    override fun toString(): String =
        "ChatNotificationContent(lines=${lines.size}, countText=$countText, privateVersion=$privateVersion)"
}

/** Turns a [ChatNotificationState] and the display settings into notification text. */
object ChatNotificationPresenter {

    fun content(
        state: ChatNotificationState,
        display: ChatNotificationDisplay = ChatNotificationDisplay(),
    ): ChatNotificationContent {
        val lines = state.entries.takeLast(MAX_LINES).map { entry ->
            val text = if (display.showText) entry.text else null
            if (text.isNullOrBlank()) {
                ChatNotificationTexts.lineWithoutText(entry.senderDisplayName)
            } else {
                ChatNotificationTexts.lineWithText(entry.senderDisplayName, text)
            }
        }
        val countText = if (state.unreadCount == 1) {
            ChatNotificationTexts.COUNT_ONE
        } else {
            ChatNotificationTexts.COUNT_MANY.format(state.unreadCount)
        }
        return ChatNotificationContent(
            title = ChatNotificationTexts.TITLE,
            lines = lines,
            countText = countText,
            lockScreenText = ChatNotificationTexts.LOCK_SCREEN_TEXT,
            tapTargetPartyCode = state.partyCode,
            privateVersion = true,
        )
    }

    /** The notification shows at most this many lines. */
    const val MAX_LINES: Int = 5
}
