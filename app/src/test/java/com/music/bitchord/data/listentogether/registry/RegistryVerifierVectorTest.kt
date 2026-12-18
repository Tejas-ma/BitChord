package com.music.bitchord.data.listentogether.registry

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs docs/registry-test-vector.json from listen-hub tag v0.1.0, commit 9c5bbbad83fb0a9af4433e116e7a5619d2d5634a. */
class RegistryVerifierVectorTest {
    private fun vector(): JsonObject {
        val stream = javaClass.classLoader.getResourceAsStream("registry-test-vector.json")
            ?: error("registry-test-vector.json fixture is missing")
        val text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun keys(root: JsonObject): List<TrustedKey> =
        root["publicKeys"]!!.jsonObject["keys"]!!.jsonArray.map { element ->
            val obj = element.jsonObject
            TrustedKey(obj["keyId"]!!.jsonPrimitive.content, obj["publicKey"]!!.jsonPrimitive.content)
        }

    private fun caseInput(case: JsonObject): ByteArray {
        val generator = case["generator"]?.jsonPrimitive?.content
        if (generator == "oversize") return ByteArray(300 * 1024) { 'x'.code.toByte() }
        return case["input"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8)
    }

    @Test
    fun `every vector case has its expected outcome`() {
        val root = vector()
        val trusted = keys(root)
        val cases = root["cases"]!!.jsonArray
        assertTrue("vector cases missing", cases.isNotEmpty())
        for (element in cases) {
            val case = element.jsonObject
            val name = case["name"]!!.jsonPrimitive.content
            val now = case["now"]!!.jsonPrimitive.longOrNull!!
            val minSeq = case["minSeq"]!!.jsonPrimitive.longOrNull!!
            val expect = case["expect"]!!.jsonObject
            val result = RegistryVerifier.verify(caseInput(case), trusted, now, minSeq)
            val ok = expect["ok"]!!.jsonPrimitive.booleanOrNull!!
            if (ok) {
                assertTrue("$name expected valid but was $result", result is VerifyResult.Valid)
                result as VerifyResult.Valid
                assertEquals("$name servers", expect["servers"]!!.jsonPrimitive.intOrNull, result.servers.size)
                assertEquals("$name skipped", expect["skipped"]!!.jsonPrimitive.intOrNull, result.skippedCount)
                assertEquals("$name stale", expect["stale"]!!.jsonPrimitive.booleanOrNull, result.stale)
            } else {
                assertTrue("$name expected rejected but was $result", result is VerifyResult.Rejected)
                result as VerifyResult.Rejected
                assertEquals("$name reason", expect["error"]!!.jsonPrimitive.content, result.reason.wire)
            }
        }
    }
}
