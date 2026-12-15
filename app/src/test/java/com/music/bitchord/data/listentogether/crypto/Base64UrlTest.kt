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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class Base64UrlTest {

    @Test
    fun `round trips every length from 0 to 40`() {
        for (size in 0..40) {
            val bytes = ByteArray(size) { ((it * 7 + 3) and 0xff).toByte() }
            val text = Base64Url.encode(bytes)
            assertFalse("padding in $text", text.contains('='))
            assertFalse("not url-safe: $text", text.contains('+') || text.contains('/'))
            val decoded = Base64Url.decode(text)
            assertNotNull("round trip of $size bytes", decoded)
            assertArrayEquals(bytes, decoded)
        }
    }

    @Test
    fun `uses the url-safe alphabet`() {
        val bytes = byteArrayOf(0xfb.toByte(), 0xff.toByte(), 0xbf.toByte())
        assertEquals("-_-_", Base64Url.encode(bytes))
        assertArrayEquals(bytes, Base64Url.decode("-_-_"))
    }

    @Test
    fun `empty input round trips`() {
        assertEquals("", Base64Url.encode(ByteArray(0)))
        val decoded = Base64Url.decode("")
        assertNotNull(decoded)
        assertArrayEquals(ByteArray(0), decoded)
    }

    @Test
    fun `rejects padding`() {
        assertNull(Base64Url.decode("AA=="))
        assertNull(Base64Url.decode("AA="))
        assertNull(Base64Url.decode("="))
        assertNull(Base64Url.decode("A==="))
    }

    @Test
    fun `rejects characters outside the alphabet`() {
        assertNull(Base64Url.decode("AA+A"))
        assertNull(Base64Url.decode("AA/A"))
        assertNull(Base64Url.decode("AA A"))
        assertNull(Base64Url.decode("AA.A"))
        assertNull(Base64Url.decode("AAé"))
        assertNull(Base64Url.decode("AA\n"))
        assertNull(Base64Url.decode("\u0000"))
    }

    @Test
    fun `rejects a length that is 1 mod 4`() {
        assertNull(Base64Url.decode("A"))
        assertNull(Base64Url.decode("AAAAA"))
        assertNull(Base64Url.decode("AAAAAAAAA"))
        // Seven characters encode five bytes and are canonical.
        val five = Base64Url.decode("AAAAAAA")
        assertNotNull(five)
        assertEquals(5, five!!.size)
    }

    @Test
    fun `rejects non-canonical trailing bits`() {
        // Two characters carry four spare bits; three carry two.
        assertArrayEquals(byteArrayOf(0), Base64Url.decode("AA"))
        assertNull(Base64Url.decode("AB"))
        assertArrayEquals(byteArrayOf(0, 0), Base64Url.decode("AAA"))
        assertNull(Base64Url.decode("AAB"))
    }
}
