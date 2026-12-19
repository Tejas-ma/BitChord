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

import com.music.bitchord.data.listentogether.crypto.RoomKey
import java.util.Locale

/**
 * A small thread-safe in-memory holder of room keys that arrive in invite links.
 * It is never persisted.
 */
object InviteKeyHolder {

    private const val MAX_ENTRIES = 8
    private const val TTL_MS = 10 * 60 * 1000L

    private data class MapKey(val code: String, val server: String?)

    private data class Entry(val key: RoomKey, val storedAt: Long)

    private val entries = LinkedHashMap<MapKey, Entry>()
    private val lock = Any()

    /** Stores [key] for [code] and [serverBase]. Evicts the oldest entry past 8. */
    fun put(
        code: String,
        serverBase: String?,
        key: RoomKey,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val normalizedCode = normalizeCode(code)
        if (normalizedCode.isEmpty()) return
        val mapKey = MapKey(normalizedCode, serverBase?.trim())
        synchronized(lock) {
            entries.remove(mapKey)
            entries[mapKey] = Entry(key = key, storedAt = nowMs)
            while (entries.size > MAX_ENTRIES) {
                val oldest = entries.keys.first()
                entries.remove(oldest)
            }
        }
    }

    /**
     * Returns and removes the key for [code] when it is present and not older
     * than 10 minutes. A null [serverBase] matches any server.
     */
    fun take(
        code: String,
        serverBase: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): RoomKey? {
        val normalizedCode = normalizeCode(code)
        val normalizedServer = serverBase?.trim()
        synchronized(lock) {
            val match = if (normalizedServer == null) {
                entries.keys.lastOrNull { it.code == normalizedCode }
            } else {
                entries.keys.lastOrNull {
                    it.code == normalizedCode && it.server == normalizedServer
                }
            } ?: return null
            val entry = entries.remove(match) ?: return null
            if (nowMs - entry.storedAt > TTL_MS) return null
            return entry.key
        }
    }

    /** Removes all held keys. */
    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    private fun normalizeCode(code: String): String =
        code.trim().uppercase(Locale.ROOT)
}
