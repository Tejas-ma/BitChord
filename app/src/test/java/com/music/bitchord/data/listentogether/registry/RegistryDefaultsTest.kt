/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.registry

import com.music.bitchord.data.listentogether.keyshare.KeyShareCrypto
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryDefaultsTest {

    private val root = RegistryTestSigning.vector()

    @Test
    fun `the owner values make one config with one trusted key`() {
        val config = RegistryDefaults.config()
        assertNotNull(config)
        assertEquals(RegistryDefaults.REGISTRY_URL, config!!.url)
        assertTrue(config.url.startsWith("https://raw.githubusercontent.com/"))
        assertEquals(1, config.keys.size)
        assertEquals("k1", config.keys[0].keyId)
        assertEquals(RegistryDefaults.PUBLIC_KEY_BASE64, config.keys[0].publicKey)
    }

    @Test
    fun `a blank url or no key turns the registry off`() {
        assertNull(RegistryDefaults.config(url = "   "))
        assertNull(RegistryDefaults.config(url = ""))
        assertNull(RegistryDefaults.config(publicKey = ""))
        assertNull(RegistryDefaults.config(publicKey = "  "))
        assertNull(RegistryDefaults.config(keyId = ""))
        assertNotNull(RegistryDefaults.config(url = "https://registry.example.test/servers.signed.json"))
    }

    @Test
    fun `the public key is 91 bytes and a point on P-256`() {
        val der = Base64.getDecoder().decode(RegistryDefaults.PUBLIC_KEY_BASE64)
        assertEquals(91, der.size)
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der)) as ECPublicKey
        assertEquals(
            BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF", 16),
            (key.params.curve.field as ECFieldFp).p,
        )
        val point = key.w
        val uncompressed = ByteArray(65)
        uncompressed[0] = 0x04
        System.arraycopy(bytes(point.affineX), 0, uncompressed, 1, 32)
        System.arraycopy(bytes(point.affineY), 0, uncompressed, 33, 32)
        assertTrue(KeyShareCrypto.isValidPublicKey(uncompressed))
    }

    @Test
    fun `a public key with one character removed is rejected`() {
        val broken = RegistryDefaults.PUBLIC_KEY_BASE64.dropLast(1)
        val signed = RegistryTestSigning.envelope(
            RegistryTestSigning.payload(listOf(RegistryTestSigning.server("one"))),
            RegistryTestSigning.vectorPrivateKey(root),
            RegistryTestSigning.vectorKeyId(root),
        )
        val result = RegistryVerifier.verify(
            signed,
            listOf(TrustedKey(RegistryTestSigning.vectorKeyId(root), broken)),
            1_796_083_200_000L,
            0L,
        )
        assertEquals(VerifyResult.Rejected(RegistryVerifier.Reason.SIGNATURE_INVALID), result)
    }

    @Test
    fun `the owner values appear in no other main source file`() {
        val values = listOf(RegistryDefaults.REGISTRY_URL, RegistryDefaults.PUBLIC_KEY_BASE64)
        val files = mainSources()
        assertTrue("no main sources found", files.size > 100)
        val offenders = files.filter { file ->
            val text = file.readText()
            values.any { text.contains(it) }
        }
        assertEquals(
            listOf("RegistryDefaults.kt"),
            offenders.map { it.name },
        )
    }

    @Test
    fun `no private key material is in the defaults file`() {
        val file = mainSources().first { it.name == "RegistryDefaults.kt" }
        val text = file.readText()
        assertFalse(text.contains("PRIVATE KEY"))
        assertFalse(text.contains("privateKey"))
        assertFalse(text.contains("PKCS8"))
        assertTrue(text.contains(RegistryDefaults.REGISTRY_URL))
    }

    private fun mainSources(): List<File> = File("src/main/java").walkTopDown()
        .filter { it.isFile && it.name.endsWith(".kt") }
        .toList()
        .ifEmpty {
            File("app/src/main/java").walkTopDown()
                .filter { it.isFile && it.name.endsWith(".kt") }
                .toList()
        }

    private fun bytes(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        val start = if (raw.size > 32) raw.size - 32 else 0
        val length = minOf(raw.size, 32)
        System.arraycopy(raw, start, out, 32 - length, length)
        return out
    }
}
