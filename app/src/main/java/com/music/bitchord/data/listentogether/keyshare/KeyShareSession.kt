/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.keyshare

import com.music.bitchord.data.listentogether.crypto.Base64Url
import com.music.bitchord.data.listentogether.crypto.ChatCipher
import com.music.bitchord.data.listentogether.crypto.RoomKey

internal class HeldKey(val version: Int, val key: ByteArray, var expiresAt: Long?)

class KnownMemberKey(val publicKey: ByteArray, val keyVersion: Int, val verified: Boolean)

internal class PendingRekey(val requestedAt: Long, val rateNotBefore: Long, val waitDeadline: Long?)

internal enum class LadderKind { Serve, Migration }

internal class LadderEntry(
    val kind: LadderKind,
    val targetId: String,
    val versionAtStart: Int,
    val fireAt: Long,
)

internal class PendingAsk(val requestedAt: Long, val expiresAt: Long)

/**
 * The key-sharing state machine of docs/KEY_SHARING.md, ported from the
 * reference implementation. Inputs and outputs are plain values; the clock,
 * randomness and key pair source are injected.
 */
class KeyShareSession(options: KeyShareOptions) {
    val partyCode: String = options.partyCode
    val memberId: String = options.memberId
    val timing: KeyShareTiming = options.timing
    internal val nowMs: () -> Long = options.nowMs
    internal val random: RandomSource = options.random
    internal val keyPairSource: KeyPairSource = options.keyPairSource
    internal var maxFrameBytes: Int = options.maxFrameBytes
    internal var policy: DistributionPolicy = options.policy
    internal val createKeyOnStart: Boolean = options.createKey

    internal var ephemeral: KeyPair = keyPairSource.create(random)
    /** Newest first; index 0 is the current version. */
    internal val keys = mutableListOf<HeldKey>()
    internal var roster: LinkedHashMap<String, RosterMember> = LinkedHashMap()
    internal var hostId: String? = null
    internal val knownKeys = HashMap<String, KnownMemberKey>()
    /** Ids that passed current-key proof or received a key from this host. */
    internal val admitted = HashSet<String>()

    internal var started = false
    internal var stopped = false

    internal var helloNextAt: Long? = null
    internal var helloStep = 0
    internal var noKeyReported = false
    internal var pendingHelloAt: Long? = null
    internal var refusedByServer = false

    internal val pendingKeyBatch = LinkedHashSet<String>()
    internal var keyBatchDue: Long? = null
    internal val refusedSentAt = HashMap<String, Long>()
    internal val pendingAsk = HashMap<String, PendingAsk>()

    internal val ladders = mutableListOf<LadderEntry>()
    internal var currentDistributor: String? = null
    internal var currentInstalledAt = 0L

    internal var lastRekeyAt: Long? = null
    internal var pendingRekey: PendingRekey? = null
    internal var versionLimitReported = false
    internal var limitTooLow = false

    internal var tokens: Double = timing.tokenBurst
    internal var tokenLast: Long = options.nowMs()
    internal val keySentTimes = mutableListOf<Long>()
    internal val outbox = mutableListOf<KeyShareMessage>()
    internal val pendingChat = mutableListOf<ChatFrameRequest>()
    internal var backoffUntil = 0L
    internal var backoffMs: Long = timing.rateBackoffInitialMs
    internal var lastRateErrorAt: Long? = null
    internal var lastAttempt: KeyShareMessage? = null

    internal val seenKeyShareNonces = HashSet<String>()
    internal val seenChatNonces = HashSet<String>()

    init {
        val initial = options.initialKey
        if (initial != null) {
            require(initial.size == KeyShareCrypto.KEY_BYTES) { "initial key must be 32 bytes" }
            require(options.initialKeyVersion in 0..MAX_KEY_VERSION) { "initial key version must be 0..255" }
            keys.add(HeldKey(options.initialKeyVersion, initial.copyOf(), null))
        }
    }

    fun holdsKey(): Boolean = keys.isNotEmpty()

    /** Current key version, or null when there is no key or the version is unknown. */
    fun currentKeyVersion(): Int? {
        if (keys.isEmpty()) return null
        val version = keys[0].version
        return if (version == 0) null else version
    }

