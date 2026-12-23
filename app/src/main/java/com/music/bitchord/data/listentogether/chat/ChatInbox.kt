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
import com.music.bitchord.data.listentogether.crypto.ChatTextCleaner
import com.music.bitchord.data.listentogether.crypto.NonceGuard
import com.music.bitchord.data.listentogether.crypto.RoomKey
import com.music.bitchord.data.listentogether.invite.InviteKeyHolder
import com.music.bitchord.data.listentogether.invite.InviteKeyParser
import com.music.bitchord.data.listentogether.invite.InviteKeyResult
import com.music.bitchord.data.listentogether.invite.InviteLinks
import com.music.bitchord.data.listentogether.keys.RoomKeyManager
import com.music.bitchord.data.listentogether.keys.RoomKeyStorage
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonArray
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Debug summary of the last welcome frame. Holds feature names only, never values or keys. */
data class ChatWelcomeDiagnostics(
    val featureSummary: String = "absent",
    val reason: String = "no_features",
)

/** Parsed welcome feature list. [summary] keeps the exact strings for the debug line. */
data class ChatWelcomeFeatures(
    val present: Boolean,
    val names: List<String>,
) {
    val values: Set<String> get() = names.toSet()
    val summary: String get() = if (present) names.joinToString(", ", "[", "]") { "\"$it\"" } else "absent"
}

