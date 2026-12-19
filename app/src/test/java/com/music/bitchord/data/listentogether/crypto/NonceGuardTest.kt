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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NonceGuardTest {

    @Test
    fun `firstSeen is true the first time and false for a repeat`() {
        val guard = NonceGuard()
        assertTrue(guard.firstSeen("nonce-a"))
        assertFalse(guard.firstSeen("nonce-a"))
        assertTrue(guard.firstSeen("nonce-b"))
        assertFalse(guard.firstSeen("nonce-b"))
    }

    @Test
    fun `clear forgets every nonce`() {
        val guard = NonceGuard()
        assertTrue(guard.firstSeen("nonce-a"))
        guard.clear()
        assertTrue(guard.firstSeen("nonce-a"))
    }

    @Test
    fun `evicts the oldest nonce after 1000 entries`() {
        val guard = NonceGuard()
        for (index in 0 until 1000) {
            assertTrue("n$index", guard.firstSeen("n$index"))
        }
        assertFalse(guard.firstSeen("n0"))
        assertTrue(guard.firstSeen("n1000"))
        // n0 was the oldest and has been evicted, so it is accepted again.
        assertTrue(guard.firstSeen("n0"))
        assertFalse(guard.firstSeen("n1000"))
    }
}
