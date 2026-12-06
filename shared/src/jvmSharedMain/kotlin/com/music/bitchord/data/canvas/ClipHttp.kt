package com.music.bitchord.data.canvas

import com.music.bitchord.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream

/**
 * What a clip request came back with.
 *
 * [bytes] is capped at the caller's limit rather than the server's — googlevideo
 * ignores a `Range` header for some clients, and a highlight loop must never
 * turn into a whole-video download because a host answered 200 instead of 206.
 */
class ClipHttpResponse(
    val status: Int,
    val bytes: ByteArray,
    /** The complete object's size, when the answer said so. */
    val totalBytes: Long? = null,
)

/**
 * The only network primitive the highlight pipeline needs: one bounded GET.
 *
 * Kept behind an interface so the pipeline has no opinion about the transport.
 * Both apps use [OkHttpClipHttp] — the shared client, so requests stay on the
 * same connection pool as the rest of the app — but tests can pass a table of
 * canned byte ranges instead.
 */
interface ClipHttp {
    /**
     * GET [url], optionally asking for only [range], reading at most [maxBytes].
     * Returns null for a transport failure; a non-2xx is returned with its status
     * so the caller can tell "the URL expired" from "the network is down".
     */
    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        range: LongRange? = null,
        maxBytes: Int = DEFAULT_MAX_BYTES,
    ): ClipHttpResponse?

    companion object {
        /** Half a megabyte is several hundred storyboard tiles or a whole clip's init data. */
        const val DEFAULT_MAX_BYTES: Int = 512 * 1024

        const val UA: String =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
    }
}

/** The app's shared OkHttp transport, asked for a bounded number of bytes. */
object OkHttpClipHttp : ClipHttp {

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        range: LongRange?,
        maxBytes: Int,
    ): ClipHttpResponse? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", ClipHttp.UA)
                .apply {
                    headers.forEach { (name, value) -> header(name, value) }
                    range?.let { header("Range", "bytes=${it.first}-${it.last}") }
                }
                .build()
            Http.client.newCall(request).execute().use { response ->
                val body = response.body ?: return@use null
                val source = body.source()
                val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
                val buffer = ByteArray(64 * 1024)
                while (out.size() < maxBytes) {
                    val read = source.read(buffer, 0, minOf(buffer.size, maxBytes - out.size()))
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                }
                val total = response.header("Content-Range")
                    ?.substringAfterLast('/')
                    ?.toLongOrNull()
                    ?: response.body?.contentLength()?.takeIf { it >= 0 }
                ClipHttpResponse(response.code, out.toByteArray(), total)
            }
        }.getOrNull()
    }
}
