package com.music.bitchord.data.listentogether.registry

import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryDefaultsTest {
    private val url = "https://raw.githubusercontent.com/yubnrl1234-commits/Listen-hub-/registry-data/servers.signed.json"
    private val publicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEAJeEu6DXoYgSAytkhabJv0d/IGwOnUAB7/xWubivCP+cpKoc5IBD1QMxX9/w7xc9obRMHWCwC2wE5aZ2+rYajw=="
    private val testPublicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwZjE6fqrgYMnOslEvAGMJVjIwgWM+Xc34SSK2xpmGNEAfEYnfeMSPsBZQX9Ud9sOp6cPhAz7y/dbCWzWh8qtLQ=="

    private fun examplePublicKey(): String {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        return Base64.getEncoder().encodeToString(gen.generateKeyPair().public.encoded)
    }

    private fun signedFile(privateKey: java.security.PrivateKey, keyId: String, payloadText: String): ByteArray {
        val payloadBytes = payloadText.toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey)
        signer.update(payloadBytes)
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val payload = encoder.encodeToString(payloadBytes)
        val sig = encoder.encodeToString(signer.sign())
        return """{"keyId":"$keyId","payload":"$payload","sig":"$sig"}""".toByteArray(Charsets.UTF_8)
    }

    @Test
    fun `defaults return a config with the approved public values`() {
        val config = RegistryDefaults.config()
        assertNotNull(config)
        config!!
        assertEquals(url, config.url)
        assertEquals(1, config.keys.size)
        assertEquals("k1", config.keys.single().keyId)
        assertEquals(publicKey, config.keys.single().publicKey)
    }

    @Test
    fun `blank url or missing key returns null`() {
        assertNull(RegistryDefaults.config("", "k1", publicKey))
        assertNull(RegistryDefaults.config("   ", "k1", publicKey))
        assertNull(RegistryDefaults.config(url, "", publicKey))
        assertNull(RegistryDefaults.config(url, "k1", ""))
    }

    @Test
    fun `public key is strict base64 91 byte P-256 SPKI and a shortened copy is rejected`() {
        val decoded = Base64.getDecoder().decode(publicKey)
        assertEquals(91, decoded.size)
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decoded))
        assertNotNull(RegistryDefaults.config(url, "k1", publicKey))

        val shortened = publicKey.removeSuffix("==").dropLast(1) + "=="
        assertNull(RegistryDefaults.config(url, "k1", shortened))
        val oneCharRemoved = publicKey.dropLast(3) + "=="
        assertNull(RegistryDefaults.config(url, "k1", oneCharRemoved))
    }

    @Test
    fun `public values appear only in RegistryDefaults and no private key marker exists`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java"), File("../app/src/main/java"))
            .first { it.isDirectory }
        val hits = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            if (text.contains(url) || text.contains(publicKey) || text.contains("\"k1\"")) {
                hits += file.name
            }
        }
        assertEquals(listOf("RegistryDefaults.kt"), hits)

        val defaults = root.walkTopDown().first { it.isFile && it.name == "RegistryDefaults.kt" }.readText()
        assertFalse(defaults.contains("PRIVATE"))
        assertFalse(defaults.contains("privateKey"))
        assertFalse(defaults.contains("PRIVATE KEY"))
    }

    @Test
    fun `client built from defaults accepts the test key only when it is trusted`() = runTest {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        val testPair = gen.generateKeyPair()
        val testKeyText = Base64.getEncoder().encodeToString(testPair.public.encoded)
        val payload = """{"v":1,"seq":100,"issuedAtMs":1000000,"expiresAtMs":9000000000000,"servers":[]}"""
        val bytes = signedFile(testPair.private, "test-k1", payload)
        val now = 2_000_000L

        val trusted = RegistryDefaults.config(url, "test-k1", testKeyText)
        assertNotNull(trusted)
        val okClient = RegistryClient(
            { bytes },
            InMemoryRegistryCacheStore(),
            { trusted },
            { now },
        )
        okClient.refresh()
        assertTrue(okClient.status.value is RegistryStatus.Ok)

        // The real defaults trust only the real key, so the test key is unknown.
        val real = RegistryDefaults.config()
        val unknownClient = RegistryClient(
            { bytes },
            InMemoryRegistryCacheStore(),
            { real },
            { now },
        )
        unknownClient.refresh()
        assertEquals(RegistryStatus.Failed(RegistryVerifier.Reason.UNKNOWN_KEY), unknownClient.status.value)

        // Same key id, different key: the signature is invalid.
        val otherKeyText = examplePublicKey()
        val wrongKey = RegistryDefaults.config(url, "test-k1", otherKeyText)
        val wrongClient = RegistryClient(
            { bytes },
            InMemoryRegistryCacheStore(),
            { wrongKey },
            { now },
        )
        wrongClient.refresh()
        assertEquals(RegistryStatus.Failed(RegistryVerifier.Reason.SIGNATURE_INVALID), wrongClient.status.value)
    }
}
