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

/** The outcome of reading a room key from an invite link. */
sealed interface InviteKeyResult {

    /** The link is not an invite shape, or it carries no key. */
    data object Absent : InviteKeyResult

    /** The link is an invite shape, but its key is unusable. */
    data class Invalid(val reason: Reason) : InviteKeyResult {
        enum class Reason {
            /** Two key values were present and they differ. */
            Conflict,

            /** An https link carried a key only in the query, which reaches the server. */
            KeyInQuery,

            /** The key value is empty or is not a strict base64url 32-byte key. */
            BadKey,
        }

        override fun toString(): String = "Invalid(${reason.name})"
    }

    /** A valid 32-byte room key. [key] prints no key material. */
    data class Found(val key: RoomKey) : InviteKeyResult {
        override fun toString(): String = "Found($key)"
    }
}
