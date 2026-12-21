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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

class KeyShareSecurityTest {
    private val random = Random(20261221L)

    @Test
    fun `off-curve public key is rejected`() {
        val offCurve = ByteArray(KeyShareCrypto.PUBLIC_KEY_BYTES)
        offCurve[0] = 0x04
        offCurve[32] = 1 // x = 1, y = 0 is not on P-256
        assertFalse(KeyShareCrypto.isValidPublicKey(offCurve))
        assertFalse(KeyShareCrypto.isValidPublicKey(ByteArray(64) { 0 }))
        var threw = false
        try {
            KeyShareCrypto.ecdhShared(ByteArray(32) { 1 }, offCurve)
        } catch (error: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)

        val clock = FakeClock()
        val session = KeyShareSession(
            KeyShareOptions("ABC123", "m_host01", clock::now, CountingRandom()),
        )
        session.start(listOf(RosterMember("m_host01", true), RosterMember("m_alice01", false)))
        val message = HelloMessage(offCurve, 0, ByteArray(KeyShareCrypto.PROOF_BYTES))
        val result = session.receiveFrame(
            "m_alice01",
            NonceCounter().next(),
            Base64Url.encode(encodeMessage(message)),
        )
        assertFalse(result.handled)
    }

    @Test
    fun `random bytes never make a decoder throw`() {
        repeat(10_000) {
            val size = random.nextInt(200)
            val bytes = ByteArray(size)
            random.nextBytes(bytes)
            try {
                decodeMessage(bytes)
            } catch (error: Exception) {
                throw AssertionError("decodeMessage threw on random input", error)
            }
            val nonce = Base64Url.encode(bytes)
            val ct = Base64Url.encode(ByteArray(random.nextInt(200)).also { random.nextBytes(it) })
            try {
                parseCarrier(nonce, ct)
            } catch (error: Exception) {
                throw AssertionError("parseCarrier threw on random input", error)
            }
        }
    }

    @Test
    fun `toString and events do not contain key material`() {
        val secret = ByteArray(32) { 0xAB.toByte() }
        val pair = KeyPair(secret, ByteArray(65) { 0x04.toByte() })
        assertEquals("KeyPair(redacted)", pair.toString())
        val hex = secret.joinToString("") { "%02x".format(it) }
        val base64 = Base64Url.encode(secret)
        for (text in listOf(KeyChanged(1, KeyChangeReason.Created).toString(), KeyReceived(1).toString())) {
            assertFalse(text.contains(hex))
            assertFalse(text.contains(base64))
        }
    }

    @Test
    fun `source package has no android logging or printing`() {
        val directory = listOf(
            File("src/main/java/com/music/bitchord/data/listentogether/keyshare"),
            File("app/src/main/java/com/music/bitchord/data/listentogether/keyshare"),
        ).firstOrNull { it.isDirectory } ?: error("keyshare source directory not found")
        val forbidden = listOf("import android.", "println(", "Log.", "Timber")
        for (file in directory.listFiles().orEmpty()) {
            if (!file.name.endsWith(".kt")) continue
            val text = file.readText()
            for (needle in forbidden) {
                assertFalse("${file.name} contains $needle", text.contains(needle))
            }
        }
    }
}
