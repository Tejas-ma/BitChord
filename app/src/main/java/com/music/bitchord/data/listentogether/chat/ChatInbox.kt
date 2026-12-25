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

import com.music.bitchord.data.listentogether.PartyMember
import com.music.bitchord.data.listentogether.crypto.Base64Url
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
import com.music.bitchord.data.listentogether.notify.ChatUnreadTracker
import com.music.bitchord.data.listentogether.keyshare.ChatFrameRequest
import com.music.bitchord.data.listentogether.keyshare.DEFAULT_TIMING
import com.music.bitchord.data.listentogether.keyshare.DistributionPolicy
import com.music.bitchord.data.listentogether.keyshare.KeyChange
import com.music.bitchord.data.listentogether.keyshare.KeyChanged
import com.music.bitchord.data.listentogether.keyshare.KeyNeeded
import com.music.bitchord.data.listentogether.keyshare.KeyReceived
import com.music.bitchord.data.listentogether.keyshare.KeyRefused
import com.music.bitchord.data.listentogether.keyshare.KeyShareCrypto
import com.music.bitchord.data.listentogether.keyshare.KeyShareOptions
import com.music.bitchord.data.listentogether.keyshare.KeyShareSession
import com.music.bitchord.data.listentogether.keyshare.KeyShareTiming
import com.music.bitchord.data.listentogether.keyshare.KeyVersionLimit
import com.music.bitchord.data.listentogether.keyshare.NoKey
import com.music.bitchord.data.listentogether.keyshare.Outputs
import com.music.bitchord.data.listentogether.keyshare.RandomSource
import com.music.bitchord.data.listentogether.keyshare.RefuseReasonName
import com.music.bitchord.data.listentogether.keyshare.RosterMember
import com.music.bitchord.data.listentogether.keyshare.SecureRandomSource
import com.music.bitchord.data.listentogether.keyshare.ServerLimitTooLow
import com.music.bitchord.data.listentogether.keyshare.KeyShareEvent as ShareEvent
import com.music.bitchord.data.listentogether.keyshare.KeyRequested as ShareKeyRequested
import com.music.bitchord.data.listentogether.keyshare.KeyTooLong as ShareKeyTooLong
import com.music.bitchord.data.listentogether.keyshare.SafetyCode as ShareSafetyCode
import com.music.bitchord.data.listentogether.keyshare.allow
import com.music.bitchord.data.listentogether.keyshare.currentRoomKeyBytes
import com.music.bitchord.data.listentogether.keyshare.deny
import com.music.bitchord.data.listentogether.keyshare.onServerError
import com.music.bitchord.data.listentogether.keyshare.receiveFrame
import com.music.bitchord.data.listentogether.keyshare.dropChat
import com.music.bitchord.data.listentogether.keyshare.nextWakeAtMs
import com.music.bitchord.data.listentogether.keyshare.replaceKey
import com.music.bitchord.data.listentogether.keyshare.start
import com.music.bitchord.data.listentogether.keyshare.tick
import com.music.bitchord.data.listentogether.keyshare.updateRoster
import com.music.bitchord.data.listentogether.keyshare.versionLimitReached
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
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
 *
 * When the server offers "chat-e2ee" and the mode is encrypted, one
 * [KeyShareSession] owns the room keys of this party: it takes part in the
 * key handshake, encrypts outgoing chat and decrypts incoming chat with the
 * newest key first. A server that lists no "chat-e2ee" follows the old path
 * exactly.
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
    private val scope: CoroutineScope? = null,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val random: RandomSource = SecureRandomSource,
    private val timing: KeyShareTiming = DEFAULT_TIMING,
    private val options: ChatOptions = ChatOptions(),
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

    private var unreadTracker: ChatUnreadTracker? = null
    private val zeroUnread = MutableStateFlow(0)

    /** Other people's messages since the chat was last read, for the in-app badge. */
    val unreadCount: StateFlow<Int>
        get() = unreadTracker?.unreadCount ?: zeroUnread

    /** Wires the unread tracker of this party; null detaches it. */
    fun attachUnreadTracker(tracker: ChatUnreadTracker?) {
        synchronized(lock) { unreadTracker = tracker }
    }

    /** The chat sheet started ([visible] true) or stopped being on screen. */
    fun setChatVisible(visible: Boolean) {
        unreadTracker?.setChatVisible(visible)
    }

    /** Marks every message read and drops the badge. */
    fun markAllRead() {
        unreadTracker?.markAllRead()
    }

    private val _keyStatus = MutableStateFlow<KeyStatus>(KeyStatus.Idle)

    /** What the key sharing of this party has done so far. */
    val keyStatus: StateFlow<KeyStatus> = _keyStatus.asStateFlow()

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

    private var keySession: KeyShareSession? = null
    private var keySink: ((JsonObject) -> Boolean)? = null
    private var keyTicker: Job? = null
    private val _sharePolicy = MutableStateFlow(DistributionPolicy.Auto)
    /** Who gets the key in this party: AUTO, ASK or PRIVATE. Read only for the UI. */
    val policy: StateFlow<DistributionPolicy> = _sharePolicy.asStateFlow()
    private var keyVersionKnown: Int = 0
    private val queuedChat = ArrayDeque<ChatFrameRequest>()
    private var queuedSince: Long? = null

    private data class Pending(val nonce: String, val ct: String)

    /** Nonce and ciphertext of retained encrypted messages that are still unreadable. */
    private val pending = HashMap<Long, Pending>()

    /**
     * Applies the features and identity of a welcome.
     *
     * A reconnect to the same party on the same server keeps the messages,
     * pending ciphertexts, nonce guard, held key and mode. Any other welcome
     * clears the previous party state before it takes a new key.
     *
     * [send] is the transport for key-sharing frames; it is kept for this party.
     */
    fun onWelcome(
        features: Set<String>,
        partyCode: String,
        serverBase: String?,
        selfMemberId: String?,
        welcomeKeys: List<String> = emptyList(),
        featuresSummary: String? = null,
        send: ((JsonObject) -> Boolean)? = null,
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
            val keyWasDropped = !hasE2ee && key != null
            if (!sameSession) {
                _messages.value = emptyList()
                pending.clear()
                nonceGuard.clear()
                key = null
                keyVersionKnown = 0
            }
            this.features = features.toSet()
            this.partyCode = partyCode
            this.serverBase = serverBase
            this.selfMemberId = selfMemberId ?: this.selfMemberId
            if (send != null) keySink = send
            if (!hasE2ee) {
                key = null
                currentManager?.remove(partyCode, serverBase)
            } else if (taken != null) {
                key = taken
            }
            closeKeySessionLocked(keepPolicy = true)
            if (hasE2ee && _mode.value == ChatMode.Encrypted && this.selfMemberId != null) {
                openKeySessionLocked(created = created)
            }
            val reason = welcomeReason(features, summary, keyWasDropped, key != null)
            val newAvailability = recomputeAvailabilityLocked()
            _diagnostics.value = ChatWelcomeDiagnostics(summary, reason)
            logChatDiagnostics(welcomeKeys, summary, oldAvailability, newAvailability, reason)
        }
    }

    /**
     * Feeds the member list of the party to the key-sharing session.
     *
     * [members] are the app's own member records, so ids match the server's.
     * [hostId] names the host even when the member flags do not.
     */
    fun onMembers(members: List<PartyMember>, selfId: String?, hostId: String?) {
        val session = synchronized(lock) {
            if (selfId != null) selfMemberId = selfId
            keySession
        } ?: return
        val roster = members.map { member ->
            RosterMember(
                memberId = member.memberId,
                isHost = member.isHost || member.memberId == hostId,
                connected = member.connected,
                displayName = member.displayName,
            )
        }
        handleKeyShareOutputs(session.updateRoster(roster))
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
            keyVersionKnown = 0
            keySession?.replaceKey(key.copyBytes(), 0)
            val code = partyCode
            if (code != null) {
                manager?.storeKey(code, serverBase, key)
                _messages.value = _messages.value.map { message ->
                    decryptRetainedLocked(message, code, key)
                }
            }
            if (keySession != null) _keyStatus.value = KeyStatus.Received(null)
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
            keyVersionKnown = 0
            closeKeySessionLocked(keepPolicy = true)
            val code = partyCode
            if (code != null) manager?.remove(code, serverBase)
            _keyStatus.value = KeyStatus.Idle
            val newAvailability = recomputeAvailabilityLocked()
            if (newAvailability != oldAvailability) {
                logChatDiagnostics(emptyList(), _diagnostics.value.featureSummary, oldAvailability, newAvailability, "clear_key")
            }
        }
    }

    fun setMode(mode: ChatMode) {
        synchronized(lock) { _mode.value = mode }
    }

    /** ASK policy: give the key to one member who asked. */
    fun allowKey(memberId: String) {
        val session = synchronized(lock) { keySession } ?: return
        handleKeyShareOutputs(session.allow(memberId))
    }

    /** ASK policy: refuse one member who asked. */
    fun denyKey(memberId: String) {
        val session = synchronized(lock) { keySession } ?: return
        handleKeyShareOutputs(session.deny(memberId))
    }

    /** AUTO, ASK or PRIVATE for this party. Kept in memory only. */
    fun setSharePolicy(policy: DistributionPolicy) {
        synchronized(lock) {
            _sharePolicy.value = policy
            keySession?.setPolicy(policy)
        }
    }

    /** The safety code of the current key, to compare in person, or null. */
    fun safetyCode(): String? = synchronized(lock) { keySession?.currentSafetyCode()?.code }

    /** True once the key version ladder is exhausted. */
    val keyVersionLimitReached: Boolean
        get() = synchronized(lock) { keySession?.versionLimitReached() == true }

    /** Handles one incoming server "chat" frame. Malformed frames are ignored. */
    fun onFrame(frame: JsonObject) {
        val receivedAt = clock()
        val parsed = ChatFrames.parseReceived(frame) ?: return
        if (parsed is ReceivedChatFrame.Encrypted) {
            val session = synchronized(lock) { keySession }
            if (session != null) {
                val result = session.receiveFrame(parsed.memberId, parsed.nonce, parsed.ct)
                handleKeyShareOutputs(result.outputs)
                // Consumed as key sharing: never shown, never stored as a message.
                if (result.handled) return
            }
        }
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
        if (code == "chat_rate_limited" || code == "chat_too_long") {
            val session = synchronized(lock) { keySession }
            if (session != null) handleKeyShareOutputs(session.onServerError(code))
        }
        _events.tryEmit(ChatEvent.Rejected(code))
        return true
    }

    /** One timer step of the key-sharing session, for tests and the ticker. */
    internal fun tickKeyShare() {
        val session = synchronized(lock) { keySession } ?: return
        handleKeyShareOutputs(session.tick())
        flushQueuedChat()
    }

    /** Sends one message through [send]. Never downgrades encrypted mode to plain text. */
    fun sendChat(text: String, send: (JsonObject) -> Boolean): SendResult {
        var frame: JsonObject? = null
        var queued = false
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
                    val code = partyCode
                    val self = selfMemberId
                    if (code == null || self == null) return@synchronized SendResult.NotConnected
                    val session = keySession
                    if (session != null && session.holdsKey()) {
                        val request = runCatching { session.encryptChat(trimmed) }.getOrNull()
                            ?: return@synchronized SendResult.Empty
                        if (request.release()) {
                            frame = ChatFrames.buildEncrypted(request.nonce, request.ct)
                            null
                        } else {
                            val now = clock()
                            val since = queuedSince ?: now
                            if (queuedChat.size >= options.maxQueuedChat || now - since >= options.queueMaxWaitMs) {
                                session.dropChat(request)
                                SendResult.RateLimited
                            } else {
                                if (queuedChat.isEmpty()) queuedSince = now
                                queuedChat.addLast(request)
                                queued = true
                                null
                            }
                        }
                    } else {
                        val held = key
                        if (held == null) {
                            _events.tryEmit(ChatEvent.KeyMissing)
                            return@synchronized SendResult.NeedsKey
                        }
                        when (val result = encrypt(trimmed, code, self, held)) {
                            is ChatCipher.EncryptResult.Encrypted -> {
                                frame = ChatFrames.buildEncrypted(result.nonce, result.ct)
                                null
                            }
                            ChatCipher.EncryptResult.ChatEmpty -> SendResult.Empty
                            ChatCipher.EncryptResult.ChatTooLong -> SendResult.TooLong
                        }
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
        if (queued) return SendResult.Sent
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
            closeKeySessionLocked(keepPolicy = false)
            _messages.value = emptyList()
            pending.clear()
            key = null
            features = emptySet()
            partyCode = null
            serverBase = null
            selfMemberId = null
            keySink = null
            keyVersionKnown = 0
            nonceGuard.clear()
            pendingCreatedParty = false
            _sharePolicy.value = DistributionPolicy.Auto
            _mode.value = ChatMode.Encrypted
            _availability.value = ChatAvailability.Unavailable
            _diagnostics.value = ChatWelcomeDiagnostics()
            unreadTracker?.onLeave()
            if (oldAvailability != ChatAvailability.Unavailable) {
                logChatDiagnostics(emptyList(), oldSummary, oldAvailability, ChatAvailability.Unavailable, "leave")
            }
            if (code != null) manager?.remove(code, server)
        }
    }

    // ------------------------------------------------------- key sharing --

    private fun closeKeySessionLocked(keepPolicy: Boolean) {
        keyTicker?.cancel()
        keyTicker = null
        keySession?.leave()
        keySession = null
        queuedChat.clear()
        queuedSince = null
        if (!keepPolicy) {
            keyVersionKnown = 0
            _keyStatus.value = KeyStatus.Idle
        }
    }

    private fun openKeySessionLocked(created: Boolean) {
        val code = partyCode ?: return
        val self = selfMemberId ?: return
        var seed = key
        var seedVersion = keyVersionKnown
        var letSessionCreate = false
        if (seed == null && created) {
            // The creator makes version 1, stored exactly as before.
            val made = manager?.createForNewParty(code, serverBase)
            if (made != null) {
                seed = made
                seedVersion = 1
            } else {
                letSessionCreate = true
            }
        }
        key = seed
        keyVersionKnown = seedVersion
        // The device budget stays below both real server limits.
        val budget = timing.copy(
            tokenBurst = options.sendBurst,
            tokenRefillPerSecond = options.sendRefillPerSecond,
            rateMaxFrames = options.keyShareMaxFrames,
            rateWindowMs = options.keyShareWindowMs,
        )
        val session = KeyShareSession(
            KeyShareOptions(
                partyCode = code,
                memberId = self,
                nowMs = clock,
                random = random,
                maxFrameBytes = options.maxFrameBytes,
                timing = budget,
                policy = _sharePolicy.value,
                initialKey = seed?.copyBytes(),
                initialKeyVersion = seedVersion.coerceIn(0, 255),
                createKey = letSessionCreate,
            ),
        )
        keySession = session
        _keyStatus.value = KeyStatus.Waiting
        handleKeyShareOutputsLocked(session.start(emptyList()), session)
        // An event from the start (a refusal, a too-small limit) wins.
        if (session.holdsKey() && _keyStatus.value == KeyStatus.Waiting) {
            val version = session.currentKeyVersion()
            _keyStatus.value = KeyStatus.Received(version?.takeIf { it >= 1 })
        }
        startKeyTicker()
    }

    private fun startKeyTicker() {
        val scope = scope ?: return
        keyTicker?.cancel()
        keyTicker = scope.launch {
            while (isActive) {
                val session = synchronized(lock) { keySession } ?: break
                val due = session.nextWakeAtMs()
                val waitMs = if (due == null) TICK_IDLE_MS else maxOf(0L, due - clock())
                delayFn(waitMs)
                val outputs = synchronized(lock) { keySession?.tick() }
                if (outputs != null) handleKeyShareOutputs(outputs)
                flushQueuedChat()
            }
        }
    }

    private fun handleKeyShareOutputs(outputs: Outputs) {
        synchronized(lock) { handleKeyShareOutputsLocked(outputs, keySession) }
    }

    private fun handleKeyShareOutputsLocked(outputs: Outputs, session: KeyShareSession?) {
        for (frame in outputs.frames) {
            val sink = keySink ?: break
            sink(ChatFrames.buildEncrypted(frame.nonce, frame.ct))
        }
        if (session != null) {
            for (change in outputs.keyChanges) applySessionKeyLocked(change, session)
        }
        for (event in outputs.events) onKeyShareEventLocked(event, session)
    }

    private fun applySessionKeyLocked(change: KeyChange, session: KeyShareSession) {
        val bytes = session.currentRoomKeyBytes() ?: return
        val roomKey = RoomKey.fromBase64Url(Base64Url.encode(bytes)) ?: return
        val oldAvailability = _availability.value
        key = roomKey
        keyVersionKnown = change.version
        val code = partyCode
        if (code != null) {
            manager?.storeKey(code, serverBase, roomKey)
            _messages.value = _messages.value.map { message ->
                decryptRetainedLocked(message, code, roomKey)
            }
        }
        val newAvailability = recomputeAvailabilityLocked()
        if (newAvailability != oldAvailability) {
            logChatDiagnostics(
                emptyList(),
                _diagnostics.value.featureSummary,
                oldAvailability,
                newAvailability,
                "key_change",
            )
        }
        _keyStatus.value = KeyStatus.Received(change.version.takeIf { it >= 1 })
    }

    private fun onKeyShareEventLocked(event: ShareEvent, session: KeyShareSession?) {
        when (event) {
            is KeyNeeded -> {
                if (session == null || !session.holdsKey()) _keyStatus.value = KeyStatus.Waiting
            }
            is KeyReceived -> _keyStatus.value = KeyStatus.Received(event.version.takeIf { it >= 1 })
            is KeyChanged -> Unit
            is ShareSafetyCode -> _events.tryEmit(ChatEvent.SafetyCode(event.code))
            is NoKey -> _keyStatus.value = KeyStatus.NoKey
            is KeyRefused -> _keyStatus.value = KeyStatus.Refused(
                when (event.reason) {
                    RefuseReasonName.NeedsInviteLink -> KeyRefuseReason.NeedsInviteLink
                    RefuseReasonName.Declined -> KeyRefuseReason.Declined
                    RefuseReasonName.Other -> KeyRefuseReason.Other
                },
            )
            is ShareKeyRequested -> _events.tryEmit(ChatEvent.KeyRequested(event.memberId, event.displayName))
            is ServerLimitTooLow -> _keyStatus.value = KeyStatus.ServerLimitTooLow
            is ShareKeyTooLong -> Unit
            is KeyVersionLimit -> Unit
        }
    }

    private fun flushQueuedChat() {
        while (true) {
            val request = synchronized(lock) {
                val session = keySession
                val head = queuedChat.firstOrNull()
                if (session == null || head == null) return@synchronized null
                if (!head.release()) return@synchronized null
                queuedChat.removeFirst()
                if (queuedChat.isEmpty()) queuedSince = null
                head
            } ?: return
            val sink = synchronized(lock) { keySink } ?: return
            sink(ChatFrames.buildEncrypted(request.nonce, request.ct))
        }
    }

    private fun decryptIncomingLocked(frame: ReceivedChatFrame.Encrypted): ChatContent {
        val code = partyCode
        val session = keySession
        if (session != null && session.holdsKey()) {
            val text = session.decryptChat(frame.memberId, frame.nonce, frame.ct)
            if (text != null) return ChatContent.Text(text, encrypted = true)
            return unreadableFor(session, frame)
        }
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

    private fun unreadableFor(
        session: KeyShareSession?,
        frame: ReceivedChatFrame.Encrypted,
    ): ChatContent {
        val nonce = Base64Url.decode(frame.nonce)
        val ct = Base64Url.decode(frame.ct)
        if (nonce == null || ct == null ||
            nonce.size != KeyShareCrypto.NONCE_BYTES || ct.size < 17
        ) {
            return ChatContent.Unreadable(ChatContent.Unreadable.Reason.BadFormat)
        }
        if (session == null || !session.holdsKey()) {
            return ChatContent.Unreadable(ChatContent.Unreadable.Reason.NoKey)
        }
        return ChatContent.Unreadable(ChatContent.Unreadable.Reason.AuthFailed)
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
        val session = keySession
        if (session != null && session.holdsKey()) {
            val text = session.decryptChat(message.memberId, saved.nonce, saved.ct)
            return if (text != null) {
                pending.remove(message.localId)
                message.copy(content = ChatContent.Text(text, encrypted = true))
            } else {
                message.copy(
                    content = ChatContent.Unreadable(ChatContent.Unreadable.Reason.AuthFailed),
                )
            }
        }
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
            notifyUnreadLocked(message)
            return
        }
        val kept = updated.takeLast(MAX_MESSAGES)
        _messages.value = kept
        val keptIds = kept.mapTo(HashSet()) { it.localId }
        pending.keys.retainAll(keptIds)
        notifyUnreadLocked(message)
    }

    /**
     * Hands one appended message to the unread tracker.
     *
     * Only a freshly appended frame gets here, so a message that turns readable
     * later (see [decryptRetainedLocked]) is never counted or notified twice.
     */
    private fun notifyUnreadLocked(message: ChatMessage) {
        val code = partyCode ?: return
        unreadTracker?.onMessage(message, code)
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

        /** Default number of user messages that may wait for the send budget. */
        const val MAX_QUEUED_CHAT: Int = 50

        /** Default wait after which a user message is refused instead of queued. */
        const val QUEUE_MAX_WAIT_MS: Long = 5_000L

        /** The ticker sleeps this long when no timer is due. */
        private const val TICK_IDLE_MS: Long = 30_000L
    }
}