/** Parses welcome.features as an array of strings, case-sensitively, like the server sends it. */
fun parseChatFeatures(frame: JsonObject): ChatWelcomeFeatures {
    val element = frame["features"] ?: return ChatWelcomeFeatures(false, emptyList())
    val array = element as? JsonArray ?: return ChatWelcomeFeatures(true, emptyList())
    val names = array.mapNotNull { item ->
        (item as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
    return ChatWelcomeFeatures(true, names)
}


/**
 * The chat state of one party session.
 *
 * Pure JVM: no Android APIs and no logging. Message text, keys, nonces and
 * ciphertext are never printed, including by [ChatMessage.toString].
 */
class ChatInbox(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val encrypt: (
        text: String,
        partyCode: String,
        senderMemberId: String,
        key: RoomKey,
    ) -> ChatCipher.EncryptResult = { text, partyCode, senderMemberId, key ->
        ChatCipher.encrypt(text, partyCode, senderMemberId, key)
    },
    private val decrypt: (
        nonce: String,
        ct: String,
        partyCode: String,
        senderMemberId: String,
        key: RoomKey,
    ) -> ChatCipher.DecryptResult = { nonce, ct, partyCode, senderMemberId, key ->
        ChatCipher.decrypt(nonce, ct, partyCode, senderMemberId, key)
    },
    private val nonceGuardFactory: () -> NonceGuard = { NonceGuard() },
    private val takeKey: (code: String, serverBase: String?) -> RoomKey? = { code, serverBase ->
        InviteKeyHolder.take(code, serverBase)
    },
    nextLocalId: (() -> Long)? = null,
    keyManager: RoomKeyManager? = null,
    private val onDiagnostic: (String) -> Unit = {},
) {
    private val lock = Any()
    @Volatile private var manager: RoomKeyManager? = keyManager
    private val localIdSeq = AtomicLong(0)
    private val nextId: () -> Long = nextLocalId ?: { localIdSeq.incrementAndGet() }

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _availability = MutableStateFlow(ChatAvailability.Unavailable)
    val availability: StateFlow<ChatAvailability> = _availability.asStateFlow()

    private val _diagnostics = MutableStateFlow(ChatWelcomeDiagnostics())
    val diagnostics: StateFlow<ChatWelcomeDiagnostics> = _diagnostics.asStateFlow()

    private val _mode = MutableStateFlow(ChatMode.Encrypted)
    val mode: StateFlow<ChatMode> = _mode.asStateFlow()

    private val _events = MutableSharedFlow<ChatEvent>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<ChatEvent> = _events.asSharedFlow()

    private var features: Set<String> = emptySet()
    private var partyCode: String? = null
    private var serverBase: String? = null
    private var selfMemberId: String? = null
    private var key: RoomKey? = null
    private var nonceGuard: NonceGuard = nonceGuardFactory()
    private var pendingCreatedParty: Boolean = false

    private data class Pending(val nonce: String, val ct: String)

    /** Nonce and ciphertext of retained encrypted messages that are still unreadable. */
    private val pending = HashMap<Long, Pending>()

    /**
     * Applies the features and identity of a welcome.
     *
     * A reconnect to the same party on the same server keeps the messages,
     * pending ciphertexts, nonce guard, held key and mode. Any other welcome
     * clears the previous party state before it takes a new key.
     */
    fun onWelcome(
        features: Set<String>,
        partyCode: String,
        serverBase: String?,
        selfMemberId: String?,
        welcomeKeys: List<String> = emptyList(),
        featuresSummary: String? = null,
    ) {
        val oldAvailability = _availability.value
        val summary = featuresSummary ?: featuresLabel(features)
        val created = synchronized(lock) {
            val flag = pendingCreatedParty
            pendingCreatedParty = false
            flag
        }
        val currentManager = synchronized(lock) { manager }
        val hasE2ee = "chat-e2ee" in features
        val taken = if (hasE2ee) {
            currentManager?.resolveForJoin(partyCode, serverBase)
                ?: if (currentManager == null) takeKey(partyCode, serverBase) else null
        } else {
            null
        }
        synchronized(lock) {
            val sameSession = this.partyCode != null &&
                this.partyCode == partyCode &&
                this.serverBase == serverBase
            if (!sameSession) {
                _messages.value = emptyList()
                pending.clear()
                nonceGuard.clear()
                key = null
            }
            val keyWasDropped = !hasE2ee && key != null
            this.features = features.toSet()
            this.partyCode = partyCode
            this.serverBase = serverBase
            this.selfMemberId = selfMemberId
            if (!hasE2ee) {
                key = null
                currentManager?.remove(partyCode, serverBase)
            } else if (taken != null) {
                key = taken
            }
            if (hasE2ee && created && _mode.value == ChatMode.Encrypted && key == null) {
                key = currentManager?.createForNewParty(partyCode, serverBase)
            }
            val reason = welcomeReason(features, summary, keyWasDropped, key != null)
            val newAvailability = recomputeAvailabilityLocked()
            _diagnostics.value = ChatWelcomeDiagnostics(summary, reason)
            logChatDiagnostics(welcomeKeys, summary, oldAvailability, newAvailability, reason)
        }
    }

    /** Attaches persistent room key storage and the public base used for invite links. */
    fun attachKeyStorage(storage: RoomKeyStorage, publicInviteBase: () -> String) {
        val attached = RoomKeyManager(
            storage = storage,
            holder = InviteKeyHolder,
            nowMs = clock,
            random = { RoomKey.generate() },
            publicInviteBase = publicInviteBase,
        )
        synchronized(lock) { manager = attached }
    }

    fun purgeExpiredKeys() {
        manager?.purgeExpired()
    }

    /** Marks that this device creates the next party; the next welcome consumes it. */
    fun markCreatedParty() {
        synchronized(lock) { pendingCreatedParty = true }
    }

    /** Accepts a bare 43-character key or an invite link. Returns false on bad input. */
    fun submitKeyText(text: String): Boolean {
        val trimmed = text.trim()
        val parsed = if (trimmed.length == 43) RoomKey.fromBase64Url(trimmed) else null
        val key = parsed ?: when (val result = InviteKeyParser.parse(trimmed)) {
            is InviteKeyResult.Found -> result.key
            else -> return false
        }
        setKey(key)
        return true
    }

    /** Invite links for the current room when a room key is held. */
    fun currentInviteLinks(): InviteLinks? = synchronized(lock) {
        val code = partyCode ?: return@synchronized null
        val held = key ?: return@synchronized null
        manager?.inviteLinks(code, serverBase, held)
    }

    /** Stores [key] and decrypts every retained message that failed for want of one. */
    fun setKey(key: RoomKey) {
        synchronized(lock) {
            val oldAvailability = _availability.value
            this.key = key
            val code = partyCode
            if (code != null) {
                manager?.storeKey(code, serverBase, key)
                _messages.value = _messages.value.map { message ->
                    decryptRetainedLocked(message, code, key)
                }
            }
            val newAvailability = recomputeAvailabilityLocked()
            if (newAvailability != oldAvailability) {
                logChatDiagnostics(emptyList(), _diagnostics.value.featureSummary, oldAvailability, newAvailability, "set_key")
            }
            _events.tryEmit(ChatEvent.KeyAccepted)
        }
    }

    /** The held room key when it belongs to [code]. */
    fun keyFor(code: String): RoomKey? = synchronized(lock) {
        if (partyCode == code) key else null
    }

    /** Removes the persisted key for [code] on [serverBase] without touching chat state. */
    fun forgetStoredKey(code: String, serverBase: String?) {
        synchronized(lock) { manager?.remove(code, serverBase) }
    }

    /** Forgets the room key and removes the persisted key for the active party. */
    fun clearKey() {
        synchronized(lock) {
            val oldAvailability = _availability.value
            key = null
            val code = partyCode
            if (code != null) manager?.remove(code, serverBase)
            val newAvailability = recomputeAvailabilityLocked()
            if (newAvailability != oldAvailability) {
                logChatDiagnostics(emptyList(), _diagnostics.value.featureSummary, oldAvailability, newAvailability, "clear_key")
            }
        }
    }

    fun setMode(mode: ChatMode) {
        synchronized(lock) { _mode.value = mode }
    }

    /** Handles one incoming server "chat" frame. Malformed frames are ignored. */
    fun onFrame(frame: JsonObject) {
        val receivedAt = clock()
        val parsed = ChatFrames.parseReceived(frame) ?: return
        synchronized(lock) {
            when (parsed) {
                is ReceivedChatFrame.Plain -> {
                    val content = ChatContent.Text(
                        text = ChatTextCleaner.clean(parsed.text),
                        encrypted = false,
                    )
                    appendLocked(parsed, receivedAt, content)
                }

                is ReceivedChatFrame.Encrypted -> {
                    if (!nonceGuard.firstSeen(parsed.nonce)) return
                    val content = decryptIncomingLocked(parsed)
                    appendLocked(parsed, receivedAt, content)
                }
            }
        }
    }

    /**
     * Handles an "error" frame. Returns true when the code is a "chat_*" code
     * and the frame has been consumed.
     */
    fun onError(frame: JsonObject): Boolean {
        val code = ChatFrames.errorCode(frame) ?: return false
        if (!code.startsWith("chat_")) return false
        _events.tryEmit(ChatEvent.Rejected(code))
        return true
    }

    /** Sends one message through [send]. Never downgrades encrypted mode to plain text. */
    fun sendChat(text: String, send: (JsonObject) -> Boolean): SendResult {
        var frame: JsonObject? = null
        val early: SendResult? = synchronized(lock) {
            if (_availability.value == ChatAvailability.Unavailable) {
                return@synchronized SendResult.ChatUnavailable
            }
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return@synchronized SendResult.Empty
            if (trimmed.codePointCount(0, trimmed.length) > ChatFrames.MAX_CODE_POINTS) {
                return@synchronized SendResult.TooLong
            }
            when (_mode.value) {
                ChatMode.Encrypted -> {
                    if ("chat-e2ee" !in features) return@synchronized SendResult.EncryptionUnavailable
                    val held = key
                    if (held == null) {
                        _events.tryEmit(ChatEvent.KeyMissing)
                        return@synchronized SendResult.NeedsKey
                    }
                    val code = partyCode
                    val self = selfMemberId
                    if (code == null || self == null) return@synchronized SendResult.NotConnected
                    when (val result = encrypt(trimmed, code, self, held)) {
                        is ChatCipher.EncryptResult.Encrypted -> {
                            frame = ChatFrames.buildEncrypted(result.nonce, result.ct)
                            null
                        }
                        ChatCipher.EncryptResult.ChatEmpty -> SendResult.Empty
                        ChatCipher.EncryptResult.ChatTooLong -> SendResult.TooLong
                    }
                }

                ChatMode.Plain -> {
                    if ("chat" !in features) return@synchronized SendResult.ChatUnavailable
                    val cleaned = ChatTextCleaner.clean(trimmed)
                    if (cleaned.isEmpty()) return@synchronized SendResult.Empty
                    frame = ChatFrames.buildPlain(cleaned)
                    null
                }
            }
        }
        if (early != null) return early
        val outgoing = frame ?: return SendResult.NotConnected
        return if (send(outgoing)) SendResult.Sent else SendResult.NotConnected
    }

    /** Clears every piece of party chat state. */
    fun onLeave() {
        synchronized(lock) {
            val oldAvailability = _availability.value
            val oldSummary = _diagnostics.value.featureSummary
            val code = partyCode
            val server = serverBase
            _messages.value = emptyList()
            pending.clear()
            key = null
            features = emptySet()
            partyCode = null
            serverBase = null
            selfMemberId = null
            nonceGuard.clear()
            pendingCreatedParty = false
            _mode.value = ChatMode.Encrypted
            _availability.value = ChatAvailability.Unavailable
            _diagnostics.value = ChatWelcomeDiagnostics()
            if (oldAvailability != ChatAvailability.Unavailable) {
                logChatDiagnostics(emptyList(), oldSummary, oldAvailability, ChatAvailability.Unavailable, "leave")
            }
            if (code != null) manager?.remove(code, server)
        }
    }

    private fun decryptIncomingLocked(frame: ReceivedChatFrame.Encrypted): ChatContent {
        val code = partyCode
        val held = key
        if (code == null || held == null) {
            return ChatContent.Unreadable(ChatContent.Unreadable.Reason.NoKey)
        }
        return when (val result = decrypt(frame.nonce, frame.ct, code, frame.memberId, held)) {
            is ChatCipher.DecryptResult.Decrypted ->
                ChatContent.Text(result.text, encrypted = true)

            is ChatCipher.DecryptResult.Failure -> when (result.reason) {
                ChatCipher.FailureReason.AuthFailed ->
                    ChatContent.Unreadable(ChatContent.Unreadable.Reason.AuthFailed)

                ChatCipher.FailureReason.BadFormat ->
                    ChatContent.Unreadable(ChatContent.Unreadable.Reason.BadFormat)
            }
        }
    }

    private fun decryptRetainedLocked(message: ChatMessage, code: String, key: RoomKey): ChatMessage {
        val content = message.content
        if (content !is ChatContent.Unreadable) return message
        if (content.reason != ChatContent.Unreadable.Reason.NoKey &&
            content.reason != ChatContent.Unreadable.Reason.AuthFailed
        ) {
            return message
        }
        val saved = pending[message.localId] ?: return message
        return when (val result = decrypt(saved.nonce, saved.ct, code, message.memberId, key)) {
            is ChatCipher.DecryptResult.Decrypted -> {
                pending.remove(message.localId)
                message.copy(content = ChatContent.Text(result.text, encrypted = true))
            }

            is ChatCipher.DecryptResult.Failure -> when (result.reason) {
                ChatCipher.FailureReason.AuthFailed ->
                    message.copy(
                        content = ChatContent.Unreadable(ChatContent.Unreadable.Reason.AuthFailed),
                    )

                ChatCipher.FailureReason.BadFormat -> {
                    pending.remove(message.localId)
                    message.copy(
                        content = ChatContent.Unreadable(ChatContent.Unreadable.Reason.BadFormat),
                    )
                }
            }
        }
    }

    private fun appendLocked(frame: ReceivedChatFrame, receivedAtMs: Long, content: ChatContent) {
        val id = nextId()
        if (content is ChatContent.Unreadable &&
            content.reason != ChatContent.Unreadable.Reason.BadFormat &&
            frame is ReceivedChatFrame.Encrypted
        ) {
            pending[id] = Pending(frame.nonce, frame.ct)
        }
        val message = ChatMessage(
            localId = id,
            memberId = frame.memberId,
            displayName = frame.displayName,
            atMs = frame.atMs,
            receivedAtMs = receivedAtMs,
            isSelf = frame.memberId == selfMemberId,
            content = content,
        )
        val updated = _messages.value + message
        if (updated.size <= MAX_MESSAGES) {
            _messages.value = updated
            return
        }
        val kept = updated.takeLast(MAX_MESSAGES)
        _messages.value = kept
        val keptIds = kept.mapTo(HashSet()) { it.localId }
        pending.keys.retainAll(keptIds)
    }

    private fun recomputeAvailabilityLocked(): ChatAvailability {
        val next = when {
            "chat" !in features -> ChatAvailability.Unavailable
            "chat-e2ee" !in features -> ChatAvailability.PlainOnly
            key != null -> ChatAvailability.EncryptedReady
            else -> ChatAvailability.EncryptedNeedsKey
        }
        _availability.value = next
        return next
    }

    private fun welcomeReason(
        features: Set<String>,
        summary: String,
        keyWasDropped: Boolean,
        hasKey: Boolean,
    ): String = when {
        summary == "absent" -> "no_features"
        "chat" !in features -> "chat_missing"
        keyWasDropped -> "key_dropped"
        "chat-e2ee" !in features -> "plain_only"
        hasKey -> "e2ee_ready"
        else -> "e2ee_needs_key"
    }

    private fun featuresLabel(features: Set<String>): String =
        features.joinToString(", ", "[", "]") { "\"$it\"" }

    private fun logChatDiagnostics(
        welcomeKeys: List<String>,
        featuresSummary: String,
        oldAvailability: ChatAvailability,
        newAvailability: ChatAvailability,
        reason: String,
    ) {
        val line = "chat: welcome topLevelKeys=[${welcomeKeys.joinToString(", ")}] " +
            "features=$featuresSummary availability=${oldAvailability.name}->${newAvailability.name} reason=$reason"
        onDiagnostic(line)
    }

    companion object {
        const val MAX_MESSAGES: Int = 200
    }
}
