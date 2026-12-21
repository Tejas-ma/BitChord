/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.keyshare

import com.music.bitchord.data.listentogether.crypto.Base64Url
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Injected randomness. Tests supply fixed bytes. */
interface RandomSource {
    /** Exactly [count] bytes, or fewer only when the test asks for a fixed short buffer. */
    fun nextBytes(count: Int): ByteArray
}

/** A membership or distributor P-256 key pair. */
class KeyPair(val privateKey: ByteArray, val publicKey: ByteArray) {
    /** Best-effort zeroing of both arrays. */
    fun zeroize() {
        Arrays.fill(privateKey, 0)
        Arrays.fill(publicKey, 0)
    }

    override fun toString(): String = "KeyPair(redacted)"
}

/** Injected key pair factory, so tests can pin the ephemeral keys. */
interface KeyPairSource {
    fun create(random: RandomSource): KeyPair
}

/** The production source: the JCA makes a fresh P-256 key pair. */
object JcaKeyPairSource : KeyPairSource {
    override fun create(random: RandomSource): KeyPair = KeyShareCrypto.generateKeyPair()
}

/**
 * The primitives of docs/KEY_SHARING.md: P-256 ECDH, HKDF-SHA256, HMAC-SHA256,
 * AES-256-GCM wrap and unwrap, the HELLO proof and the safety code.
 *
 * Only java.security and javax.crypto are used. Nothing here logs.
 */
object KeyShareCrypto {
    const val KEY_BYTES = 32
    const val NONCE_BYTES = 12
    const val TAG_BYTES = 16
    const val PUBLIC_KEY_BYTES = 65
    const val PROOF_BYTES = 32
    const val WRAPPED_BYTES = KEY_BYTES + TAG_BYTES

    /** First four bytes of every key-sharing carrier nonce: "LHKS". */
    val KEY_SHARE_MAGIC: ByteArray = byteArrayOf(0x4c, 0x48, 0x4b, 0x53)

