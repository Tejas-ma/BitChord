package com.music.bitchord.data.listentogether.servers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerEntryTest {
    private fun valid(raw: String, allowCleartext: Boolean = false): String {
        val result = ServerAddress.normalize(raw, allowCleartext)
        assertTrue("expected valid: $raw", result is ServerAddressResult.Valid)
        return (result as ServerAddressResult.Valid).address
    }

    private fun invalid(raw: String, allowCleartext: Boolean = false) {
        val result = ServerAddress.normalize(raw, allowCleartext)
        assertTrue("expected invalid: $raw", result is ServerAddressResult.Invalid)
    }

    @Test
    fun `https address is accepted and normalised`() {
        assertEquals("https://example.com", valid("https://Example.COM/"))
        assertEquals("https://example.com", valid("HTTPS://EXAMPLE.COM"))
        assertEquals("https://example.com", valid("https://example.com:443"))
        assertEquals("https://example.com:8443/path", valid("https://example.com:8443/path/"))
        assertEquals("https://example.com", valid("example.com"))
    }

    @Test
    fun `http is rejected unless cleartext is allowed`() {
        invalid("http://example.com")
        assertEquals("http://example.com", valid("http://example.com", allowCleartext = true))
        assertEquals("http://example.com", valid("http://example.com:80", allowCleartext = true))
    }

    @Test
    fun `userinfo query fragment and junk are rejected`() {
        invalid("https://user@example.com")
        invalid("https://user:pass@example.com")
        invalid("https://example.com?x=1")
        invalid("https://example.com#frag")
        invalid("")
        invalid("   ")
        invalid("https://")
        invalid("https://exa mple.com")
        invalid("https://example.com:99999")
        invalid("ftp://example.com")
        invalid("not a server")
    }

    @Test
    fun `entry id is eight hex characters and toString hides address`() {
        val first = ServerEntry.create("My server", "https://example.com")
        val second = ServerEntry.create("Other", "https://other.example")
        assertTrue(Regex("[0-9a-f]{8}").matches(first.id))
        assertNotEquals(first.id, second.id)
        assertEquals("My server", first.toString())
        assertFalse(first.toString().contains("example.com"))
    }
}
