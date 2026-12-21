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
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

const val PROTOCOL_VERSION = 1
const val TYPE_HELLO = 1
const val TYPE_KEY = 2
const val TYPE_HELLO_REQUEST = 3
const val TYPE_REFUSE = 4

const val REFUSE_PRIVATE_ROOM = 1
const val REFUSE_DECLINED = 2
const val REFUSE_OTHER = 3

const val HELLO_BYTES = 100
const val KEY_HEADER_BYTES = 69
const val KEY_ENTRY_FIXED_BYTES = 61
const val HELLO_REQUEST_BYTES = 17
const val REFUSE_BYTES = 17

/** One binary key-sharing message. */
sealed interface KeyShareMessage

data class HelloMessage(
    val publicKey: ByteArray,
    val keyVersion: Int,
    val proof: ByteArray,
) : KeyShareMessage

data class KeyEntry(
    val recipientMemberId: String,
    val nonce: ByteArray,
    val wrapped: ByteArray,
)

data class KeyMessage(
    val keyVersion: Int,
    val distributorPublicKey: ByteArray,
    val entries: List<KeyEntry>,
) : KeyShareMessage

data object HelloRequestMessage : KeyShareMessage

data class RefuseMessage(val reason: Int) : KeyShareMessage

/** A chat carrier: unpadded base64url nonce and ciphertext. */
data class ChatCarrier(val nonce: String, val ct: String)

fun entryByteLength(recipientMemberId: String): Int =
    KEY_ENTRY_FIXED_BYTES + recipientMemberId.toByteArray(StandardCharsets.UTF_8).size

fun encodeHello(message: HelloMessage): ByteArray {
    require(message.publicKey.size == KeyShareCrypto.PUBLIC_KEY_BYTES) { "bad public key length" }
    require(message.proof.size == KeyShareCrypto.PROOF_BYTES) { "bad proof length" }
    require(message.keyVersion in 0..255) { "bad key version" }
    val out = ByteArray(HELLO_BYTES)
    out[0] = PROTOCOL_VERSION.toByte()
    out[1] = TYPE_HELLO.toByte()
    System.arraycopy(message.publicKey, 0, out, 2, message.publicKey.size)
    out[67] = message.keyVersion.toByte()
    System.arraycopy(message.proof, 0, out, 68, message.proof.size)
    return out
}

fun encodeHelloRequest(): ByteArray {
    val out = ByteArray(HELLO_REQUEST_BYTES)
    out[0] = PROTOCOL_VERSION.toByte()
    out[1] = TYPE_HELLO_REQUEST.toByte()
    return out
}

fun encodeRefuse(reason: Int): ByteArray {
    require(reason == REFUSE_PRIVATE_ROOM || reason == REFUSE_DECLINED || reason == REFUSE_OTHER) {
        "bad refuse reason"
    }
    val out = ByteArray(REFUSE_BYTES)
    out[0] = PROTOCOL_VERSION.toByte()
    out[1] = TYPE_REFUSE.toByte()
    out[2] = reason.toByte()
    return out
}

fun encodeKey(message: KeyMessage): ByteArray {
    require(message.distributorPublicKey.size == KeyShareCrypto.PUBLIC_KEY_BYTES) {
        "bad distributor public key length"
    }
    require(message.keyVersion in 1..255) { "bad key version" }
    require(message.entries.size in 1..255) { "bad entry count" }
    val out = ArrayList<Byte>(KEY_HEADER_BYTES)
    val header = ByteArray(KEY_HEADER_BYTES)
    header[0] = PROTOCOL_VERSION.toByte()
    header[1] = TYPE_KEY.toByte()
    header[2] = message.keyVersion.toByte()
    System.arraycopy(message.distributorPublicKey, 0, header, 3, message.distributorPublicKey.size)
    header[68] = message.entries.size.toByte()
    out.addAll(header.toList())
    for (entry in message.entries) {
        val idBytes = entry.recipientMemberId.toByteArray(StandardCharsets.UTF_8)
        require(idBytes.size in 1..255) { "bad recipient id length" }
        require(entry.nonce.size == KeyShareCrypto.NONCE_BYTES) { "bad entry nonce" }
        require(entry.wrapped.size == KeyShareCrypto.WRAPPED_BYTES) { "bad wrapped key length" }
        out.add(idBytes.size.toByte())
        out.addAll(idBytes.toList())
        out.addAll(entry.nonce.toList())
        out.addAll(entry.wrapped.toList())
    }
    return out.toByteArray()
}

fun encodeMessage(message: KeyShareMessage): ByteArray = when (message) {
    is HelloMessage -> encodeHello(message)
    is KeyMessage -> encodeKey(message)
    is HelloRequestMessage -> encodeHelloRequest()
    is RefuseMessage -> encodeRefuse(message.reason)
}

