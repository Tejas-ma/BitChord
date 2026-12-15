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

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM for one encrypted chat message, per docs/PROTOCOL.md §13.
 *
 * The plaintext is the trimmed message. Associated data is the UTF-8 string
 * `"lh1|" + party code + "|" + sender member id`, so ciphertext cannot move to
 * another party, another member or another protocol version. `ct` carries the
 * ciphertext followed by the 16-byte tag. Nothing here logs.
 */
object ChatCipher {
    const val DEFAULT_MAX_CODE_POINTS: Int = 300
    const val DEFAULT_MAX_CIPHERTEXT_BYTES: Int = 1280
    const val NONCE_BYTES: Int = 12
    const val TAG_BYTES: Int = 16

    private const val AAD_PREFIX = "lh1|"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val MIN_CIPHERTEXT_BYTES: Int = TAG_BYTES + 1

    /** The result of [encrypt]. */
    sealed interface EncryptResult {
        data class Encrypted(val nonce: String, val ct: String) : EncryptResult
        data object ChatEmpty : EncryptResult
        data object ChatTooLong : EncryptResult
    }

    /** Why a ciphertext could not be read. */
    enum class FailureReason { BadFormat, AuthFailed }

    /** The result of [decrypt]. */
    sealed interface DecryptResult {
        data class Decrypted(val text: String) : DecryptResult
        data class Failure(val reason: FailureReason) : DecryptResult
    }

    /**
     * Encrypts [text] for one party and one sender.
     *
     * @param maxCodePoints longest accepted message in Unicode code points.
     * @param maxCiphertextBytes largest accepted decoded `ct`, tag included.
     */
    fun encrypt(
        text: String,
        partyCode: String,
        senderMemberId: String,
        key: RoomKey,
        maxCodePoints: Int = DEFAULT_MAX_CODE_POINTS,
        maxCiphertextBytes: Int = DEFAULT_MAX_CIPHERTEXT_BYTES,
        random: SecureRandom = SecureRandom(),
    ): EncryptResult {
        val trimmed = text.trim()
        validationError(trimmed, maxCodePoints, maxCiphertextBytes)?.let { return it }
        val nonce = ByteArray(NONCE_BYTES)
        random.nextBytes(nonce)
        return seal(trimmed, nonce, partyCode, senderMemberId, key)
    }

    /** Same as [encrypt] but with a caller-supplied nonce. Used by the vector test only. */
    internal fun encryptWithNonce(
        text: String,
        nonce: ByteArray,
        partyCode: String,
        senderMemberId: String,
        key: RoomKey,
        maxCodePoints: Int = DEFAULT_MAX_CODE_POINTS,
        maxCiphertextBytes: Int = DEFAULT_MAX_CIPHERTEXT_BYTES,
    ): EncryptResult {
        require(nonce.size == NONCE_BYTES) { "a nonce is $NONCE_BYTES bytes" }
        val trimmed = text.trim()
        validationError(trimmed, maxCodePoints, maxCiphertextBytes)?.let { return it }
        return seal(trimmed, nonce, partyCode, senderMemberId, key)
    }

    /** Reads one frame. Never throws: bad input gives [DecryptResult.Failure]. */
    fun decrypt(
        nonce: String,
        ct: String,
        partyCode: String,
        senderMemberId: String,
        key: RoomKey,
    ): DecryptResult {
        val nonceBytes = Base64Url.decode(nonce) ?: return badFormat()
        if (nonceBytes.size != NONCE_BYTES) return badFormat()
        val sealed = Base64Url.decode(ct) ?: return badFormat()
        if (sealed.size < MIN_CIPHERTEXT_BYTES) return badFormat()
        val plain = try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key.copyBytes(), "AES"),
                GCMParameterSpec(TAG_BYTES * 8, nonceBytes),
            )
            cipher.updateAAD(associatedData(partyCode, senderMemberId))
            cipher.doFinal(sealed)
        } catch (error: Exception) {
            return DecryptResult.Failure(FailureReason.AuthFailed)
        }
        return DecryptResult.Decrypted(ChatTextCleaner.clean(String(plain, StandardCharsets.UTF_8)))
    }

    /** The UTF-8 associated data of one party and one sender. */
    fun associatedData(partyCode: String, senderMemberId: String): ByteArray =
        "$AAD_PREFIX$partyCode|$senderMemberId".toByteArray(StandardCharsets.UTF_8)

    private fun validationError(trimmed: String, maxCodePoints: Int, maxCiphertextBytes: Int): EncryptResult? {
        if (trimmed.isEmpty()) return EncryptResult.ChatEmpty
        if (trimmed.codePointCount(0, trimmed.length) > maxCodePoints) return EncryptResult.ChatTooLong
        if (trimmed.toByteArray(StandardCharsets.UTF_8).size + TAG_BYTES > maxCiphertextBytes) {
            return EncryptResult.ChatTooLong
        }
        return null
    }

    private fun seal(
        trimmed: String,
        nonce: ByteArray,
        partyCode: String,
        senderMemberId: String,
        key: RoomKey,
    ): EncryptResult.Encrypted {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.copyBytes(), "AES"),
            GCMParameterSpec(TAG_BYTES * 8, nonce),
        )
        cipher.updateAAD(associatedData(partyCode, senderMemberId))
        val sealed = cipher.doFinal(trimmed.toByteArray(StandardCharsets.UTF_8))
        return EncryptResult.Encrypted(Base64Url.encode(nonce), Base64Url.encode(sealed))
    }

    private fun badFormat(): DecryptResult.Failure =
        DecryptResult.Failure(FailureReason.BadFormat)
}
