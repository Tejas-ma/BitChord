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

/** Deterministic ladder: key holders sorted by member id; rank r waits (r + 1) * step. */
internal fun KeyShareSession.scheduleLadder(kind: LadderKind, targetId: String, now: Long) {
    if (!holdsKey()) return
    val versionAtStart = keys[0].version
    val holders = mutableListOf<String>()
    for (id in roster.keys) {
        if (id == memberId) {
            holders.add(id)
            continue
        }
        val known = knownKeys[id]
        if (known == null || known.keyVersion > 0) holders.add(id)
    }
    holders.sort()
    val rank = holders.indexOf(memberId)
    if (rank < 0) return
    if (ladders.any { it.kind == kind && it.targetId == targetId }) return
    val jitter = KeyShareCrypto.randomInt(random, (timing.ladderJitterMaxMs + 1).toInt())
    ladders.add(
        LadderEntry(kind, targetId, versionAtStart, now + timing.ladderStepMs * (rank + 1) + jitter),
    )
}

internal fun KeyShareSession.cancelLadders(version: Int) {
    ladders.removeAll { entry ->
        if (entry.kind == LadderKind.Migration) {
            version > entry.versionAtStart
        } else {
            version >= entry.versionAtStart
        }
    }
}

internal fun KeyShareSession.handleKey(
    senderId: String,
    message: KeyMessage,
    now: Long,
    outputs: Outputs,
): Boolean {
    val currentVersion = if (keys.isNotEmpty()) keys[0].version else 0

    for (entry in message.entries) {
        pendingKeyBatch.remove(entry.recipientMemberId)
        ladders.removeAll { it.kind == LadderKind.Serve && it.targetId == entry.recipientMemberId }
    }
    ladders.removeAll { entry ->
        if (entry.kind == LadderKind.Migration) {
            message.keyVersion > entry.versionAtStart
        } else {
            message.keyVersion >= entry.versionAtStart
        }
    }

    val entry = message.entries.firstOrNull { it.recipientMemberId == memberId } ?: return true
    val current = keys.firstOrNull()

    if (
        message.keyVersion == currentVersion &&
        current != null &&
        currentVersion > 0 &&
        currentDistributor != null &&
        senderId != currentDistributor &&
        now - currentInstalledAt <= timing.tieWindowMs
    ) {
        val candidate = unwrapEntry(senderId, message, entry) ?: return true
        if (candidate.contentEquals(current.key)) return true
        if (senderId < currentDistributor!!) {
            if (current.expiresAt == null) current.expiresAt = now + timing.keyGraceMs
            keys.add(0, HeldKey(message.keyVersion, candidate, null))
            currentDistributor = senderId
            currentInstalledAt = now
            outputs.events.add(KeyReceived(message.keyVersion))
            recordKeyChange(KeyChangeReason.Received, message.keyVersion, outputs)
        } else {
            addPreviousKey(message.keyVersion, candidate, now)
        }
        return true
    }

    if (message.keyVersion <= currentVersion) return true
    val roomKey = unwrapEntry(senderId, message, entry) ?: return false

    if (current != null && current.expiresAt == null) current.expiresAt = now + timing.keyGraceMs
    keys.add(0, HeldKey(message.keyVersion, roomKey, null))
    currentDistributor = senderId
    currentInstalledAt = now
    helloNextAt = null
    noKeyReported = false
    refusedByServer = false
    outputs.events.add(KeyReceived(message.keyVersion))
    recordKeyChange(KeyChangeReason.Received, message.keyVersion, outputs)
    return true
}

internal fun KeyShareSession.unwrapEntry(
    senderId: String,
    message: KeyMessage,
    entry: KeyEntry,
): ByteArray? = KeyShareCrypto.unwrapRoomKey(
    wrapped = entry.wrapped,
    nonce = entry.nonce,
    keyVersion = message.keyVersion,
    partyCode = partyCode,
    distributorMemberId = senderId,
    recipientMemberId = memberId,
    recipientPrivateKey = ephemeral.privateKey,
    distributorPublicKey = message.distributorPublicKey,
)

internal fun KeyShareSession.addPreviousKey(version: Int, key: ByteArray, now: Long) {
    for (held in keys) {
        if (held.key.contentEquals(key)) {
            KeyShareCrypto.zeroize(key)
            return
        }
    }
    keys.add(HeldKey(version, key, now + timing.keyGraceMs))
}

