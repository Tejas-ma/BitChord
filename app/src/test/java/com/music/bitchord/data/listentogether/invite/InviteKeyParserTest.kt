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

import com.music.bitchord.data.listentogether.crypto.Base64Url
import com.music.bitchord.data.listentogether.crypto.ChatVectorFixture
import com.music.bitchord.data.listentogether.crypto.RoomKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteKeyParserTest {

    private val key = ChatVectorFixture.KEY
    private val roomKey = RoomKey.fromBase64Url(key)!!

    private fun assertFound(link: String, expected: RoomKey = roomKey) {
        val result = InviteKeyParser.parse(link)
        assertTrue("expected Found but was $result", result is InviteKeyResult.Found)
        assertEquals(expected, (result as InviteKeyResult.Found).key)
    }

    private fun assertInvalid(link: String, reason: InviteKeyResult.Invalid.Reason) {
        val result = InviteKeyParser.parse(link)
        assertEquals(InviteKeyResult.Invalid(reason), result)
    }

    @Test
    fun `reads key from bitchord query`() {
        assertFound("bitchord://party/ABC123?server=https%3A%2F%2Fs.example&k=$key")
        assertEquals("ABC123", InviteKeyParser.parseCode("bitchord://party/ABC123?k=$key"))
    }

    @Test
    fun `reads key from bitchord fragment`() {
        assertFound("bitchord://party/abc123#k=$key")
        assertEquals("ABC123", InviteKeyParser.parseCode("bitchord://party/abc123#k=$key"))
    }

    @Test
    fun `reads key from https fragment`() {
        assertFound("https://any.example.test/invite/ABC123?server=https%3A%2F%2Fs.example#k=$key")
        assertEquals("ABC123", InviteKeyParser.parseCode("https://other.example/invite/abc123#k=$key"))
    }

    @Test
    fun `https key only in query is rejected as KeyInQuery`() {
        assertInvalid(
            "https://any.example.test/invite/ABC123?k=$key",
            InviteKeyResult.Invalid.Reason.KeyInQuery,
        )
    }

    @Test
    fun `https query key is ignored when a fragment key exists`() {
        val other = RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32) { 7 }))!!
        assertFound(
            "https://any.example.test/invite/ABC123?k=${other.toBase64Url()}#k=$key",
            roomKey,
        )
    }

    @Test
    fun `no key is Absent`() {
        assertEquals(InviteKeyResult.Absent, InviteKeyParser.parse("bitchord://party/ABC123"))
        assertEquals(
            InviteKeyResult.Absent,
            InviteKeyParser.parse("https://any.example.test/invite/ABC123?server=x"),
        )
    }

    @Test
    fun `empty key is BadKey`() {
        assertInvalid("bitchord://party/ABC123?k=", InviteKeyResult.Invalid.Reason.BadKey)
        assertInvalid("bitchord://party/ABC123#k=", InviteKeyResult.Invalid.Reason.BadKey)
        assertInvalid("https://any.example.test/invite/ABC123#k=", InviteKeyResult.Invalid.Reason.BadKey)
    }

    @Test
    fun `31 byte and 33 byte keys are BadKey`() {
        assertInvalid(
            "bitchord://party/ABC123?k=${Base64Url.encode(ByteArray(31))}",
            InviteKeyResult.Invalid.Reason.BadKey,
        )
        assertInvalid(
            "bitchord://party/ABC123?k=${Base64Url.encode(ByteArray(33))}",
            InviteKeyResult.Invalid.Reason.BadKey,
        )
    }

    @Test
    fun `characters outside the alphabet and padding are BadKey`() {
        assertInvalid("bitchord://party/ABC123?k=${"+".repeat(43)}", InviteKeyResult.Invalid.Reason.BadKey)
        assertInvalid("bitchord://party/ABC123?k=${"/".repeat(43)}", InviteKeyResult.Invalid.Reason.BadKey)
        assertInvalid("bitchord://party/ABC123?k=$key=", InviteKeyResult.Invalid.Reason.BadKey)
        assertInvalid("bitchord://party/ABC123?k=${key.dropLast(1)}!", InviteKeyResult.Invalid.Reason.BadKey)
    }

    @Test
    fun `conflicting keys are Conflict and equal duplicates are Found`() {
        val other = Base64Url.encode(ByteArray(32) { 9 })
        assertInvalid(
            "bitchord://party/ABC123?k=$key&k=$other",
            InviteKeyResult.Invalid.Reason.Conflict,
        )
        assertInvalid(
            "bitchord://party/ABC123?k=$other#k=$key",
            InviteKeyResult.Invalid.Reason.Conflict,
        )
        assertInvalid(
            "https://any.example.test/invite/ABC123#k=$key&k=$other",
            InviteKeyResult.Invalid.Reason.Conflict,
        )
        assertFound("bitchord://party/ABC123?k=$key&k=$key")
    }

    @Test
    fun `code is case insensitive`() {
        assertEquals("A1B2C3", InviteKeyParser.parseCode("bitchord://party/a1b2c3"))
        assertEquals("A1B2C3", InviteKeyParser.parseCode("bitchord://party/A1B2C3"))
        assertEquals("A1B2C3", InviteKeyParser.parseCode("https://x.example/invite/a1B2c3"))
    }

    @Test
    fun `other shapes are Absent and never throw`() {
        val bad = listOf(
            "",
            "   ",
            "not a url",
            "http://any.example.test/invite/ABC123#k=$key",
            "https://any.example.test/invite/ABC123/",
            "https://any.example.test/invite/TOO-LONG#k=$key",
            "https://any.example.test/other/ABC123#k=$key",
            "bitchord://other/ABC123?k=$key",
            "bitchord://party/ABC123/extra?k=$key",
            "bitchord://party/short?k=$key",
            "bitchord://party/ABC123?k=$key " + "A".repeat(200_000),
            "%%%://%%%",
        )
        for (link in bad) {
            val result = InviteKeyParser.parse(link)
            assertTrue(result is InviteKeyResult.Absent || result is InviteKeyResult.Invalid)
            assertNull(InviteKeyParser.parseCode(link))
        }
    }

    @Test
    fun `a long malformed link does not throw`() {
        val long = "https://x.example/invite/ABC123#" + "k=" + "A".repeat(100_000)
        val result = InviteKeyParser.parse(long)
        assertEquals(InviteKeyResult.Invalid(InviteKeyResult.Invalid.Reason.BadKey), result)
    }
}
