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

import com.music.bitchord.data.listentogether.JamInviteLink
import com.music.bitchord.data.listentogether.chat.ChatInbox
import com.music.bitchord.data.listentogether.crypto.ChatVectorFixture
import com.music.bitchord.data.listentogether.crypto.RoomKey
import com.music.bitchord.data.listentogether.keys.InMemoryRoomKeyStorage
import com.music.bitchord.data.listentogether.keys.RoomKeyManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class ActiveInviteLinksTest {

    private val code = "abc123"
    private val server = "https://party.example"
    private val keyText = ChatVectorFixture.KEY
    private val key = RoomKey.fromBase64Url(keyText)!!
    private val now = 1_000L

    @Before
    fun setUp() = InviteKeyHolder.clear()

    @After
    fun tearDown() = InviteKeyHolder.clear()

    @Test
    fun `without a key the web link matches JamInviteLink url`() {
        val defaultLinks = JamInviteLink.links(code, null, null)
        assertEquals(JamInviteLink.url(code, null), defaultLinks.webLink)
        assertEquals("https://bitchord.kushagrasingh.in/invite/ABC123", defaultLinks.webLink)
        assertEquals(JamInviteLink.schemeUrl(code, null), defaultLinks.appLink)
        assertEquals("bitchord://party/ABC123", defaultLinks.appLink)

        val customLinks = JamInviteLink.links(code, server, null)
        assertEquals(JamInviteLink.url(code, server), customLinks.webLink)
        assertEquals("https://party.example/invite/ABC123", customLinks.webLink)
        assertEquals(JamInviteLink.schemeUrl(code, server), customLinks.appLink)
        assertEquals(
            "bitchord://party/ABC123?server=https%3A%2F%2Fparty.example",
            customLinks.appLink,
        )
    }

    @Test
    fun `with a key the web link adds k fragment and the app link adds k parameter`() {
        val withServer = JamInviteLink.links(code, server, key)
        assertEquals(
            "https://party.example/invite/ABC123#k=$keyText",
            withServer.webLink,
        )
        assertEquals(
            "bitchord://party/ABC123?server=https%3A%2F%2Fparty.example&k=$keyText",
            withServer.appLink,
        )

        val noServer = JamInviteLink.links(code, null, key)
        assertEquals(
            "https://bitchord.kushagrasingh.in/invite/ABC123#k=$keyText",
            noServer.webLink,
        )
        assertEquals(
            "bitchord://party/ABC123?k=$keyText",
            noServer.appLink,
        )
    }

    @Test
    fun `links round trip through InviteKeyParser`() {
        for (customServer in listOf(null, server)) {
            val links = JamInviteLink.links(code, customServer, key)
            assertEquals("ABC123", InviteKeyParser.parseCode(links.webLink))
            assertEquals("ABC123", InviteKeyParser.parseCode(links.appLink))
            assertEquals(InviteKeyResult.Found(key), InviteKeyParser.parse(links.webLink))
            assertEquals(InviteKeyResult.Found(key), InviteKeyParser.parse(links.appLink))
        }
        val plain = JamInviteLink.links(code, server, null)
        assertEquals(InviteKeyResult.Absent, InviteKeyParser.parse(plain.webLink))
        assertEquals(InviteKeyResult.Absent, InviteKeyParser.parse(plain.appLink))
    }

    @Test
    fun `toString never prints the key or the links`() {
        val links = JamInviteLink.links(code, server, key)
        val shown = links.toString()
        assertFalse(shown.contains(keyText))
        assertFalse(shown.contains(keyText.take(8)))
        assertFalse(shown.contains(links.webLink))
        assertFalse(shown.contains(links.appLink))
    }

    @Test
    fun `ChatInbox keyFor returns the held key only for the active party`() {
        val box = ChatInbox(
            clock = { now },
            keyManager = RoomKeyManager(
                storage = InMemoryRoomKeyStorage(),
                holder = InviteKeyHolder,
                nowMs = { now },
                random = { key },
                publicInviteBase = { "https://invites.example/invite" },
            ),
        )
        assertNull(box.keyFor("ABC123"))
        box.onWelcome(setOf("chat", "chat-e2ee"), "ABC123", server, "m-self")
        assertNull(box.keyFor("ABC123"))
        box.submitKeyText(key.toBase64Url())
        assertEquals(key, box.keyFor("ABC123"))
        assertNull(box.keyFor("XYZ789"))
    }
}