    private const val CURVE = "secp256r1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private val GENERIC = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF", 16)
    private val A = GENERIC.subtract(BigInteger.valueOf(3))
    private val B = BigInteger("5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B", 16)
    private val ORDER = BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)

    private val params: ECParameterSpec by lazy {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(CURVE))
        (generator.generateKeyPair().public as ECPublicKey).params
    }

    /** A fresh P-256 key pair. */
    fun generateKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(CURVE))
        val pair = generator.generateKeyPair()
        val privateKey = exactBytes((pair.private as ECPrivateKey).s, KEY_BYTES)
        val point = (pair.public as ECPublicKey).w
        return KeyPair(privateKey, encodePoint(point))
    }

    fun isValidPrivateKey(bytes: ByteArray): Boolean {
        if (bytes.size != KEY_BYTES) return false
        val scalar = BigInteger(1, bytes)
        return scalar.signum() > 0 && scalar < ORDER
    }

    /** 65 bytes, first byte 0x04, and (x, y) on the curve. */
    fun isValidPublicKey(bytes: ByteArray): Boolean {
        if (bytes.size != PUBLIC_KEY_BYTES || bytes[0] != 0x04.toByte()) return false
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        if (x >= GENERIC || y >= GENERIC) return false
        val left = y.multiply(y).mod(GENERIC)
        val right = x.multiply(x).multiply(x).add(A.multiply(x)).add(B).mod(GENERIC)
        return left == right
    }

    /** ECDH shared secret, 32 bytes. Throws on an invalid private key or peer point. */
    fun ecdhShared(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        require(isValidPrivateKey(privateKey) && isValidPublicKey(publicKey)) { "invalid ECDH key" }
        val factory = KeyFactory.getInstance("EC")
        val private = factory.generatePrivate(ECPrivateKeySpec(BigInteger(1, privateKey), params))
        val point = ECPoint(
            BigInteger(1, publicKey.copyOfRange(1, 33)),
            BigInteger(1, publicKey.copyOfRange(33, 65)),
        )
        val public = factory.generatePublic(ECPublicKeySpec(point, params))
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(private)
        agreement.doPhase(public, true)
        return agreement.generateSecret()
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /** HKDF-SHA256 per RFC 5869. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: String, length: Int): ByteArray {
        require(length in 1..(255 * 32)) { "bad HKDF length" }
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val infoBytes = info.toByteArray(StandardCharsets.UTF_8)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val block = hmacSha256(prk, previous + infoBytes + byteArrayOf(counter.toByte()))
            val take = minOf(block.size, length - offset)
            System.arraycopy(block, 0, out, offset, take)
            offset += take
            previous = block
            counter += 1
        }
        zeroize(prk)
        return out
    }

    /** HKDF-SHA256(roomKey, empty salt, "lh1-hello-key", 32). */
    fun helloProofKey(roomKey: ByteArray): ByteArray =
        hkdfSha256(roomKey, ByteArray(0), "lh1-hello-key", KEY_BYTES)

    /** proof = HMAC-SHA256(helloProofKey, "hello|party|member|base64url(publicKey)"). */
    fun roomKeyProof(
        roomKey: ByteArray,
        partyCode: String,
        memberId: String,
        publicKey: ByteArray,
    ): ByteArray {
        val proofKey = helloProofKey(roomKey)
        val data = "hello|$partyCode|$memberId|${Base64Url.encode(publicKey)}"
        val proof = hmacSha256(proofKey, data.toByteArray(StandardCharsets.UTF_8))
        zeroize(proofKey)
        return proof
    }

    fun verifyRoomKeyProof(
        proof: ByteArray,
        roomKey: ByteArray,
        partyCode: String,
        memberId: String,
        publicKey: ByteArray,
    ): Boolean {
        if (proof.size != PROOF_BYTES) return false
        return MessageDigest.isEqual(roomKeyProof(roomKey, partyCode, memberId, publicKey), proof)
    }

    /** AES-256-GCM wrap of the room key. Returns 48 bytes: ciphertext then tag. */
    fun wrapRoomKey(
        roomKey: ByteArray,
        keyVersion: Int,
        partyCode: String,
        distributorMemberId: String,
        recipientMemberId: String,
        distributorEphemeralPrivateKey: ByteArray,
        recipientPublicKey: ByteArray,
        nonce: ByteArray,
    ): ByteArray {
        require(nonce.size == NONCE_BYTES) { "nonce must be 12 bytes" }
        require(roomKey.size == KEY_BYTES) { "room key must be 32 bytes" }
        val shared = ecdhShared(distributorEphemeralPrivateKey, recipientPublicKey)
        val kek = wrapKek(shared, keyVersion, partyCode, distributorMemberId, recipientMemberId)
        val wrapped = gcmSeal(
            kek,
            nonce,
            roomKey,
            wrapAad(partyCode, keyVersion, distributorMemberId, recipientMemberId),
        )
        zeroize(shared)
        zeroize(kek)
        return wrapped
    }

    /** The 32-byte room key, or null on any authentication or input failure. */
    fun unwrapRoomKey(
        wrapped: ByteArray,
        nonce: ByteArray,
        keyVersion: Int,
        partyCode: String,
        distributorMemberId: String,
        recipientMemberId: String,
        recipientPrivateKey: ByteArray,
        distributorPublicKey: ByteArray,
    ): ByteArray? {
        if (nonce.size != NONCE_BYTES) return null
        if (wrapped.size != WRAPPED_BYTES) return null
        return try {
            val shared = ecdhShared(recipientPrivateKey, distributorPublicKey)
            val kek = wrapKek(shared, keyVersion, partyCode, distributorMemberId, recipientMemberId)
            val plaintext = gcmOpen(
                kek,
                nonce,
                wrapped,
                wrapAad(partyCode, keyVersion, distributorMemberId, recipientMemberId),
            )
            zeroize(shared)
            zeroize(kek)
            if (plaintext.size != KEY_BYTES) null else plaintext
        } catch (error: Exception) {
            null
        }
    }

    /** uint32_be(HKDF(roomKey, empty salt, "lh1-safety|party|version", 4)) % 1_000_000. */
    fun safetyCodeNumber(roomKey: ByteArray, partyCode: String, keyVersion: Int): Int {
        val info = "lh1-safety|$partyCode|$keyVersion"
        val bytes = hkdfSha256(roomKey, ByteArray(0), info, 4)
        val value = ((bytes[0].toLong() and 0xff) shl 24) or
            ((bytes[1].toLong() and 0xff) shl 16) or
            ((bytes[2].toLong() and 0xff) shl 8) or
            (bytes[3].toLong() and 0xff)
        return (value % 1_000_000L).toInt()
    }

    fun formatSafetyCode(digits: Int): String {
        val text = digits.toString().padStart(6, '0')
        return "${text.substring(0, 3)} ${text.substring(3)}"
    }

    /** A fresh 12-byte nonce that does not start with the magic. */
    fun generateChatNonce(random: RandomSource): ByteArray {
        while (true) {
            val nonce = random.nextBytes(NONCE_BYTES)
            require(nonce.size == NONCE_BYTES) { "random returned a short nonce" }
            if (!startsWithMagic(nonce)) return nonce
        }
    }

    /** 12 bytes: the magic followed by 8 random bytes. */
    fun generateKeyShareNonce(random: RandomSource): ByteArray {
        val tail = random.nextBytes(8)
        require(tail.size == 8) { "random returned short bytes" }
        return KEY_SHARE_MAGIC + tail
    }

    fun startsWithMagic(bytes: ByteArray): Boolean {
        if (bytes.size < KEY_SHARE_MAGIC.size) return false
        for (index in KEY_SHARE_MAGIC.indices) {
            if (bytes[index] != KEY_SHARE_MAGIC[index]) return false
        }
        return true
    }

    /** Uniform integer in [0, maxExclusive) from four random bytes. */
    fun randomInt(random: RandomSource, maxExclusive: Int): Int {
        if (maxExclusive <= 0) return 0
        val bytes = random.nextBytes(4)
        require(bytes.size == 4) { "random returned short bytes" }
        val value = ((bytes[0].toLong() and 0xff) shl 24) or
            ((bytes[1].toLong() and 0xff) shl 16) or
            ((bytes[2].toLong() and 0xff) shl 8) or
            (bytes[3].toLong() and 0xff)
        return (value.toDouble() / 4294967296.0 * maxExclusive).toInt()
    }

    fun zeroize(bytes: ByteArray?) {
        if (bytes != null) Arrays.fill(bytes, 0)
    }

    private fun wrapKek(
        shared: ByteArray,
        keyVersion: Int,
        partyCode: String,
        distributorMemberId: String,
        recipientMemberId: String,
    ): ByteArray {
        val salt = sha256("lh1-ks|$partyCode".toByteArray(StandardCharsets.UTF_8))
        val info = "wrap|$keyVersion|$distributorMemberId|$recipientMemberId"
        return hkdfSha256(shared, salt, info, KEY_BYTES)
    }

    private fun wrapAad(
        partyCode: String,
        keyVersion: Int,
        distributorMemberId: String,
        recipientMemberId: String,
    ): ByteArray =
        "lh1|ks|$partyCode|$keyVersion|$distributorMemberId|$recipientMemberId"
            .toByteArray(StandardCharsets.UTF_8)

    private fun gcmSeal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    private fun gcmOpen(key: ByteArray, nonce: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(sealed)
    }

    private fun encodePoint(point: ECPoint): ByteArray =
        byteArrayOf(0x04) + exactBytes(point.affineX, KEY_BYTES) + exactBytes(point.affineY, KEY_BYTES)

    private fun exactBytes(value: BigInteger, length: Int): ByteArray {
        val raw = value.toByteArray()
        if (raw.size == length) return raw
        val out = ByteArray(length)
        val start = if (raw.size > length) raw.size - length else 0
        val copyLength = minOf(raw.size, length)
        System.arraycopy(raw, start, out, length - copyLength, copyLength)
        return out
    }
}
