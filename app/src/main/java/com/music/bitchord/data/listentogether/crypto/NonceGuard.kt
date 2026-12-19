/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.crypto

/**
 * Remembers the nonces of one session, so a replayed frame is dropped.
 *
 * Keeps the newest [capacity] nonces and forgets the oldest first. It stores
 * the nonce text only, never a key or a message.
 */
class NonceGuard(private val capacity: Int = DEFAULT_CAPACITY) {

    init {
        require(capacity > 0) { "the capacity must be positive" }
    }

    private val seen = LinkedHashSet<String>()

    /** True and records the nonce when it is new; false when it was already seen. */
    fun firstSeen(nonce: String): Boolean {
        if (!seen.add(nonce)) return false
        if (seen.size > capacity) {
            val oldest = seen.iterator()
            oldest.next()
            oldest.remove()
        }
        return true
    }

    fun clear() {
        seen.clear()
    }

    companion object {
        const val DEFAULT_CAPACITY: Int = 1000
    }
}
