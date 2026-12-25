/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatNotificationPresenterTest {

    private val code = "ABC123"

    private fun state(count: Int, entries: List<ChatNotificationEntry>) =
        ChatNotificationState(partyCode = code, unreadCount = count, entries = entries)

    private fun entry(name: String = "Alex", text: String? = "hello") =
        ChatNotificationEntry(senderDisplayName = name, text = text, receivedAtMs = 5L)

    @Test
    fun `text is hidden by default and the line says who wrote`() {
        val content = ChatNotificationPresenter.content(state(1, listOf(entry())))

        assertEquals(listOf("Alex sent a message"), content.lines)
        assertEquals("1 new message", content.countText)
        assertEquals(code, content.tapTargetPartyCode)
        assertTrue(content.privateVersion)
    }

    @Test
    fun `showText puts the message text in the line`() {
        val content = ChatNotificationPresenter.content(
            state(1, listOf(entry(text = "hello"))),
            ChatNotificationDisplay(showText = true),
        )

        assertEquals(listOf("Alex: hello"), content.lines)
    }

    @Test
    fun `showText off hides text that was captured earlier`() {
        val content = ChatNotificationPresenter.content(
            state(1, listOf(entry(text = "hello"))),
            ChatNotificationDisplay(showText = false),
        )

        assertEquals(listOf("Alex sent a message"), content.lines)
    }

    @Test
    fun `an unreadable message reads as sent a message even with showText`() {
        val content = ChatNotificationPresenter.content(
            state(1, listOf(entry(text = null))),
            ChatNotificationDisplay(showText = true),
        )

        assertEquals(listOf("Alex sent a message"), content.lines)
    }

    @Test
    fun `the lock-screen version never carries a text or a name`() {
        val content = ChatNotificationPresenter.content(
            state(1, listOf(entry(text = "hello"))),
            ChatNotificationDisplay(showText = true),
        )

        assertEquals("New message", content.lockScreenText)
        assertFalse(content.lockScreenText.contains("hello"))
        assertFalse(content.lockScreenText.contains("Alex"))
        assertTrue(content.privateVersion)
    }

    @Test
    fun `the count text follows the unread count`() {
        val many = ChatNotificationPresenter.content(state(4, listOf(entry())))
        assertEquals("4 new messages", many.countText)

        val one = ChatNotificationPresenter.content(state(1, listOf(entry())))
        assertEquals("1 new message", one.countText)
    }

    @Test
    fun `at most five lines are shown, from the newest end`() {
        val entries = (1..7).map { i -> entry(name = "S$i") }
        val content = ChatNotificationPresenter.content(state(7, entries))

        assertEquals(ChatNotificationPresenter.MAX_LINES, content.lines.size)
        assertEquals("S7 sent a message", content.lines.last())
    }

    @Test
    fun `a sender with no name is called someone`() {
        val content = ChatNotificationPresenter.content(state(1, listOf(entry(name = ""))))

        assertEquals(listOf("Someone sent a message"), content.lines)
    }

    @Test
    fun `the content prints no message text`() {
        val content = ChatNotificationPresenter.content(
            state(1, listOf(entry(text = "secret words"))),
            ChatNotificationDisplay(showText = true),
        )

        assertFalse(content.toString().contains("secret words"))
    }
}
