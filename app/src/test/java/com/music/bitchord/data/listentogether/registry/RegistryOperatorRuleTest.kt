package com.music.bitchord.data.listentogether.registry

import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryOperatorRuleTest {
    private fun entry(id: String, tier: String, operator: String, address: String): String =
        """{"id":"$id","label":"L $id","address":"$address","region":"global","tier":"$tier","status":"active","operator":"$operator"}"""

    private fun signed(payloadText: String): Pair<ByteArray, TrustedKey> {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        val pair = gen.generateKeyPair()
        val payloadBytes = payloadText.toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(pair.private)
        signer.update(payloadBytes)
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val payload = encoder.encodeToString(payloadBytes)
        val sig = encoder.encodeToString(signer.sign())
        val file = """{"keyId":"test-k1","payload":"$payload","sig":"$sig"}""".toByteArray(Charsets.UTF_8)
        val key = TrustedKey("test-k1", Base64.getEncoder().encodeToString(pair.public.encoded))
        return file to key
    }

    private fun entries(result: VerifyResult.Valid): List<RegistryServer> = result.servers

    @Test
    fun `official entries have no per-operator limit and community is capped at two active`() {
        val servers = listOf(
            entry("official-1", "official", "same-op", "https://o1.example"),
            entry("official-2", "official", "same-op", "https://o2.example"),
            entry("official-3", "official", "same-op", "https://o3.example"),
            entry("community-1", "community", "same-op", "https://c1.example"),
            entry("community-2", "community", "same-op", "https://c2.example"),
            entry("community-3", "community", "same-op", "https://c3.example"),
            entry("community-4", "community", "other-op", "https://c4.example"),
        )
        val payload = """{"v":1,"seq":100,"issuedAtMs":1000,"expiresAtMs":9000000000000,"servers":[${servers.joinToString(",")}]}"""
        val (file, key) = signed(payload)
        val result = RegistryVerifier.verify(file, listOf(key), 2_000L, 0L)
        assertTrue(result is VerifyResult.Valid)
        result as VerifyResult.Valid
        val ids = entries(result).map { it.id }
        assertEquals(
            listOf("official-1", "official-2", "official-3", "community-1", "community-2", "community-4"),
            ids,
        )
        assertEquals(1, result.skippedCount)
    }
}
