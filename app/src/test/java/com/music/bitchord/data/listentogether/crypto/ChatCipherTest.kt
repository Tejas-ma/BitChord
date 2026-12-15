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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCipherTest {
    private val key = RoomKey.fromBase64Url(ChatVectorFixture.KEY)!!
    private val party = ChatVectorFixture.PARTY_CODE
    private val member = ChatVectorFixture.MEMBER_ID

    private fun encrypt(
        text: String,
        maxCodePoints: Int = ChatCipher.DEFAULT_MAX_CODE_POINTS,
        maxCiphertextBytes: Int = ChatCipher.DEFAULT_MAX_CIPHERTEXT_BYTES,
    ): ChatCipher.EncryptResult =
        ChatCipher.encrypt(text, party, member, key, maxCodePoints, maxCiphertextBytes)

    private fun encrypted(
        text: String,
        maxCodePoints: Int = ChatCipher.DEFAULT_MAX_CODE_POINTS,
        maxCiphertextBytes: Int = ChatCipher.DEFAULT_MAX_CIPHERTEXT_BYTES,
    ): ChatCipher.EncryptResult.Encrypted {
        val result = encrypt(text, maxCodePoints, maxCiphertextBytes)
        assertTrue("expected Encrypted but was $result", result is ChatCipher.EncryptResult.Encrypted)
        return result as ChatCipher.EncryptResult.Encrypted
    }

    private fun failure(
        nonce: String,
        ct: String,
        partyCode: String = party,
        memberId: String = member,
        decryptKey: RoomKey = key,
    ): ChatCipher.DecryptResult.Failure {
        val result = ChatCipher.decrypt(nonce, ct, partyCode, memberId, decryptKey)
        assertTrue("expected Failure but was $result", result is ChatCipher.DecryptResult.Failure)
        return result as ChatCipher.DecryptResult.Failure
    }

    @Test
    fun `round trips ascii and trims`() {
        val sealed = encrypted("  hello there  ")
        assertEquals(12, Base64Url.decode(sealed.nonce)!!.size)
        assertEquals(
            ChatCipher.DecryptResult.Decrypted("hello there"),
            ChatCipher.decrypt(sealed.nonce, sealed.ct, party, member, key),
        )
    }

    @Test
    fun `round trips accented text and emoji`() {
        val text = "Grüße, 世界! 👋🏽 — ñ"
        val sealed = encrypted(text)
        assertEquals(
            ChatCipher.DecryptResult.Decrypted(text),
            ChatCipher.decrypt(sealed.nonce, sealed.ct, party, member, key),
        )
    }

    @Test
    fun `empty after trimming is ChatEmpty`() {
        assertEquals(ChatCipher.EncryptResult.ChatEmpty, encrypt(""))
        assertEquals(ChatCipher.EncryptResult.ChatEmpty, encrypt("   \n\t "))
    }

    @Test
    fun `accepts exactly 300 code points and refuses 301`() {
        encrypted("a".repeat(300))
        assertEquals(ChatCipher.EncryptResult.ChatTooLong, encrypt("a".repeat(301)))
        // An emoji is one code point but four UTF-8 bytes.
        encrypted("👋".repeat(300))
        assertEquals(ChatCipher.EncryptResult.ChatTooLong, encrypt("👋".repeat(301)))
    }

    @Test
    fun `accepts exactly the ciphertext limit and refuses one byte more`() {
        // 32 plaintext bytes plus a 16-byte tag is exactly 48 bytes.
        val sealed = encrypted("a".repeat(32), maxCiphertextBytes = 48)
        assertEquals(48, Base64Url.decode(sealed.ct)!!.size)
        assertEquals(ChatCipher.EncryptResult.ChatTooLong, encrypt("a".repeat(33), maxCiphertextBytes = 48))
        encrypted("👋".repeat(8), maxCiphertextBytes = 48)
        assertEquals(ChatCipher.EncryptResult.ChatTooLong, encrypt("👋".repeat(9), maxCiphertextBytes = 48))
    }

    @Test
    fun `fixed vector encrypts and decrypts exactly`() {
        val nonce = Base64Url.decode(ChatVectorFixture.NONCE)!!
        assertEquals(12, nonce.size)
        val sealed = ChatCipher.encryptWithNonce(
            ChatVectorFixture.PLAINTEXT,
            nonce,
            ChatVectorFixture.PARTY_CODE,
            ChatVectorFixture.MEMBER_ID,
            key,
        )
        assertEquals(
            ChatCipher.EncryptResult.Encrypted(ChatVectorFixture.NONCE, ChatVectorFixture.CT),
            sealed,
        )
        assertEquals(
            ChatCipher.DecryptResult.Decrypted(ChatVectorFixture.PLAINTEXT),
            ChatCipher.decrypt(
                ChatVectorFixture.NONCE,
                ChatVectorFixture.CT,
                ChatVectorFixture.PARTY_CODE,
                ChatVectorFixture.MEMBER_ID,
                key,
            ),
        )
        val plainBytes = ChatVectorFixture.PLAINTEXT.toByteArray(Charsets.UTF_8).size
        assertEquals(ChatVectorFixture.PLAINTEXT_BYTES, plainBytes)
        assertEquals(ChatVectorFixture.CIPHERTEXT_BYTES, Base64Url.decode(ChatVectorFixture.CT)!!.size)
    }

    @Test
    fun `two encryptions of the same text differ in nonce and ciphertext`() {
        val first = encrypted("same text")
        val second = encrypted("same text")
        assertTrue(first.nonce != second.nonce)
        assertTrue(first.ct != second.ct)
    }

    @Test
    fun `every nonce is 12 bytes`() {
        repeat(32) {
            val sealed = encrypted("nonce size")
            assertNotNull(Base64Url.decode(sealed.nonce))
            assertEquals(ChatCipher.NONCE_BYTES, Base64Url.decode(sealed.nonce)!!.size)
        }
    }

    @Test
    fun `changing party code or member id gives AuthFailed`() {
        val sealed = encrypted("attack at dawn")
        assertEquals(ChatCipher.FailureReason.AuthFailed, failure(sealed.nonce, sealed.ct, partyCode = "XYZ999").reason)
        assertEquals(ChatCipher.FailureReason.AuthFailed, failure(sealed.nonce, sealed.ct, memberId = "m_other").reason)
    }

    @Test
    fun `changing the nonce gives AuthFailed`() {
        val sealed = encrypted("hello")
        val nonce = Base64Url.decode(sealed.nonce)!!
        nonce[0] = (nonce[0].toInt() xor 0x01).toByte()
        assertEquals(ChatCipher.FailureReason.AuthFailed, failure(Base64Url.encode(nonce), sealed.ct).reason)
    }

    @Test
    fun `changing any single ciphertext or tag byte gives AuthFailed`() {
        val sealed = encrypted("attack at dawn")
        val bytes = Base64Url.decode(sealed.ct)!!
        for (index in bytes.indices) {
            val changed = bytes.copyOf()
            changed[index] = (changed[index].toInt() xor 0x01).toByte()
            assertEquals(
                "byte $index",
                ChatCipher.FailureReason.AuthFailed,
                failure(sealed.nonce, Base64Url.encode(changed)).reason,
            )
        }
    }

    @Test
    fun `a different key gives AuthFailed`() {
        val sealed = encrypted("hello")
        val other = RoomKey.fromBase64Url(Base64Url.encode(ByteArray(32) { 7 }))!!
        assertEquals(ChatCipher.FailureReason.AuthFailed, failure(sealed.nonce, sealed.ct, decryptKey = other).reason)
    }

    @Test
    fun `bad format inputs give BadFormat without throwing`() {
        val sealed = encrypted("hello")
        assertEquals(ChatCipher.FailureReason.BadFormat, failure(Base64Url.encode(ByteArray(11)), sealed.ct).reason)
        assertEquals(ChatCipher.FailureReason.BadFormat, failure(Base64Url.encode(ByteArray(13)), sealed.ct).reason)
        assertEquals(ChatCipher.FailureReason.BadFormat, failure(sealed.nonce, Base64Url.encode(ByteArray(16))).reason)
        assertEquals(ChatCipher.FailureReason.BadFormat, failure("not base64!", sealed.ct).reason)
        assertEquals(ChatCipher.FailureReason.BadFormat, failure(sealed.nonce, "not base64!").reason)
        assertEquals(ChatCipher.FailureReason.BadFormat, failure("${sealed.nonce}=", sealed.ct).reason)
        assertEquals(ChatCipher.FailureReason.BadFormat, failure("", "").reason)
        // A 17-byte ciphertext is at least a tag plus one byte, so it reaches authentication.
        assertEquals(ChatCipher.FailureReason.AuthFailed, failure(sealed.nonce, Base64Url.encode(ByteArray(17))).reason)
    }

    @Test
    fun `decrypted text passes through the cleaner`() {
        val sealed = encrypted("a\u202Ab\u0000c")
        assertEquals(
            ChatCipher.DecryptResult.Decrypted("abc"),
            ChatCipher.decrypt(sealed.nonce, sealed.ct, party, member, key),
        )
    }
}
