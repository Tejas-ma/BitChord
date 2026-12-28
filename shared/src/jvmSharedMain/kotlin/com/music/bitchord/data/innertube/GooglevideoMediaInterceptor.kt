package com.music.bitchord.data.innertube

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.atomic.AtomicInteger

/**
 * Makes a googlevideo media fetch look like NewPipe's own: the requests that
 * minted the URL expect a POST with the byte range in the `range` query
 * parameter, a fresh `rn`, `Accept-Encoding: identity` and the client's own
 * User-Agent (the visionOS client's for a visionOS link; the desktop web
 * client's otherwise). Web streaming links also carry the browser headers
 * googlevideo checks.
 *
 * This mirrors the relevant part of Prism's `YouTubeStreamInterceptor`
 * (https://github.com/Yigder/Prism, GPL-3.0). Without it an ExoPlayer GET with
 * only a `Range` header can be throttled or refused with HTTP 403, which is
 * what made music videos show as unavailable.
 *
 * 5xx answers are retried twice after short pauses; a 403 is not retried, as
 * the same refused link stays refused and a fresh one is needed.
 */
class GooglevideoMediaInterceptor(
    private val desktopUa: String = DESKTOP_USER_AGENT,
    private val busyPausesMs: List<Long> = BUSY_PAUSES_MS,
) : Interceptor {

    private val requestNumber = AtomicInteger(0)

    private fun isStream(url: HttpUrl) =
        url.host.endsWith("googlevideo.com") && url.encodedPath.startsWith("/videoplayback")

    private fun serverBusy(code: Int) = code in 500..599

    private fun pauseFor(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw java.io.InterruptedIOException("cancelled while waiting to ask the server again")
        }
    }

    /** The POST googlevideo expects, for bytes [from]..[to] (open-ended when [to] is null). */
    private fun streamRequest(base: Request, from: Long, to: Long?, ranged: Boolean): Request {
        val url = base.url
        val newUrl = url.newBuilder().setQueryParameter("rn", requestNumber.incrementAndGet().toString())
        if (ranged) newUrl.setQueryParameter("range", "$from-${to ?: ""}")
        val full = url.toString()
        val builder = base.newBuilder()
            .url(newUrl.build())
            .removeHeader("Range")
            .post(byteArrayOf(0x78, 0).toRequestBody(null))
            .header("Accept-Encoding", "identity")
            .header(
                "User-Agent",
                if (YoutubeParsingHelper.isVisionOsStreamingUrl(full)) {
                    YoutubeParsingHelper.getVisionOsUserAgent(null)
                } else {
                    desktopUa
                },
            )
        if (YoutubeParsingHelper.isWebStreamingUrl(full)) {
            builder.header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .header("Sec-Fetch-Dest", "empty")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Site", "cross-site")
        }
        return builder.build()
    }

    private fun renumbered(request: Request): Request =
        request.newBuilder()
            .url(
                request.url.newBuilder()
                    .setQueryParameter("rn", requestNumber.incrementAndGet().toString())
                    .build(),
            )
            .build()

    private inline fun whileBusy(first: Response, again: () -> Response): Response {
        var resp = first
        for (pause in busyPausesMs) {
            if (!serverBusy(resp.code)) return resp
            resp.close()
            pauseFor(pause)
            resp = again()
        }
        return resp
    }

    private fun withRetry(request: Request, send: (Request) -> Response): Response =
        whileBusy(send(request)) { send(renumbered(request)) }

    override fun intercept(chain: Interceptor.Chain): Response {
        val asked = chain.request()
        if (!isStream(asked.url)) return chain.proceed(asked)
        val send: (Request) -> Response = chain::proceed
        if (asked.url.queryParameter("range") != null) {
            return withRetry(streamRequest(asked, 0, null, false), send)
        }
        val m = asked.header("Range")?.let { RANGE.find(it) }
        val start = m?.groupValues?.get(1)?.toLong() ?: 0L
        val clen = asked.url.queryParameter("clen")?.toLongOrNull()
        val end = m?.groupValues?.get(2)?.toLongOrNull()?.let { e ->
            clen?.let { minOf(e, it - 1) } ?: e
        } ?: clen?.minus(1)
        if (m != null && clen != null && start >= clen) {
            return Response.Builder()
                .request(asked)
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(416)
                .message("Range Not Satisfiable")
                .header("Content-Range", "bytes */$clen")
                .body(ByteArray(0).toResponseBody(null))
                .build()
        }
        val translated = m != null && !(start == 0L && m.groupValues[2].isEmpty())
        val resp = withRetry(
            streamRequest(asked, start, m?.groupValues?.get(2)?.toLongOrNull(), translated),
            send,
        )
        if (translated && resp.code == 200) {
            val len = resp.header("Content-Length")?.toLongOrNull()
            val rb = resp.newBuilder().code(206).message("Partial Content")
            if (len != null) rb.header("Content-Range", "bytes $start-${start + len - 1}/${clen ?: "*"}")
            return rb.build()
        }
        return resp
    }

    companion object {
        val BUSY_PAUSES_MS = listOf(300L, 900L)

        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

        private val RANGE = Regex("bytes=(\\d+)-(\\d*)")
    }
}
