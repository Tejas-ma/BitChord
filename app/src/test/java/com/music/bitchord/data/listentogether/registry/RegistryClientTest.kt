package com.music.bitchord.data.listentogether.registry

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryClientTest {
    private class FakeClock(var now: Long)

    private val root: JsonObject by lazy {
        val text = javaClass.classLoader.getResourceAsStream("registry-test-vector.json")!!
            .use { it.readBytes().toString(Charsets.UTF_8) }
        Json.parseToJsonElement(text).jsonObject
    }

    private val keys: List<TrustedKey> by lazy {
        root["publicKeys"]!!.jsonObject["keys"]!!.jsonArray.map { element ->
            val obj = element.jsonObject
            TrustedKey(obj["keyId"]!!.jsonPrimitive.content, obj["publicKey"]!!.jsonPrimitive.content)
        }
    }

    private val config = RegistryConfig("https://registry.example.test/servers.signed.json", keys)

    private fun inputBytes(name: String): ByteArray {
        val cases = root["cases"]!!.jsonArray
        val case = cases.first { it.jsonObject["name"]!!.jsonPrimitive.content == name }.jsonObject
        return case["input"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8)
    }

    private fun caseNow(name: String): Long {
        val cases = root["cases"]!!.jsonArray
        return cases.first { it.jsonObject["name"]!!.jsonPrimitive.content == name }.jsonObject["now"]!!
            .jsonPrimitive.longOrNull!!
    }

    private val validBytes by lazy { inputBytes("valid") }
    private val tamperedBytes by lazy { inputBytes("tampered-payload") }

    @Test
    fun `valid refresh saves entries file and seq then a new client uses cache`() = runTest {
        val clock = FakeClock(1_796_083_200_000L)
        val cache = InMemoryRegistryCacheStore()
        var calls = 0
        val client = RegistryClient({ calls++; validBytes }, cache, { config }, { clock.now })
        client.refresh()
        assertEquals(1, calls)
        assertEquals(2, client.entries.value.size)
        assertTrue(client.status.value is RegistryStatus.Ok)
        assertEquals(validBytes.toList(), cache.loadFile()!!.toList())
        assertTrue(cache.loadSeq() > 0L)

        var secondCalls = 0
        val cached = RegistryClient({ secondCalls++; tamperedBytes }, cache, { config }, { clock.now })
        assertEquals(0, secondCalls)
        assertEquals(2, cached.entries.value.size)
        assertTrue(cached.status.value is RegistryStatus.Ok)
    }

    @Test
    fun `tampered fetch keeps the previous cache and entries`() = runTest {
        val clock = FakeClock(1_796_083_200_000L)
        val cache = InMemoryRegistryCacheStore()
        var response = validBytes
        val client = RegistryClient({ response }, cache, { config }, { clock.now })
        client.refresh()
        assertEquals(2, client.entries.value.size)
        val savedSeq = cache.loadSeq()

        response = tamperedBytes
        client.refresh(force = true)
        assertEquals(RegistryStatus.Failed(RegistryVerifier.Reason.SIGNATURE_INVALID), client.status.value)
        assertEquals(2, client.entries.value.size)
        assertEquals(validBytes.toList(), cache.loadFile()!!.toList())
        assertEquals(savedSeq, cache.loadSeq())
    }

    @Test
    fun `unreachable fetch keeps the cache`() = runTest {
        val clock = FakeClock(1_796_083_200_000L)
        val cache = InMemoryRegistryCacheStore()
        var response: ByteArray? = validBytes
        val client = RegistryClient({ response }, cache, { config }, { clock.now })
        client.refresh()
        response = null
        client.refresh(force = true)
        assertEquals(RegistryStatus.Failed(RegistryVerifier.Reason.FETCH_FAILED), client.status.value)
        assertEquals(2, client.entries.value.size)
    }

    @Test
    fun `stale cached file within grace is loaded flagged stale`() {
        val cache = InMemoryRegistryCacheStore(validBytes, 1_796_083_200L)
        val staleNow = caseNow("stale-within-grace")
        val client = RegistryClient({ error("must not fetch") }, cache, { config }, { staleNow })
        assertEquals(2, client.entries.value.size)
        val status = client.status.value as RegistryStatus.Ok
        assertTrue(status.stale)
        assertEquals(1_796_083_200L, status.seq)
    }

    @Test
    fun `cached file past the stale grace is dropped`() {
        val cache = InMemoryRegistryCacheStore(validBytes, 1_796_083_200L)
        val expiredNow = caseNow("expired")
        val client = RegistryClient({ error("must not fetch") }, cache, { config }, { expiredNow })
        assertTrue(client.entries.value.isEmpty())
        assertEquals(RegistryStatus.Failed(RegistryVerifier.Reason.EXPIRED), client.status.value)
    }

    @Test
    fun `tampered cached file is not trusted`() {
        val cache = InMemoryRegistryCacheStore(tamperedBytes, 1_796_083_200L)
        val client = RegistryClient({ error("must not fetch") }, cache, { config }, { 1_796_083_200_000L })
        assertTrue(client.entries.value.isEmpty())
        assertEquals(RegistryStatus.Failed(RegistryVerifier.Reason.SIGNATURE_INVALID), client.status.value)
    }

    @Test
    fun `lower seq after a higher accepted seq is rejected`() = runTest {
        val clock = FakeClock(1_796_083_200_000L)
        val highSeq = 1_796_083_201L
        val cache = InMemoryRegistryCacheStore(initialSeq = highSeq)
        val client = RegistryClient({ validBytes }, cache, { config }, { clock.now })
        client.refresh()
        assertEquals(RegistryStatus.Failed(RegistryVerifier.Reason.SEQ_ROLLBACK), client.status.value)
        assertTrue(client.entries.value.isEmpty())
        assertEquals(highSeq, cache.loadSeq())
    }

    @Test
    fun `oversize fetch is rejected before parsing`() = runTest {
        val clock = FakeClock(1_796_083_200_000L)
        val cache = InMemoryRegistryCacheStore()
        val client = RegistryClient({ ByteArray(300 * 1024) }, cache, { config }, { clock.now })
        client.refresh()
        assertEquals(RegistryStatus.Failed(RegistryVerifier.Reason.FILE_TOO_LARGE), client.status.value)
        assertTrue(client.entries.value.isEmpty())
        assertNull(cache.loadFile())
    }

    @Test
    fun `null or empty config makes no call and stays Off`() = runTest {
        val clock = FakeClock(1_796_083_200_000L)
        var calls = 0
        val off = RegistryClient({ calls++; validBytes }, InMemoryRegistryCacheStore(), { null }, { clock.now })
        off.refresh()
        assertEquals(0, calls)
        assertEquals(RegistryStatus.Off, off.status.value)
        assertEquals(0L, off.lastRefreshAtMs)

        val empty = RegistryClient(
            { calls++; validBytes },
            InMemoryRegistryCacheStore(),
            { RegistryConfig("https://registry.example.test/servers.signed.json", emptyList()) },
            { clock.now },
        )
        empty.refresh()
        assertEquals(0, calls)
        assertEquals(RegistryStatus.Off, empty.status.value)
    }

    @Test
    fun `refresh is limited to once per hour unless forced`() = runTest {
        val clock = FakeClock(1_796_083_200_000L)
        var calls = 0
        val client = RegistryClient({ calls++; validBytes }, InMemoryRegistryCacheStore(), { config }, { clock.now })
        client.refresh()
        assertEquals(1, calls)
        clock.now += RegistryClientOptions.REFRESH_INTERVAL_MS - 1L
        client.refresh()
        assertEquals(1, calls)
        clock.now += 1L
        client.refresh()
        assertEquals(2, calls)
        client.refresh(force = true)
        assertEquals(3, calls)
    }
}
