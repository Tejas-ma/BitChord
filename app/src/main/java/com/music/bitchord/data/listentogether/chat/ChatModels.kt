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

/** The text of one chat message, or why it cannot be read. */
sealed interface ChatContent {

    /** Readable message text. [encrypted] says whether it arrived as ciphertext. */
    data class Text(val text: String, val encrypted: Boolean) : ChatContent {
        /** Prints no message text. */
        override fun toString(): String = "Text(encrypted=$encrypted)"
    }

    /** A message that cannot be shown. */
    data class Unreadable(val reason: Reason) : ChatContent {
        enum class Reason {
            /** No room key is held yet. */
            NoKey,

            /** The held key did not authenticate this message. */
            AuthFailed,

            /** The nonce or ciphertext was not valid base64url or had the wrong size. */
            BadFormat,
        }

        override fun toString(): String = "Unreadable(${reason.name})"
    }
}

/** One received chat message. [toString] prints no message text. */
data class ChatMessage(
    val localId: Long,
    val memberId: String,
    val displayName: String,
    val atMs: Long,
    val receivedAtMs: Long,
    val isSelf: Boolean,
    val content: ChatContent,
) {
    override fun toString(): String =
        "ChatMessage(localId=$localId, memberId=$memberId, displayName=$displayName, " +
            "atMs=$atMs, receivedAtMs=$receivedAtMs, isSelf=$isSelf, content=$content)"
}

/** What this client can do with chat in the current party. */
enum class ChatAvailability {
    /** The server did not list the "chat" feature. */
    Unavailable,

    /** Plain text chat is available, but encrypted chat is not. */
    PlainOnly,

    /** Encrypted chat is available, but no room key is held. */
    EncryptedNeedsKey,

    /** Encrypted chat is available and a room key is held. */
    EncryptedReady,
}

/** The mode the owner has chosen for outgoing messages. */
enum class ChatMode {
    Encrypted,
    Plain,
}

/** The outcome of one send attempt. */
enum class SendResult {
    Sent,
    ChatUnavailable,
    NeedsKey,
    EncryptionUnavailable,
    Empty,
    TooLong,
    NotConnected,
}

/** Something the chat engine reports to the UI. */
sealed interface ChatEvent {

    /** The server refused a chat frame with a "chat_*" error code. */
    data class Rejected(val code: String) : ChatEvent

    /** A send needed a key, but none is held. */
    data object KeyMissing : ChatEvent

    /** A room key was set. */
    data object KeyAccepted : ChatEvent
}
