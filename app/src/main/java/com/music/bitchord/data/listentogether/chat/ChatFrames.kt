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

import com.music.bitchord.data.listentogether.crypto.ChatCipher
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A parsed incoming chat frame. */
internal sealed interface ReceivedChatFrame {
    val memberId: String
    val displayName: String
    val atMs: Long

    data class Plain(
        override val memberId: String,
        override val displayName: String,
        override val atMs: Long,
        val text: String,
    ) : ReceivedChatFrame

    data class Encrypted(
        override val memberId: String,
        override val displayName: String,
        override val atMs: Long,
        val nonce: String,
        val ct: String,
    ) : ReceivedChatFrame
}

/** Builds and reads the chat frames of docs/PROTOCOL.md §12 and §13. */
internal object ChatFrames {

    const val MAX_CODE_POINTS: Int = ChatCipher.DEFAULT_MAX_CODE_POINTS

    private const val TYPE_CHAT = "chat"
    private const val ENC_VERSION = 1

    fun buildPlain(text: String): JsonObject = buildJsonObject {
        put("type", TYPE_CHAT)
        put("text", text)
    }

    fun buildEncrypted(nonce: String, ct: String): JsonObject = buildJsonObject {
        put("type", TYPE_CHAT)
        put("enc", ENC_VERSION)
        put("nonce", nonce)
        put("ct", ct)
    }

    /** Reads a server chat frame, or null when the frame is malformed. */
    fun parseReceived(frame: JsonObject): ReceivedChatFrame? {
        val memberId = frame.stringOrNull("memberId") ?: return null
        if (memberId.isEmpty()) return null
        val displayName = frame.stringOrNull("displayName") ?: return null
        val atMs = frame.longOrNull("atMs") ?: return null

        val enc = frame["enc"] as? JsonPrimitive
        if (enc != null) {
            if (enc.isString || enc.content != ENC_VERSION.toString()) return null
            val nonce = frame.stringOrNull("nonce") ?: return null
            val ct = frame.stringOrNull("ct") ?: return null
            return ReceivedChatFrame.Encrypted(
                memberId = memberId,
                displayName = displayName,
                atMs = atMs,
                nonce = nonce,
                ct = ct,
            )
        }

        val text = frame.stringOrNull("text") ?: return null
        return ReceivedChatFrame.Plain(
            memberId = memberId,
            displayName = displayName,
            atMs = atMs,
            text = text,
        )
    }

    /** The "error" code of an error frame, or null when absent. */
    fun errorCode(frame: JsonObject): String? = frame.stringOrNull("error")

    private fun JsonObject.stringOrNull(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.longOrNull(name: String): Long? =
        (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()
}
