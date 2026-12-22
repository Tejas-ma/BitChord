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

import com.music.bitchord.data.listentogether.keyshare.DEFAULT_MAX_FRAME_BYTES

/**
 * The limits this device keeps, all below what the real servers allow.
 *
 * The Go server gives each member a token bucket of 5 frames with a refill of
 * 0.7 per second. The listen-hub gives 5 frames per 7000 ms and drops the rest.
 * This device sends 4 frames at once and refills 0.6 per second, so its own
 * count stays under both servers even when frames arrive in a burst.
 *
 * Chat frames and key-sharing frames spend the same budget.
 */
data class ChatOptions(
    /** Frames this device may send at once. Server limit is 5. */
    val sendBurst: Double = 4.0,

    /** Tokens added per second. Server limit is 0.7. */
    val sendRefillPerSecond: Double = 0.6,

    /** Key-sharing frames allowed in one window. Server limit is 5 per 7000 ms. */
    val keyShareMaxFrames: Int = 3,

    /** The key-sharing window. */
    val keyShareWindowMs: Long = 5_000L,

    /** Largest frame this device will build; bigger ones are split or refused. */
    val maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES,

    /** How many user messages may wait for the budget. */
    val maxQueuedChat: Int = 50,

    /** Beyond this wait a user message is refused with [SendResult.RateLimited]. */
    val queueMaxWaitMs: Long = 5_000L,
)
