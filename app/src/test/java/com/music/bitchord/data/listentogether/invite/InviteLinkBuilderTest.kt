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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class InviteLinkBuilderTest {

    private val keyText = ChatVectorFixture.KEY
    private val key = RoomKey.fromBase64Url(keyText)!!
    private val base = "https://invites.example.test/invite"

    @Test
    fun `builds with server and key and round trips both links`() {
        val links = InviteLinkBuilder.build("ABC123", "https://party.example", key, base)
        assertEquals(
            "https://invites.example.test/invite/ABC123?server=https%3A%2F%2Fparty.example#k=$keyText",
            links.webLink,
        )
        assertEquals(
            "bitchord://party/ABC123?server=https%3A%2F%2Fparty.example&k=$keyText",
            links.appLink,
        )
        assertRoundTrip(links.webLink, "ABC123", key)
        assertRoundTrip(links.appLink, "ABC123", key)
    }

    @Test
    fun `builds with key and no server`() {
        val links = InviteLinkBuilder.build("ABC123", null, key, base)
        assertEquals("https://invites.example.test/invite/ABC123#k=$keyText", links.webLink)
        assertEquals("bitchord://party/ABC123?k=$keyText", links.appLink)
        assertRoundTrip(links.webLink, "ABC123", key)
        assertRoundTrip(links.appLink, "ABC123", key)
    }

    @Test
    fun `builds with server and no key`() {
        val links = InviteLinkBuilder.build("ABC123", "https://party.example", null, base)
        assertEquals("https://invites.example.test/invite/ABC123?server=https%3A%2F%2Fparty.example", links.webLink)
        assertEquals("bitchord://party/ABC123?server=https%3A%2F%2Fparty.example", links.appLink)
        assertRoundTrip(links.webLink, "ABC123", null)
        assertRoundTrip(links.appLink, "ABC123", null)
    }

    @Test
    fun `builds with no server and no key`() {
        val links = InviteLinkBuilder.build("ABC123", null, null, base)
        assertEquals("https://invites.example.test/invite/ABC123", links.webLink)
        assertEquals("bitchord://party/ABC123", links.appLink)
        assertRoundTrip(links.webLink, "ABC123", null)
        assertRoundTrip(links.appLink, "ABC123", null)
    }

    @Test
    fun `server address with special characters round trips`() {
        val server = "https://party.example:8443/a b/?x=1&y=2#frag+plus%"
        val links = InviteLinkBuilder.build("ABC123", server, key, base)
        assertRoundTrip(links.webLink, "ABC123", key)
        assertRoundTrip(links.appLink, "ABC123", key)

        val uri = URI(links.appLink)
        val serverParam = uri.rawQuery.split('&')
            .first { it.startsWith("server=") }
            .substringAfter("server=")
        assertEquals(server, URLDecoder.decode(serverParam, "UTF-8"))
    }

    @Test
    fun `public base is a parameter and no host is hard coded`() {
        val first = InviteLinkBuilder.build("ABC123", null, key, "https://a.example.test/invite")
        val second = InviteLinkBuilder.build("ABC123", null, key, "https://b.example.test/invite/")
        assertTrue(first.webLink.startsWith("https://a.example.test/invite/ABC123"))
        assertTrue(second.webLink.startsWith("https://b.example.test/invite/ABC123"))
        assertFalse(first.webLink.contains("bitchord.kushagrasingh.in"))
    }

    private fun assertRoundTrip(link: String, code: String, expectedKey: RoomKey?) {
        assertEquals(code, InviteKeyParser.parseCode(link))
        val result = InviteKeyParser.parse(link)
        if (expectedKey == null) {
            assertEquals(InviteKeyResult.Absent, result)
        } else {
            assertEquals(InviteKeyResult.Found(expectedKey), result)
        }
    }
}
