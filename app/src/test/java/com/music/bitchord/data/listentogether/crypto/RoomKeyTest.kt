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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomKeyTest {

    @Test
    fun `generate gives 32 bytes and a fresh key each time`() {
        val keys = (1..16).map { RoomKey.generate() }
        for (key in keys) {
            val decoded = Base64Url.decode(key.toBase64Url())
            assertNotNull(decoded)
            assertEquals(RoomKey.SIZE, decoded!!.size)
            assertEquals(32, decoded.size)
            assertFalse(key.toBase64Url().contains('='))
        }
        assertEquals(keys.size, keys.toSet().size)
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun `equals and hashCode are by content`() {
        val text = ChatVectorFixture.KEY
        val first = RoomKey.fromBase64Url(text)
        val second = RoomKey.fromBase64Url(text)
        assertNotNull(first)
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertNotEquals(first, RoomKey.generate())
    }

    @Test
    fun `fromBase64Url accepts 32 bytes and rejects 31 or 33`() {
        assertNotNull(RoomKey.fromBase64Url(ChatVectorFixture.KEY))
        assertNull(RoomKey.fromBase64Url(Base64Url.encode(ByteArray(31))))
        assertNull(RoomKey.fromBase64Url(Base64Url.encode(ByteArray(33))))
        assertNull(RoomKey.fromBase64Url(""))
        assertNull(RoomKey.fromBase64Url("${ChatVectorFixture.KEY}="))
        assertNull(RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32)) + "AA"))
        assertNull(RoomKey.fromBase64Url("+".repeat(43)))
    }

    @Test
    fun `toString prints no key material`() {
        val key = RoomKey.fromBase64Url(ChatVectorFixture.KEY)!!
        val shown = key.toString()
        assertNotNull(key)
        assertTrue(!shown.contains(ChatVectorFixture.KEY))
        assertTrue(!shown.contains(ChatVectorFixture.KEY.take(8)))
        assertTrue(!shown.contains(key.toBase64Url()))
        assertEquals("RoomKey(redacted)", shown)
    }
}
