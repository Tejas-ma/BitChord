package com.music.bitchord.data.listentogether.registry

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.net.URI

/**
 * Builds the registry fetch adapter from the app's existing HTTP client.
 * It derives a no-redirect client, accepts https URLs only, times out after
 * ten seconds, and stops reading at 256 KB so an oversize file is rejected.
 */
fun registryFetch(base: HttpClient): suspend (String) -> ByteArray? {
    val client = base.config { followRedirects = false }
    return fetch@{ url ->
        val uri = runCatching { URI(url) }.getOrNull()
        if (uri == null || !uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) {
            return@fetch null
        }
        val response = try {
            client.get(url) {
                timeout {
                    requestTimeoutMillis = 10_000L
                    connectTimeoutMillis = 10_000L
                    socketTimeoutMillis = 10_000L
                }
            }
        } catch (_: Exception) {
            return@fetch null
        }
        val code = response.status.value
        if (code !in 200..299) return@fetch null

        val channel = response.bodyAsChannel()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        val cap = RegistryVerifier.MAX_FILE_BYTES
        while (out.size() < cap) {
            val room = cap - out.size()
            val read = channel.readAvailable(buffer, 0, minOf(buffer.size, room))
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
        out.toByteArray()
    }
}
