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

fun KeyShareSession.start(members: List<RosterMember>): Outputs {
    val outputs = Outputs()
    if (stopped || started) return outputs
    started = true
    installRoster(members)
    val now = nowMs()

    if (keys.isEmpty() && createKeyOnStart) {
        val key = random.nextBytes(KeyShareCrypto.KEY_BYTES)
        require(key.size == KeyShareCrypto.KEY_BYTES) { "random returned a short key" }
        keys.add(HeldKey(1, key, null))
        currentDistributor = memberId
        currentInstalledAt = now
        recordKeyChange(KeyChangeReason.Created, 1, outputs)
    } else if (keys.isNotEmpty() && keys[0].version >= 1) {
        recordKeyChange(KeyChangeReason.Initial, keys[0].version, outputs)
    }

    enqueueHello()
    if (keys.isEmpty()) {
        outputs.events.add(KeyNeeded)
        helloStep = 0
        helloNextAt = now + timing.helloRetryDelaysMs[0]
        noKeyReported = false
    }
    flush(now, outputs)
    return outputs
}

fun KeyShareSession.updateRoster(members: List<RosterMember>): Outputs {
    val outputs = Outputs()
    if (stopped) return outputs
    val now = nowMs()
    val previousIds = roster.keys.toSet()
    val previousHost = hostId
    installRoster(members)
    val nextIds = roster.keys.toSet()

    val removed = previousIds.filter { !nextIds.contains(it) }
    for (id in removed) {
        knownKeys.remove(id)
        pendingKeyBatch.remove(id)
        admitted.remove(id)
        refusedSentAt.remove(id)
        pendingAsk.remove(id)
        ladders.removeAll { it.targetId == id }
    }

    val newHost = hostId
    val hostChanged = previousHost != null && newHost != null && previousHost != newHost
    if (hostChanged && newHost != null) {
        ladders.removeAll { it.kind == LadderKind.Migration }
        if (newHost == memberId) {
            enqueueHelloRequest()
            if (holdsKey()) requestRekey(now)
        } else if (holdsKey()) {
            scheduleLadder(LadderKind.Migration, newHost, now)
        }
    }

    val removedOther = removed.any { it != memberId }
    if (removedOther && isHost() && holdsKey()) requestRekey(now)

    flush(now, outputs)
    return outputs
}

/** One timer tick: process due timers, then flush the shared outgoing budget. */
fun KeyShareSession.tick(): Outputs {
    val outputs = Outputs()
    if (stopped) return outputs
    val now = nowMs()

    pruneKeys(now)

    if (keys.isEmpty() && !refusedByServer && helloNextAt != null && now >= helloNextAt!!) {
        enqueueHello()
        helloStep += 1
        if (helloStep >= timing.helloRetryDelaysMs.size) {
            helloNextAt = null
            if (!noKeyReported) {
                noKeyReported = true
                outputs.events.add(NoKey)
            }
        } else {
            helloNextAt = now + timing.helloRetryDelaysMs[helloStep]
        }
    }

    if (pendingHelloAt != null && now >= pendingHelloAt!!) {
        pendingHelloAt = null
        enqueueHello()
    }

    for ((id, pending) in pendingAsk.toList()) {
        if (now >= pending.expiresAt) {
            pendingAsk.remove(id)
            knownKeys.remove(id)
            sendRefuse(id, REFUSE_DECLINED, now, outputs)
        }
    }

    if (isHost() && holdsKey() && !limitTooLow && keyBatchDue != null && now >= keyBatchDue!!) {
        val targets = mutableListOf<String>()
        for (id in pendingKeyBatch) {
            if (id == memberId || !roster.containsKey(id)) continue
            if (!knownKeys.containsKey(id)) continue
            targets.add(id)
        }
        pendingKeyBatch.clear()
        keyBatchDue = null
        if (targets.isNotEmpty()) {
            val current = keys[0]
            sendKeyForRecipients(targets, if (current.version < 1) 1 else current.version, current.key)
        }
    }

    for (entry in ladders.toList()) {
        if (now < entry.fireAt) continue
        ladders.remove(entry)
        if (limitTooLow || !holdsKey()) continue
        if (entry.kind == LadderKind.Serve) {
            if (!roster.containsKey(entry.targetId) || entry.targetId == memberId) continue
            if (!knownKeys.containsKey(entry.targetId)) continue
            if (isHost() && policy != DistributionPolicy.Auto && !admitted.contains(entry.targetId)) continue
            val current = keys[0]
            sendKeyForRecipients(listOf(entry.targetId), current.version, current.key)
        } else {
            if (entry.targetId != hostId || isHost() || !holdsKey()) continue
            requestRekey(now)
        }
    }

    processRekey(now, outputs)

    if (lastRateErrorAt != null && now - lastRateErrorAt!! >= timing.rateBackoffResetMs) {
        backoffMs = timing.rateBackoffInitialMs
        lastRateErrorAt = null
    }

    flush(now, outputs)
    return outputs
}