    fun currentSafetyCode(): SafetyCode? {
        if (keys.isEmpty()) return null
        val held = keys[0]
        if (held.version < 1) return null
        val digits = KeyShareCrypto.safetyCodeNumber(held.key, partyCode, held.version)
        return SafetyCode(held.version, digits, KeyShareCrypto.formatSafetyCode(digits))
    }

    fun knownPublicKey(memberId: String): KnownMemberKey? {
        val entry = knownKeys[memberId] ?: return null
        return KnownMemberKey(entry.publicKey.copyOf(), entry.keyVersion, entry.verified)
    }

    fun isAdmitted(memberId: String): Boolean = admitted.contains(memberId)

    fun isHost(): Boolean = hostId == this.memberId

    fun policyName(): DistributionPolicy = policy

    /** Host policy change. */
    fun setPolicy(policy: DistributionPolicy): Outputs {
        this.policy = policy
        return Outputs()
    }

    /** K1 compatibility wrapper: true maps to PRIVATE, false to AUTO. */
    fun setPrivateMode(enabled: Boolean): Outputs =
        setPolicy(if (enabled) DistributionPolicy.Private else DistributionPolicy.Auto)

    /** Local leave: discard private keys, room keys and pending state (best effort). */
    fun leave() {
        if (stopped) return
        stopped = true
        ephemeral.zeroize()
        for (held in keys) KeyShareCrypto.zeroize(held.key)
        keys.clear()
        knownKeys.clear()
        admitted.clear()
        roster.clear()
        outbox.clear()
        pendingChat.clear()
        pendingKeyBatch.clear()
        pendingAsk.clear()
        ladders.clear()
        pendingRekey = null
        refusedSentAt.clear()
        seenKeyShareNonces.clear()
        seenChatNonces.clear()
        lastAttempt = null
    }

    /** Encrypt one chat message through the shared token bucket. */
    fun encryptChat(plaintext: String): ChatFrameRequest {
        check(!stopped && keys.isNotEmpty()) { "no room key" }
        val nonce = KeyShareCrypto.generateChatNonce(random)
        val result = ChatCipher.encryptWithNonce(
            plaintext,
            nonce,
            partyCode,
            memberId,
            roomKeyFromBytes(keys[0].key),
        )
        val encrypted = result as? ChatCipher.EncryptResult.Encrypted
            ?: throw IllegalArgumentException("chat text rejected")
        val request = ChatFrameRequestImpl(encrypted.nonce, encrypted.ct, this)
        pendingChat.add(request)
        return request
    }

    internal fun releaseChat(request: ChatFrameRequest): Boolean {
        if (stopped) return false
        if (pendingChat.isEmpty() || pendingChat[0] !== request) return false
        val now = nowMs()
        refillTokens(now)
        if (now < backoffUntil) return false
        if (outbox.isNotEmpty()) return false
        if (tokens < 1) return false
        tokens -= 1
        pendingChat.removeAt(0)
        lastAttempt = null
        return true
    }

    /** Read one chat frame: newest key first, then the previous keys in grace. */
    fun decryptChat(senderMemberId: String, nonceText: String, ctText: String): String? {
        if (stopped) return null
        pruneKeys(nowMs())
        if (seenChatNonces.contains(nonceText)) return null
        val nonce = Base64Url.decode(nonceText)
        val ct = Base64Url.decode(ctText)
        if (nonce == null || ct == null) return null
        if (nonce.size != KeyShareCrypto.NONCE_BYTES || ct.size < 17) return null
        for (held in keys.sortedByDescending { it.version }) {
            if (held.expiresAt != null && held.expiresAt!! <= nowMs()) continue
            val result = ChatCipher.decrypt(nonceText, ctText, partyCode, senderMemberId, roomKeyFromBytes(held.key))
            if (result is ChatCipher.DecryptResult.Decrypted) {
                seenChatNonces.add(nonceText)
                return result.text
            }
        }
        return null
    }

    private fun roomKeyFromBytes(bytes: ByteArray): RoomKey =
        RoomKey.fromBase64Url(Base64Url.encode(bytes)) ?: error("bad room key")

    private class ChatFrameRequestImpl(
        override val nonce: String,
        override val ct: String,
        private val session: KeyShareSession,
    ) : ChatFrameRequest {
        override fun release(): Boolean = session.releaseChat(this)
    }
}
