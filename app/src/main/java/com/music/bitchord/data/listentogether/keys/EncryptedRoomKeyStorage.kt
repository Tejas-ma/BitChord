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

import android.content.Context
import com.music.bitchord.auth.EncryptedPrefs
import com.music.bitchord.data.listentogether.crypto.RoomKey

/** Android encrypted-preferences room key store; the only keys class that uses Android. */
class EncryptedRoomKeyStorage(context: Context) : RoomKeyStorage {
    private val prefs = EncryptedPrefs.openSecure(context.applicationContext, PREFS)
    private val fallback = InMemoryRoomKeyStorage()
    private val lock = Any()

    override fun put(server: String, code: String, key: RoomKey, nowMs: Long) {
        synchronized(lock) {
            val p = prefs ?: return fallback.put(server, code, key, nowMs)
            val name = RoomKeyFormat.entryName(server, code)
            val edit = p.edit().putString(name, RoomKeyFormat.encode(key, nowMs))
            val all = p.all + (name to RoomKeyFormat.encode(key, nowMs))
            for (old in RoomKeyFormat.oldestNames(all, all.size - RoomKeyFormat.MAX_ENTRIES)) {
                edit.remove(old)
            }
            edit.apply()
        }
    }

    override fun get(server: String, code: String, nowMs: Long): RoomKey? {
        synchronized(lock) {
            val p = prefs ?: return fallback.get(server, code, nowMs)
            val name = RoomKeyFormat.entryName(server, code)
            val entry = RoomKeyFormat.decode(p.getString(name, null)) ?: return null
            if (RoomKeyFormat.isExpired(entry.createdAt, nowMs)) {
                p.edit().remove(name).apply()
                return null
            }
            return entry.key
        }
    }

    override fun remove(server: String, code: String) {
        synchronized(lock) {
            val p = prefs ?: return fallback.remove(server, code)
            p.edit().remove(RoomKeyFormat.entryName(server, code)).apply()
        }
    }

    override fun purgeExpired(nowMs: Long) {
        synchronized(lock) {
            val p = prefs ?: return fallback.purgeExpired(nowMs)
            val expired = RoomKeyFormat.expiredNames(p.all, nowMs)
            if (expired.isEmpty()) return
            val edit = p.edit()
            for (name in expired) edit.remove(name)
            edit.apply()
        }
    }

    override fun clear() {
        synchronized(lock) {
            val p = prefs ?: return fallback.clear()
            val edit = p.edit()
            for (name in p.all.keys.filter { RoomKeyFormat.decode(p.all[it] as? String) != null }) {
                edit.remove(name)
            }
            edit.apply()
        }
    }

    private companion object { const val PREFS = "bitchord_room_keys" }
}