/** A chat frame from one member. True means it was consumed as key sharing. */
fun KeyShareSession.receiveFrame(fromMemberId: String, nonceText: String, ctText: String): ReceiveResult {
    val outputs = Outputs()
    if (stopped) return ReceiveResult(false, outputs)
    val now = nowMs()

    val parsed = parseCarrier(nonceText, ctText) ?: return ReceiveResult(false, outputs)

    val replayKey = "$fromMemberId|$nonceText"
    if (seenKeyShareNonces.contains(replayKey)) return ReceiveResult(true, outputs)
    seenKeyShareNonces.add(replayKey)

    if (fromMemberId == memberId) return ReceiveResult(true, outputs)
    if (!roster.containsKey(fromMemberId)) return ReceiveResult(true, outputs)

    var handled = true
    when (val message = parsed.message) {
        is HelloMessage -> handled = handleHello(fromMemberId, message, now, outputs)
        is HelloRequestMessage -> handleHelloRequest(fromMemberId, now)
        is RefuseMessage -> handleRefuse(message.reason, outputs)
        is KeyMessage -> handled = handleKey(fromMemberId, message, now, outputs)
    }
    flush(now, outputs)
    return ReceiveResult(handled, outputs)
}

/** A server error frame for this member: "chat_rate_limited" or "chat_too_long". */
fun KeyShareSession.onServerError(error: String): Outputs {
    val outputs = Outputs()
    if (stopped) return outputs
    val now = nowMs()
    if (error == "chat_rate_limited") {
        refillTokens(now)
        tokens = 0.0
        lastAttempt?.let {
            outbox.add(0, it)
            lastAttempt = null
        }
        backoffMs = minOf(backoffMs * 2, timing.rateBackoffMaxMs)
        backoffUntil = now + backoffMs
        lastRateErrorAt = now
    } else if (error == "chat_too_long") {
        val last = lastAttempt
        lastAttempt = null
        if (last is HelloMessage) {
            limitTooLow = true
            outbox.clear()
            pendingKeyBatch.clear()
            keyBatchDue = null
            pendingAsk.clear()
            ladders.clear()
            helloNextAt = null
            pendingHelloAt = null
            outputs.events.add(ServerLimitTooLow)
        } else if (last is KeyMessage) {
            if (last.entries.size > 1) {
                val mid = (last.entries.size + 1) / 2
                val first = last.copy(entries = last.entries.subList(0, mid))
                val second = last.copy(entries = last.entries.subList(mid, last.entries.size))
                outbox.add(0, second)
                outbox.add(0, first)
            } else {
                outputs.events.add(KeyTooLong(last.entries[0].recipientMemberId))
            }
        }
    }
    flush(now, outputs)
    return outputs
}

/** ASK mode: allow a pending member. All allowed members share one KEY batch. */
fun KeyShareSession.allow(memberId: String): Outputs {
    val outputs = Outputs()
    if (stopped) return outputs
    val now = nowMs()
    if (!pendingAsk.containsKey(memberId)) return outputs
    pendingAsk.remove(memberId)
    if (!roster.containsKey(memberId) || memberId == this.memberId) return outputs
    pendingKeyBatch.add(memberId)
    if (keyBatchDue == null) keyBatchDue = now + timing.helloBatchMs
    flush(now, outputs)
    return outputs
}

/** ASK mode: deny a pending member with REFUSE reason 2 (once per cooldown). */
fun KeyShareSession.deny(memberId: String): Outputs {
    val outputs = Outputs()
    if (stopped) return outputs
    val now = nowMs()
    if (!pendingAsk.containsKey(memberId)) return outputs
    pendingAsk.remove(memberId)
    knownKeys.remove(memberId)
    sendRefuse(memberId, REFUSE_DECLINED, now, outputs)
    flush(now, outputs)
    return outputs
}