internal fun KeyShareSession.requestRekey(now: Long) {
    if (!holdsKey() || pendingRekey != null || versionLimitReported) return
    val rateNotBefore = if (lastRekeyAt == null) now else maxOf(now, lastRekeyAt!! + timing.rekeyMinIntervalMs)
    val unknown = unknownMembers()
    var waitDeadline: Long? = null
    if (unknown.isNotEmpty()) {
        enqueueHelloRequest()
        waitDeadline = now + timing.rekeyUnknownWaitMs
    }
    pendingRekey = PendingRekey(now, rateNotBefore, waitDeadline)
}

internal fun KeyShareSession.unknownMembers(): List<String> =
    roster.keys.filter { it != memberId && !knownKeys.containsKey(it) }

internal fun KeyShareSession.processRekey(now: Long, outputs: Outputs) {
    val pending = pendingRekey ?: return
    if (!holdsKey() || limitTooLow) return
    val unknown = unknownMembers()
    var readyAt = pending.rateNotBefore
    if (unknown.isNotEmpty() && pending.waitDeadline != null) {
        readyAt = maxOf(readyAt, pending.waitDeadline!!)
    }
    if (now < readyAt) return
    executeRekey(now, outputs)
}

internal fun KeyShareSession.executeRekey(now: Long, outputs: Outputs) {
    val current = keys.firstOrNull()
    val version = if (current == null) 1 else maxOf(1, current.version) + 1
    pendingRekey = null
    if (version > MAX_KEY_VERSION) {
        if (!versionLimitReported) {
            versionLimitReported = true
            outputs.events.add(KeyVersionLimit)
        }
        return
    }
    val key = random.nextBytes(KeyShareCrypto.KEY_BYTES)
    require(key.size == KeyShareCrypto.KEY_BYTES) { "random returned a short key" }

    if (current != null) current.expiresAt = now + timing.keyGraceMs
    keys.add(0, HeldKey(version, key, null))
    currentDistributor = memberId
    currentInstalledAt = now
    lastRekeyAt = now
    pendingKeyBatch.clear()
    keyBatchDue = null

    val targets = mutableListOf<String>()
    for (id in roster.keys) {
        if (id == memberId) continue
        if (!knownKeys.containsKey(id)) continue
        if (policy != DistributionPolicy.Auto && !admitted.contains(id)) continue
        targets.add(id)
    }
    if (targets.isNotEmpty()) sendKeyForRecipients(targets, version, key)
    recordKeyChange(KeyChangeReason.Distributed, version, outputs)
}

internal fun KeyShareSession.sendKeyForRecipients(recipientIds: List<String>, version: Int, key: ByteArray) {
    data class EntrySpec(val id: String, val publicKey: ByteArray, val size: Int)

    val specs = mutableListOf<EntrySpec>()
    for (id in recipientIds) {
        if (id == memberId) continue
        val known = knownKeys[id] ?: continue
        specs.add(EntrySpec(id, known.publicKey, entryByteLength(id)))
    }
    if (specs.isEmpty()) return

    val budget = maxOf(1, maxFrameBytes - KEY_HEADER_BYTES)
    val groups = mutableListOf<MutableList<EntrySpec>>()
    var group = mutableListOf<EntrySpec>()
    var groupBytes = 0
    for (spec in specs) {
        if (group.isNotEmpty() && (groupBytes + spec.size > budget || group.size >= RATE_MAX_ENTRIES_PER_FRAME)) {
            groups.add(group)
            group = mutableListOf()
            groupBytes = 0
        }
        group.add(spec)
        groupBytes += spec.size
    }
    if (group.isNotEmpty()) groups.add(group)

    cancelLadders(version)
    for (groupSpec in groups) {
        val ephemeralPair = keyPairSource.create(random)
        val entries = groupSpec.map { spec ->
            val nonce = random.nextBytes(KeyShareCrypto.NONCE_BYTES)
            require(nonce.size == KeyShareCrypto.NONCE_BYTES) { "random returned a short nonce" }
            val wrapped = KeyShareCrypto.wrapRoomKey(
                roomKey = key,
                keyVersion = version,
                partyCode = partyCode,
                distributorMemberId = memberId,
                recipientMemberId = spec.id,
                distributorEphemeralPrivateKey = ephemeralPair.privateKey,
                recipientPublicKey = spec.publicKey,
                nonce = nonce,
            )
            if (isHost()) admitted.add(spec.id)
            KeyEntry(spec.id, nonce, wrapped)
        }
        val distributorPublicKey = ephemeralPair.publicKey.copyOf()
        ephemeralPair.zeroize()
        outbox.add(KeyMessage(version, distributorPublicKey, entries))
    }
}
