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

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The 32-byte room key of an encrypted party.
 *
 * The key never goes to the server: it travels only in the invite link fragment
 * (`#k=`). [toString] names the key and never prints its bytes.
 */
class RoomKey private constructor(private val bytes: ByteArray) {

    init {
        require(bytes.size == SIZE) { "a room key is $SIZE bytes" }
    }

    /** The key as unpadded base64url, the form the invite link fragment carries. */
    fun toBase64Url(): String = Base64Url.encode(bytes)

    /** A copy of the key bytes, for a cipher call. */
    internal fun copyBytes(): ByteArray = bytes.copyOf()

    override fun equals(other: Any?): Boolean =
        other is RoomKey && MessageDigest.isEqual(bytes, other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = "RoomKey(redacted)"

    companion object {
        const val SIZE: Int = 32

        /** 32 random bytes from [random]. */
        fun generate(random: SecureRandom = SecureRandom()): RoomKey {
            val bytes = ByteArray(SIZE)
            random.nextBytes(bytes)
            return RoomKey(bytes)
        }

        /** A key from unpadded base64url, or null when the text or the length is wrong. */
        fun fromBase64Url(text: String): RoomKey? {
            val decoded = Base64Url.decode(text) ?: return null
            if (decoded.size != SIZE) return null
            return RoomKey(decoded)
        }
    }
}
