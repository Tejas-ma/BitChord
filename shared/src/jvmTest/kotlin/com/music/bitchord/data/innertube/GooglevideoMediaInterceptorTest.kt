package com.music.bitchord.data.innertube

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The googlevideo request shape mirrors Prism's media interceptor. */
class GooglevideoMediaInterceptorTest {

    private val streamUrl =
        "https://rr1---sn-test.googlevideo.com/videoplayback?expire=1&itag=137&mime=video%2Fmp4&clen=5000"

    private fun response(request: Request, code: Int, body: ByteArray = byteArrayOf(1, 2, 3)): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("test")
            .body(body.toResponseBody("video/mp4".toMediaType()))
            .build()

    @Test
    fun `a ranged googlevideo GET becomes a POST with range in the query and browser headers`() {
        var seen: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(GooglevideoMediaInterceptor())
            .addInterceptor { chain ->
                seen = chain.request()
                response(chain.request(), 200, ByteArray(100))
            }
            .build()
        val asked = Request.Builder()
            .url(streamUrl)
            .header("Range", "bytes=1000-1999")
            .header("User-Agent", "ExoPlayer")
            .build()
        client.newCall(asked).execute().use { resp ->
            assertEquals(206, resp.code)
            val got = assertNotNull(seen)
            assertEquals("POST", got.method)
            assertEquals("1000-1999", got.url.queryParameter("range"))
            assertNotNull(got.url.queryParameter("rn"))
            assertNull(got.header("Range"))
            assertEquals(GooglevideoMediaInterceptor.DESKTOP_USER_AGENT, got.header("User-Agent"))
            assertEquals("identity", got.header("Accept-Encoding"))
            assertTrue(got.body != null)
        }
    }

    @Test
    fun `a request past clen gets 416 without hitting the network`() {
        var calls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor(GooglevideoMediaInterceptor())
            .addInterceptor { chain -> calls++; response(chain.request(), 200) }
            .build()
        val asked = Request.Builder()
            .url(streamUrl)
            .header("Range", "bytes=6000-")
            .build()
        client.newCall(asked).execute().use { resp ->
            assertEquals(416, resp.code)
            assertEquals("bytes */5000", resp.header("Content-Range"))
        }
        assertEquals(0, calls)
    }

    @Test
    fun `a server busy answer is retried with a fresh rn`() {
        var calls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor(GooglevideoMediaInterceptor(busyPausesMs = listOf(0L)))
            .addInterceptor { chain ->
                calls++
                response(chain.request(), if (calls == 1) 503 else 200, ByteArray(10))
            }
            .build()
        val asked = Request.Builder().url(streamUrl).header("Range", "bytes=0-9").build()
        client.newCall(asked).execute().use { resp ->
            assertEquals(206, resp.code)
        }
        assertEquals(2, calls)
    }

    @Test
    fun `a non googlevideo URL is left alone`() {
        var seen: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(GooglevideoMediaInterceptor())
            .addInterceptor { chain ->
                seen = chain.request()
                response(chain.request(), 200)
            }
            .build()
        val asked = Request.Builder().url("https://example.com/audio.m4a").header("Range", "bytes=0-3").build()
        client.newCall(asked).execute().use { resp -> assertEquals(200, resp.code) }
        assertEquals("GET", seen?.method)
        assertEquals("bytes=0-3", seen?.header("Range"))
    }
}
