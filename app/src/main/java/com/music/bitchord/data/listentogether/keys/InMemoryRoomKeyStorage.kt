/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.keys

import com.music.bitchord.data.listentogether.crypto.RoomKey

/** Thread-safe in-memory room key storage, used in tests and as fallback. */
class InMemoryRoomKeyStorage : RoomKeyStorage {

    private val entries = LinkedHashMap<String, String>()
    private val lock = Any()

    override fun put(server: String, code: String, key: RoomKey, nowMs: Long) {
        synchronized(lock) {
            val name = RoomKeyFormat.entryName(server, code)
            entries[name] = RoomKeyFormat.encode(key, nowMs)
            while (entries.size > RoomKeyFormat.MAX_ENTRIES) {
                val oldest = RoomKeyFormat.oldestNames(entries, 1).firstOrNull() ?: break
                entries.remove(oldest)
            }
        }
    }

    override fun get(server: String, code: String, nowMs: Long): RoomKey? {
        synchronized(lock) {
            val name = RoomKeyFormat.entryName(server, code)
            val entry = RoomKeyFormat.decode(entries[name]) ?: return null
            if (RoomKeyFormat.isExpired(entry.createdAt, nowMs)) {
                entries.remove(name)
                return null
            }
            return entry.key
        }
    }

    override fun remove(server: String, code: String) {
        synchronized(lock) { entries.remove(RoomKeyFormat.entryName(server, code)) }
    }

    override fun purgeExpired(nowMs: Long) {
        synchronized(lock) {
            for (name in RoomKeyFormat.expiredNames(entries, nowMs)) entries.remove(name)
        }
    }

    override fun clear() {
        synchronized(lock) { entries.clear() }
    }

    /** Entry names only, for tests that check no address or code is a storage key. */
    internal fun entryNames(): Set<String> = synchronized(lock) { entries.keys.toSet() }
}
