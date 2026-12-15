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
import org.junit.Test

class ChatTextCleanerTest {

    @Test
    fun `trims leading and trailing whitespace`() {
        assertEquals("hi", ChatTextCleaner.clean("  hi \n"))
        assertEquals("hello there", ChatTextCleaner.clean("\t hello there \t"))
    }

    @Test
    fun `removes control characters but keeps newline`() {
        assertEquals("abcdef", ChatTextCleaner.clean("a\u0000b\u0007c\u001Fd\u007Fe\u009Ff"))
        assertEquals("ab", ChatTextCleaner.clean("a\rb"))
        assertEquals("line1\nline2", ChatTextCleaner.clean("line1\nline2"))
        assertEquals("a\n\nb", ChatTextCleaner.clean("a\n\nb"))
    }

    @Test
    fun `removes bidi embedding and isolate controls`() {
        for (codePoint in 0x202A..0x202E) {
            val control = String(Character.toChars(codePoint))
            assertEquals("ab", ChatTextCleaner.clean("a${control}b"))
        }
        for (codePoint in 0x2066..0x2069) {
            val control = String(Character.toChars(codePoint))
            assertEquals("ab", ChatTextCleaner.clean("a${control}b"))
        }
        assertEquals("safetext", ChatTextCleaner.clean("\u202Asafe\u202E\u2066text\u2069"))
    }

    @Test
    fun `keeps emoji and other unicode text`() {
        val text = "Grüße, 世界! 👋🏽 🎵"
        assertEquals(text, ChatTextCleaner.clean(text))
        val family = "👨\u200D👩\u200D👧\u200D👦"
        assertEquals(family, ChatTextCleaner.clean(family))
    }
}
