/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether

import com.music.bitchord.data.DebugLog

/** Bounded in-app memory buffer for chat diagnostics, also logged with tag ListenTogether. */
object ChatDiagnosticsLog {
    private const val CAPACITY = 200
    private val lines = ArrayDeque<String>()
    private val lock = Any()

    fun log(line: String) {
        synchronized(lock) {
            if (lines.size >= CAPACITY) lines.removeFirst()
            lines.addLast(line)
        }
        DebugLog.i("ListenTogether", line)
    }

    fun snapshot(): String = synchronized(lock) { lines.joinToString("\n") }
}
