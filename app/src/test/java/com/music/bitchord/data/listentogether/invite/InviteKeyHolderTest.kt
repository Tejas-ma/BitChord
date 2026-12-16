/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.invite

import com.music.bitchord.data.listentogether.crypto.ChatVectorFixture
import com.music.bitchord.data.listentogether.crypto.RoomKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InviteKeyHolderTest {

    private val key = RoomKey.fromBase64Url(ChatVectorFixture.KEY)!!
    private val server = "https://party.example"

    @After
    fun tearDown() {
        InviteKeyHolder.clear()
    }

    @Test
    fun `put and take return the key`() {
        InviteKeyHolder.put("abc123", server, key, nowMs = 1_000)
        assertEquals(key, InviteKeyHolder.take("ABC123", server, nowMs = 2_000))
    }

    @Test
    fun `take removes the key`() {
        InviteKeyHolder.put("ABC123", null, key, nowMs = 1_000)
        assertEquals(key, InviteKeyHolder.take("ABC123", null, nowMs = 2_000))
        assertNull(InviteKeyHolder.take("ABC123", null, nowMs = 2_000))
    }

    @Test
    fun `expires after ten minutes`() {
        val ttl = 10 * 60 * 1000L
        InviteKeyHolder.put("ABC123", server, key, nowMs = 1_000)
        assertEquals(key, InviteKeyHolder.take("ABC123", server, nowMs = 1_000 + ttl))

        InviteKeyHolder.put("ABC123", server, key, nowMs = 1_000)
        assertNull(InviteKeyHolder.take("ABC123", server, nowMs = 1_000 + ttl + 1))
        assertNull(InviteKeyHolder.take("ABC123", server, nowMs = 2_000))
    }

    @Test
    fun `holds at most eight entries and evicts the oldest`() {
        val codes = (1..9).map { "PARTY$it" }
        codes.forEachIndexed { index, code ->
            InviteKeyHolder.put(code, server, key, nowMs = 1_000L + index)
        }
        assertNull(InviteKeyHolder.take(codes.first(), server, nowMs = 2_000))
        for (code in codes.drop(1)) {
            assertEquals(key, InviteKeyHolder.take(code, server, nowMs = 2_000))
        }
    }

    @Test
    fun `null serverBase matches any server`() {
        InviteKeyHolder.put("ABC123", server, key, nowMs = 1_000)
        assertEquals(key, InviteKeyHolder.take("ABC123", null, nowMs = 2_000))

        InviteKeyHolder.put("ABC123", server, key, nowMs = 1_000)
        assertNull(InviteKeyHolder.take("ABC123", "https://other.example", nowMs = 2_000))
    }

    @Test
    fun `code is trimmed and case insensitive`() {
        InviteKeyHolder.put("  abc123  ", server, key, nowMs = 1_000)
        assertEquals(key, InviteKeyHolder.take(" ABC123 ", server, nowMs = 2_000))
    }

    @Test
    fun `clear removes all entries`() {
        InviteKeyHolder.put("ABC123", server, key, nowMs = 1_000)
        InviteKeyHolder.clear()
        assertNull(InviteKeyHolder.take("ABC123", null, nowMs = 2_000))
    }
}
