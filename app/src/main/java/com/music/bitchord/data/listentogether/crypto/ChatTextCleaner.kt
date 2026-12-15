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

/**
 * Sanitises chat text before it reaches a screen.
 *
 * Trims the text, drops control characters other than newline, and removes the
 * bidi embedding and isolate controls that can reorder or hide visible text.
 * Emoji and all other text stay intact.
 */
object ChatTextCleaner {

    const val NEWLINE: Int = '\n'.code

    fun clean(text: String): String {
        val trimmed = text.trim()
        val out = StringBuilder(trimmed.length)
        var index = 0
        while (index < trimmed.length) {
            val codePoint = trimmed.codePointAt(index)
            index += Character.charCount(codePoint)
            if (codePoint != NEWLINE && Character.getType(codePoint) == Character.CONTROL.toInt()) continue
            if (codePoint in 0x202A..0x202E || codePoint in 0x2066..0x2069) continue
            out.appendCodePoint(codePoint)
        }
        return out.toString()
    }
}
