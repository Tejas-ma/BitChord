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

class FakeClock(start: Long = 1_000_000L) {
    private var value = start
    fun now(): Long = value
    fun advance(ms: Long) {
        value += ms
    }
}

/** Deterministic bytes for every injected randomness call. */
class CountingRandom(seed: Int = 1) : RandomSource {
    private var state = seed.toLong()
    override fun nextBytes(count: Int): ByteArray {
        val out = ByteArray(count)
        for (index in out.indices) {
            state = (state * 6364136223846793005L + 1442695040888963407L)
            out[index] = (state ushr 33).toByte()
        }
        return out
    }
}

/** Unique base64url carrier nonces that always start with the magic. */
class NonceCounter {
    private var value = 0
    fun next(): String {
        val tail = ByteArray(8)
        var remaining = value++
        for (index in 7 downTo 0) {
            tail[index] = (remaining and 0xff).toByte()
            remaining = remaining ushr 8
        }
        return Base64Url.encode(KeyShareCrypto.KEY_SHARE_MAGIC + tail)
    }
}

fun hexToBytes(text: String): ByteArray =
    ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

/**
 * In-process broadcast relay with a work queue. It can drop and reorder
 * frames, like the real hub can.
 */
class Relay(
    val sessions: MutableMap<String, KeyShareSession>,
    private val lossEvery: Int = 0,
    private val reorder: Boolean = false,
) {
    private data class Pending(val from: String, val nonce: String, val ct: String)

    private val queue = ArrayDeque<Pending>()
    private var counter = 0

    fun publish(from: String, outputs: Outputs) {
        for (frame in outputs.frames) queue.addLast(Pending(from, frame.nonce, frame.ct))
    }

    fun drain(maxSteps: Int = 20_000): List<Pair<String, Outputs>> {
        val all = mutableListOf<Pair<String, Outputs>>()
        var steps = 0
        while (queue.isNotEmpty() && steps++ < maxSteps) {
            if (reorder && queue.size >= 2) {
                val first = queue.removeFirst()
                val second = queue.removeFirst()
                queue.addFirst(first)
                queue.addFirst(second)
            }
            val frame = queue.removeFirst()
            if (lossEvery > 0 && counter++ % lossEvery == 0) continue
            for ((id, session) in sessions) {
                if (id == frame.from) continue
                val result = session.receiveFrame(frame.from, frame.nonce, frame.ct)
                publish(id, result.outputs)
                all.add(id to result.outputs)
            }
        }
        return all
    }
}

fun newSession(
    memberId: String,
    clock: FakeClock,
    seed: Int,
    policy: DistributionPolicy = DistributionPolicy.Auto,
    initialKey: ByteArray? = null,
    initialKeyVersion: Int = 0,
    createKey: Boolean = false,
    timing: KeyShareTiming = DEFAULT_TIMING,
    maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES,
): KeyShareSession = KeyShareSession(
    KeyShareOptions(
        partyCode = "ABC123",
        memberId = memberId,
        nowMs = clock::now,
        random = CountingRandom(seed),
        policy = policy,
        initialKey = initialKey,
        initialKeyVersion = initialKeyVersion,
        createKey = createKey,
        timing = timing,
        maxFrameBytes = maxFrameBytes,
    ),
)
