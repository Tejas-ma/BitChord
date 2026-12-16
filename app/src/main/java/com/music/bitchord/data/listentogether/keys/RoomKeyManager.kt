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
import com.music.bitchord.data.listentogether.invite.InviteKeyHolder
import com.music.bitchord.data.listentogether.invite.InviteLinkBuilder
import com.music.bitchord.data.listentogether.invite.InviteLinks

/** Resolves, creates, persists and shares the room key of one party. */
class RoomKeyManager(
    private val storage: RoomKeyStorage,
    private val holder: InviteKeyHolder = InviteKeyHolder,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val random: () -> RoomKey = { RoomKey.generate() },
    private val publicInviteBase: () -> String,
) {
    fun resolveForJoin(code: String, server: String?): RoomKey? {
        val now = nowMs()
        val fromHolder = holder.take(code, server, now)
        if (fromHolder != null) {
            storage.put(server.orEmpty(), code, fromHolder, now)
            return fromHolder
        }
        return storage.get(server.orEmpty(), code, now)
    }

    fun createForNewParty(code: String, server: String?): RoomKey {
        val key = random()
        storage.put(server.orEmpty(), code, key, nowMs())
        return key
    }

    fun storeKey(code: String, server: String?, key: RoomKey) {
        storage.put(server.orEmpty(), code, key, nowMs())
    }

    fun remove(code: String, server: String?) {
        storage.remove(server.orEmpty(), code)
    }

    fun purgeExpired() {
        storage.purgeExpired(nowMs())
    }

    fun inviteLinks(code: String, server: String?, key: RoomKey): InviteLinks =
        InviteLinkBuilder.build(code, server, key, publicInviteBase())
}
