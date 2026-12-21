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

import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryDefaultsClientTest {

    private val root = RegistryTestSigning.vector()
    private val testKeyId = RegistryTestSigning.vectorKeyId(root)
    private val testPublicKey = RegistryTestSigning.vectorPublicKey(root)

    private fun testConfig(): RegistryConfig = RegistryDefaults.config(
        url = "https://registry.example.test/servers.signed.json",
        keyId = testKeyId,
        publicKey = testPublicKey,
    )!!

    private fun vectorBytes(): ByteArray = root["envelope"]!!.let { envelope ->
        envelope.toString().toByteArray(Charsets.UTF_8)
    }

    @Test
    fun `a list signed with the trusted test key is accepted`() = runTest {
        val cache = InMemoryRegistryCacheStore()
        val client = RegistryClient({ vectorBytes() }, cache, { testConfig() }, { 1_796_083_200_000L })
        client.refresh()
        assertTrue("status was ${client.status.value}", client.status.value is RegistryStatus.Ok)
        assertEquals(2, client.entries.value.size)
    }

    @Test
    fun `the shipped key does not trust the test key`() = runTest {
        val cache = InMemoryRegistryCacheStore()
        val client = RegistryClient({ vectorBytes() }, cache, { RegistryDefaults.config() }, { 1_796_083_200_000L })
        client.refresh()
        assertEquals(
            RegistryStatus.Failed(RegistryVerifier.Reason.UNKNOWN_KEY),
            client.status.value,
        )
        assertTrue(client.entries.value.isEmpty())
    }

    @Test
    fun `a list signed by another key is rejected`() = runTest {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val privateBase64 = Base64.getEncoder().encodeToString(pair.private.encoded)
        val bytes = RegistryTestSigning.envelope(
            RegistryTestSigning.payload(listOf(RegistryTestSigning.server("one"))),
            privateBase64,
            testKeyId,
        )
        val cache = InMemoryRegistryCacheStore()
        val client = RegistryClient({ bytes }, cache, { testConfig() }, { 1_796_083_200_000L })
        client.refresh()
        assertEquals(
            RegistryStatus.Failed(RegistryVerifier.Reason.SIGNATURE_INVALID),
            client.status.value,
        )
        assertTrue(client.entries.value.isEmpty())
    }

    @Test
    fun `a signed list built by hand verifies with the same trusted key`() {
        val signed = RegistryTestSigning.envelope(
            RegistryTestSigning.payload(
                listOf(
                    RegistryTestSigning.server("official-1"),
                    RegistryTestSigning.server("community-1", tier = "community"),
                ),
            ),
            RegistryTestSigning.vectorPrivateKey(root),
            testKeyId,
        )
        val result = RegistryVerifier.verify(signed, testConfig().keys, 1_796_083_200_000L, 0L)
        assertTrue("result was $result", result is VerifyResult.Valid)
        assertEquals(2, (result as VerifyResult.Valid).servers.size)
    }
}
