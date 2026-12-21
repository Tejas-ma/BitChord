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

import java.security.SecureRandom

/** Production randomness for the session. */
object SecureRandomSource : RandomSource {
    private val source = SecureRandom()

    override fun nextBytes(count: Int): ByteArray = ByteArray(count).also { source.nextBytes(it) }
}

/** A copy of the current room key bytes, or null when no key is held. */
fun KeyShareSession.currentRoomKeyBytes(): ByteArray? =
    if (keys.isEmpty()) null else keys[0].key.copyOf()

/**
 * Loads a key that did not arrive through the handshake: one from an invite
 * link, or one the owner pasted. Does nothing when a key is already held.
 */
fun KeyShareSession.adoptKey(bytes: ByteArray, version: Int = 0) {
    if (keys.isNotEmpty()) return
    keys.add(HeldKey(version.coerceIn(0, MAX_KEY_VERSION), bytes.copyOf(), null))
}

/** Replaces the held key, for a manual paste or a link that arrives later. */
fun KeyShareSession.replaceKey(bytes: ByteArray, version: Int = 0) {
    for (held in keys) KeyShareCrypto.zeroize(held.key)
    keys.clear()
    keys.add(HeldKey(version.coerceIn(0, MAX_KEY_VERSION), bytes.copyOf(), null))
}

/** Drops one queued chat frame the caller gave up on. */
fun KeyShareSession.dropChat(request: ChatFrameRequest) {
    pendingChat.remove(request)
}

/** True once the key version ladder is exhausted. */
fun KeyShareSession.versionLimitReached(): Boolean = versionLimitReported

/** The earliest instant any timer is due, or null when none is pending. */
fun KeyShareSession.nextWakeAtMs(): Long? {
    if (stopped) return null
    val due = mutableListOf<Long>()
    helloNextAt?.let { due.add(it) }
    pendingHelloAt?.let { due.add(it) }
    keyBatchDue?.let { due.add(it) }
    pendingRekey?.let { pending ->
        var at = pending.rateNotBefore
        val deadline = pending.waitDeadline
        if (deadline != null) at = maxOf(at, deadline)
        due.add(at)
    }
    for (entry in ladders) due.add(entry.fireAt)
    for (pending in pendingAsk.values) due.add(pending.expiresAt)
    return due.minOrNull()
}