/** Decode one binary message. Returns null for anything malformed; never throws. */
fun decodeMessage(bytes: ByteArray): KeyShareMessage? {
    if (bytes.size < 2) return null
    if (bytes[0] != PROTOCOL_VERSION.toByte()) return null
    return try {
        when (bytes[1].toInt() and 0xff) {
            TYPE_HELLO -> decodeHello(bytes)
            TYPE_HELLO_REQUEST -> HelloRequestMessage
            TYPE_REFUSE -> decodeRefuse(bytes)
            TYPE_KEY -> decodeKey(bytes)
            else -> null
        }
    } catch (error: Exception) {
        null
    }
}

private fun decodeHello(bytes: ByteArray): HelloMessage? {
    if (bytes.size != HELLO_BYTES) return null
    val publicKey = bytes.copyOfRange(2, 2 + KeyShareCrypto.PUBLIC_KEY_BYTES)
    if (publicKey[0] != 0x04.toByte()) return null
    val keyVersion = bytes[67].toInt() and 0xff
    val proof = bytes.copyOfRange(68, 68 + KeyShareCrypto.PROOF_BYTES)
    return HelloMessage(publicKey, keyVersion, proof)
}

private fun decodeRefuse(bytes: ByteArray): RefuseMessage? {
    if (bytes.size < 3) return null
    val reason = bytes[2].toInt() and 0xff
    if (reason != REFUSE_PRIVATE_ROOM && reason != REFUSE_DECLINED && reason != REFUSE_OTHER) return null
    return RefuseMessage(reason)
}

private fun decodeKey(bytes: ByteArray): KeyMessage? {
    if (bytes.size < KEY_HEADER_BYTES) return null
    val keyVersion = bytes[2].toInt() and 0xff
    if (keyVersion < 1) return null
    val distributorPublicKey = bytes.copyOfRange(3, 3 + KeyShareCrypto.PUBLIC_KEY_BYTES)
    if (distributorPublicKey[0] != 0x04.toByte()) return null
    val count = bytes[68].toInt() and 0xff
    if (count < 1) return null
    val entries = ArrayList<KeyEntry>(count)
    var offset = KEY_HEADER_BYTES
    repeat(count) {
        if (offset + 1 > bytes.size) return null
        val idLength = bytes[offset].toInt() and 0xff
        offset += 1
        if (idLength < 1 || offset + idLength > bytes.size) return null
        val idBytes = bytes.copyOfRange(offset, offset + idLength)
        offset += idLength
        val recipientMemberId = decodeUtf8Strict(idBytes) ?: return null
        if (offset + KeyShareCrypto.NONCE_BYTES + KeyShareCrypto.WRAPPED_BYTES > bytes.size) return null
        val nonce = bytes.copyOfRange(offset, offset + KeyShareCrypto.NONCE_BYTES)
        offset += KeyShareCrypto.NONCE_BYTES
        val wrapped = bytes.copyOfRange(offset, offset + KeyShareCrypto.WRAPPED_BYTES)
        offset += KeyShareCrypto.WRAPPED_BYTES
        entries.add(KeyEntry(recipientMemberId, nonce, wrapped))
    }
    if (offset != bytes.size) return null
    return KeyMessage(keyVersion, distributorPublicKey, entries)
}

/** Wrap a binary message in the encrypted chat carrier. */
fun makeCarrier(message: KeyShareMessage, nonce: ByteArray): ChatCarrier {
    require(nonce.size == KeyShareCrypto.NONCE_BYTES && KeyShareCrypto.startsWithMagic(nonce)) {
        "key-sharing nonce must be 12 bytes starting with the magic"
    }
    return ChatCarrier(Base64Url.encode(nonce), Base64Url.encode(encodeMessage(message)))
}

/** The parsed carrier, or null when the frame is not key sharing or does not parse. */
data class ParsedCarrier(val message: KeyShareMessage, val nonce: ByteArray, val ct: ByteArray)

fun parseCarrier(nonceText: String, ctText: String): ParsedCarrier? {
    val nonce = Base64Url.decode(nonceText) ?: return null
    if (nonce.size != KeyShareCrypto.NONCE_BYTES) return null
    if (!KeyShareCrypto.startsWithMagic(nonce)) return null
    val ct = Base64Url.decode(ctText) ?: return null
    if (ct.size < 17) return null
    val message = decodeMessage(ct) ?: return null
    return ParsedCarrier(message, nonce, ct)
}

private fun decodeUtf8Strict(bytes: ByteArray): String? = try {
    StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (error: CharacterCodingException) {
    null
}
