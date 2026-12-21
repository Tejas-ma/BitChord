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

internal fun KeyShareSession.installRoster(members: List<RosterMember>) {
    val next = LinkedHashMap<String, RosterMember>()
    for (member in members) next[member.memberId] = member.copy()
    roster = next
    hostId = members.firstOrNull { it.isHost }?.memberId
}

internal fun KeyShareSession.pruneKeys(now: Long) {
    if (keys.size <= 1) return
    val kept = mutableListOf<HeldKey>()
    for (held in keys) {
        if (held === keys[0]) {
            kept.add(held)
        } else if (held.expiresAt != null && held.expiresAt!! > now) {
            kept.add(held)
        } else {
            KeyShareCrypto.zeroize(held.key)
        }
    }
    keys.clear()
    keys.addAll(kept)
}

internal fun KeyShareSession.recordKeyChange(reason: KeyChangeReason, version: Int, outputs: Outputs) {
    outputs.keyChanges.add(KeyChange(version, reason))
    outputs.events.add(KeyChanged(version, reason))
    val code = currentSafetyCode()
    if (code != null) outputs.events.add(code)
}

internal fun KeyShareSession.enqueueHello() {
    if (stopped) return
    if (keys.isNotEmpty()) {
        val current = keys[0]
        val proof = KeyShareCrypto.roomKeyProof(current.key, partyCode, memberId, ephemeral.publicKey)
        outbox.add(
            HelloMessage(
                publicKey = ephemeral.publicKey.copyOf(),
                keyVersion = if (current.version >= 1) current.version else 0,
                proof = proof,
            ),
        )
    } else {
        outbox.add(
            HelloMessage(
                publicKey = ephemeral.publicKey.copyOf(),
                keyVersion = 0,
                proof = ByteArray(KeyShareCrypto.PROOF_BYTES),
            ),
        )
    }
}

internal fun KeyShareSession.enqueueHelloRequest() {
    outbox.add(HelloRequestMessage)
}

internal fun KeyShareSession.refillTokens(now: Long) {
    val elapsed = maxOf(0L, now - tokenLast)
    if (elapsed > 0) {
        tokens = minOf(timing.tokenBurst, tokens + (elapsed / 1000.0) * timing.tokenRefillPerSecond)
        tokenLast = now
    }
}

internal fun KeyShareSession.flush(now: Long, outputs: Outputs) {
    if (limitTooLow) return
    refillTokens(now)
    pruneSentTimes(now)
    while (outbox.isNotEmpty()) {
        if (now < backoffUntil) break
        if (keySentTimes.size >= timing.rateMaxFrames) break
        if (tokens < 1) break
        val message = outbox.removeAt(0)
        val nonce = KeyShareCrypto.generateKeyShareNonce(random)
        val ct = encodeMessage(message)
        tokens -= 1
        keySentTimes.add(now)
        lastAttempt = message
        outputs.frames.add(OutgoingFrame(Base64Url.encode(nonce), Base64Url.encode(ct), message))
    }
}

internal fun KeyShareSession.pruneSentTimes(now: Long) {
    while (keySentTimes.isNotEmpty() && now - keySentTimes[0] >= timing.rateWindowMs) {
        keySentTimes.removeAt(0)
    }
}

internal fun KeyShareSession.handleHelloRequest(senderId: String, now: Long) {
    if (!roster.containsKey(senderId)) return
    val delay = KeyShareCrypto.randomInt(random, (timing.helloRequestAnswerMaxMs + 1).toInt())
    val at = now + delay
    if (pendingHelloAt == null || at < pendingHelloAt!!) pendingHelloAt = at
}

internal fun KeyShareSession.handleRefuse(reason: Int, outputs: Outputs) {
    if (keys.isNotEmpty() && keys[0].version >= 1) return
    refusedByServer = true
    helloNextAt = null
    pendingHelloAt = null
    outputs.events.add(KeyRefused(memberId, refuseReasonName(reason), reason))
}

internal fun KeyShareSession.sendRefuse(memberId: String, reason: Int, now: Long, outputs: Outputs) {
    val last = refusedSentAt[memberId]
    if (last != null && now - last < timing.refuseCooldownMs) return
    refusedSentAt[memberId] = now
    outbox.add(RefuseMessage(reason))
    outputs.events.add(KeyRefused(memberId, refuseReasonName(reason), reason))
}

internal fun KeyShareSession.handleHello(
    senderId: String,
    message: HelloMessage,
    now: Long,
    outputs: Outputs,
): Boolean {
    if (!KeyShareCrypto.isValidPublicKey(message.publicKey)) return false

    val keyless = message.keyVersion == 0 && isZeroBytes(message.proof)
    var verified = false
    if (!keyless && holdsKey()) {
        verified = KeyShareCrypto.verifyRoomKeyProof(
            message.proof,
            keys[0].key,
            partyCode,
            senderId,
            message.publicKey,
        )
    }

    if (isHost() && holdsKey()) {
        if (verified) {
            admitted.add(senderId)
            refusedSentAt.remove(senderId)
        }
        val currentVersion = keys[0].version
        var allowed = false
        when (policy) {
            DistributionPolicy.Auto -> allowed = true
            DistributionPolicy.Private -> {
                allowed = verified || admitted.contains(senderId)
                if (!allowed) {
                    sendRefuse(senderId, REFUSE_PRIVATE_ROOM, now, outputs)
                    return true
                }
            }
            DistributionPolicy.Ask -> {
                if (verified || admitted.contains(senderId)) {
                    allowed = true
                } else if (!pendingAsk.containsKey(senderId)) {
                    val member = roster[senderId]
                    knownKeys[senderId] = KnownMemberKey(message.publicKey.copyOf(), message.keyVersion, false)
                    pendingAsk[senderId] = PendingAsk(now, now + timing.askTimeoutMs)
                    outputs.events.add(KeyRequested(senderId, member?.displayName ?: ""))
                }
            }
        }

        if (allowed) {
            knownKeys[senderId] = KnownMemberKey(message.publicKey.copyOf(), message.keyVersion, verified)
            val needsKey = keyless ||
                !verified ||
                message.keyVersion == 0 ||
                message.keyVersion < currentVersion ||
                message.keyVersion > currentVersion
            if (needsKey) {
                pendingKeyBatch.add(senderId)
                if (keyBatchDue == null) keyBatchDue = now + timing.helloBatchMs
            }
        }
        return true
    }

    if (!keyless && !verified) {
        if (!holdsKey()) {
            knownKeys[senderId] = KnownMemberKey(message.publicKey.copyOf(), message.keyVersion, false)
            return true
        }
        return false
    }

    if (keyless) {
        knownKeys[senderId] = KnownMemberKey(message.publicKey.copyOf(), 0, false)
        if (holdsKey()) scheduleLadder(LadderKind.Serve, senderId, now)
    } else {
        knownKeys[senderId] = KnownMemberKey(message.publicKey.copyOf(), message.keyVersion, true)
    }
    return true
}

internal fun isZeroBytes(bytes: ByteArray): Boolean {
    for (byte in bytes) if (byte != 0.toByte()) return false
    return true
}
