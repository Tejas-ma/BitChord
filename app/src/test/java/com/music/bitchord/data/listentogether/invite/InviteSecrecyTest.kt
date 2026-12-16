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
import org.junit.Assert.assertFalse
import org.junit.Test

class InviteSecrecyTest {

    private val keyText = ChatVectorFixture.KEY
    private val key = RoomKey.fromBase64Url(keyText)!!

    private fun assertNoKeyMaterial(shown: String) {
        assertFalse(shown.contains(keyText))
        assertFalse(shown.contains(keyText.take(8)))
    }

    @Test
    fun `result toString prints no key material`() {
        assertNoKeyMaterial(InviteKeyResult.Absent.toString())
        assertNoKeyMaterial(InviteKeyResult.Invalid(InviteKeyResult.Invalid.Reason.BadKey).toString())
        assertNoKeyMaterial(InviteKeyResult.Invalid(InviteKeyResult.Invalid.Reason.Conflict).toString())
        assertNoKeyMaterial(InviteKeyResult.Found(key).toString())
    }

    @Test
    fun `room key toString prints no key material`() {
        assertNoKeyMaterial(key.toString())
    }

    @Test
    fun `invite links toString prints no link and no key`() {
        val links = InviteLinkBuilder.build(
            code = "ABC123",
            serverBase = "https://party.example",
            key = key,
            publicInviteBase = "https://invites.example.test/invite",
        )
        val shown = links.toString()
        assertNoKeyMaterial(shown)
        assertFalse(shown.contains(links.webLink))
        assertFalse(shown.contains(links.appLink))
        assertFalse(shown.contains("ABC123"))
    }

    @Test
    fun `bad input raises no exception with link text`() {
        val badInputs = listOf(
            "bitchord://party/ABC123?k=$key!",
            "https://x.example/invite/ABC123?k=$key",
            "bitchord://party/ABC123?k=$key&k=other",
            "https://x.example/invite/ABC123#k=$key=",
            "bitchord://party/$key",
            "\u0000$key",
        )
        for (input in badInputs) {
            try {
                val result = InviteKeyParser.parse(input)
                assertNoKeyMaterial(result.toString())
            } catch (error: Throwable) {
                val message = error.message.orEmpty()
                assertNoKeyMaterial(message)
                assertFalse(message.contains(input))
            }
        }
    }
}
