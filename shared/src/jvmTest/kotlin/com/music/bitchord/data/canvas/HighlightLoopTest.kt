package com.music.bitchord.data.canvas

import com.music.bitchord.data.canvas.discover.StoryboardDecoder
import com.music.bitchord.data.canvas.fetch.ClipFetcher
import com.music.bitchord.data.canvas.store.ClipRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

/**
 * What [HighlightLoop] does about a remembered miss.
 *
 * Only the scored pipeline writes a miss, and a miss says "this storyboard
 * gave nothing" — not "this video has no most-replayed curve". The curve path
 * writes no negative answer and its curve is disk-cached, so a remembered miss
 * is still worth one cheap attempt at that window before it is stood on.
 * These tests hold that retry down without a network or a decoder.
 */
class HighlightLoopTest {

    private val videoId = "abcdefghijk"

    private fun repository(): ClipRepository =
        ClipRepository(
            Files.createTempDirectory("highlight-miss").toFile(),
            negativeTtlMs = 10_000,
            clock = { 0L },
        )

    private fun loop(
        repository: ClipRepository,
        http: ClipHttp = CannedHttp(mp4()),
        finalize: suspend (ByteArray, Long, Long) -> ByteArray? = { bytes, _, _ -> bytes },
        hintStart: suspend (String) -> Long? = { null },
    ): HighlightLoop = HighlightLoop(
        repository = repository,
        decoder = StoryboardDecoder { null },
        http = http,
        streamFor = { ClipFetcher.VideoSource("https://example.test/video") },
        hintStartMs = hintStart,
        finalize = finalize,
        log = {},
    )

    @Test
    fun `a remembered miss still tries the curve and keeps what it finds`() = runBlocking {
        val repository = repository()
        repository.saveMiss(videoId)
        var curves = 0

        val clip = loop(repository, hintStart = { curves++; 20_000L }).find(videoId)

        assertNotNull(clip)
        assertTrue(clip!!.found)
        assertEquals("the curve is asked exactly once", 1, curves)
        assertTrue("the clip replaces the remembered miss", repository.get(videoId)!!.found)
    }

    @Test
    fun `a remembered miss with no curve gives up without scoring`() = runBlocking {
        val repository = repository()
        repository.saveMiss(videoId)
        val http = CannedHttp(mp4())

        assertNull(loop(repository, http).find(videoId))

        assertEquals("the scored pipeline is not reached", 0, http.requests)
        assertFalse("the miss is left in place", repository.get(videoId)!!.found)
    }

    @Test
    fun `a cut the finalizer declines is no loop and no remembered miss`() = runBlocking {
        val repository = repository()

        val clip = loop(repository, finalize = { _, _, _ -> null }, hintStart = { 20_000L })
            .find(videoId)

        assertNull(clip)
        assertNull("a remux failure says nothing about the track", repository.get(videoId))
    }

    @Test
    fun `a remembered clip is answered without asking the curve`() = runBlocking {
        val repository = repository()
        repository.saveHit(videoId, ByteArray(1024) { 1 }, 1_000, 16_000)
        val http = CannedHttp(mp4())
        var curves = 0

        val clip = loop(repository, http) { curves++; 20_000L }.find(videoId)

        assertTrue(clip!!.found)
        assertEquals(0, curves)
        assertEquals(0, http.requests)
    }

    @Test
    fun `a prefetch and a foreground find for the same video share one run`() = runBlocking {
        val repository = repository()
        var resolves = 0
        val loop = HighlightLoop(
            repository = repository,
            decoder = StoryboardDecoder { null },
            http = CannedHttp(mp4()),
            streamFor = {
                resolves++
                delay(100)
                ClipFetcher.VideoSource("https://example.test/video")
            },
            hintStartMs = { 20_000L },
            finalize = { bytes, _, _ -> bytes },
            log = {},
        )

        val clip = coroutineScope {
            val prefetch = async(Dispatchers.Default) { loop.prefetch(videoId) }
            val search = async(Dispatchers.Default) { loop.find(videoId) }
            prefetch.await()
            search.await()
        }

        assertNotNull(clip)
        assertTrue(clip!!.found)
        assertEquals("one stream resolve for two callers", 1, resolves)
    }

    @Test
    fun `an unscorable video is cut at the fallback window, not remembered as a miss`() = runBlocking {
        val repository = repository()
        val logs = mutableListOf<String>()
        val loop = HighlightLoop(
            repository = repository,
            // No still decodes, so the scorer has nothing to accept.
            decoder = StoryboardDecoder { null },
            http = WatchPageHttp(mp4(), watchPage()),
            streamFor = { ClipFetcher.VideoSource("https://example.test/video") },
            log = { logs += it },
        )

        val clip = loop.find(videoId)

        assertNotNull("a guessed window is still a loop: $logs", clip)
        assertTrue(clip!!.found)
        assertTrue(
            "the fallback is the 30% mark, clamped like the heatmap: $logs",
            logs.any { it.startsWith("canvas: fallback window 5s-20s (no scorable window)") },
        )
        assertTrue("a real cut is remembered", repository.get(videoId)!!.found)
    }

    /** A watch page whose storyboard has one coarse level and no decodable stills. */
    private fun watchPage(): String {
        // At least two levels: the parser refuses a template with one.
        val spec = "https://i.ytimg.com/sb/abc/storyboard3_L\$L/\$N.jpg" +
            "|48#27#100#10#10#0#default#rsAAA" +
            "|80#45#100#10#10#2000#M\$M#rsBBB"
        val json = "{\"playabilityStatus\":{\"status\":\"OK\"}," +
            "\"videoDetails\":{\"lengthSeconds\":\"40\",\"title\":\"t\"}," +
            "\"storyboards\":{\"playerStoryboardSpecRenderer\":{\"spec\":\"$spec\"}}}"
        return "<html><script>var ytInitialPlayerResponse = $json;</script></html>"
    }

    /** Serves a watch page for the watch URL and MP4 bytes by range for everything else. */
    private class WatchPageHttp(private val body: ByteArray, private val page: String) : ClipHttp {

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            range: LongRange?,
            maxBytes: Int,
        ): ClipHttpResponse? {
            if (url.contains("youtube.com/watch")) {
                return ClipHttpResponse(200, page.toByteArray())
            }
            val from = (range?.first ?: 0L).coerceAtMost(body.size.toLong()).toInt()
            val to = (range?.last?.plus(1) ?: body.size.toLong())
                .coerceAtMost(body.size.toLong())
                .toInt()
            if (to <= from) return null
            return ClipHttpResponse(206, body.copyOfRange(from, to))
        }
    }

    /** A fragmented MP4: ftyp, a sidx of four-second entries, then their bytes. */
    private fun mp4(segments: Int = 8): ByteArray {
        val ftypSize = 16
        val sidxSize = 32 + segments * 12
        val buffer = ByteBuffer.allocate(ftypSize + sidxSize + segments * 4_000)
            .order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(ftypSize).put("ftyp".toByteArray()).put("isom".toByteArray()).putInt(512)
        buffer.putInt(sidxSize).put("sidx".toByteArray())
        buffer.put(0).put(byteArrayOf(0, 0, 0))
        buffer.putInt(1)      // reference id
        buffer.putInt(1000)   // timescale
        buffer.putInt(0)      // earliest presentation time
        buffer.putInt(0)      // first offset
        buffer.putShort(0)    // reserved
        buffer.putShort(segments.toShort())
        repeat(segments) {
            buffer.putInt(4_000)  // referenced size
            buffer.putInt(4_000)  // duration, in timescale units
            buffer.putInt(0)      // SAP
        }
        repeat(segments * 4_000) { buffer.put(1) }
        return buffer.array()
    }

    /** Serves [body] by byte range, and counts what was asked for. */
    private class CannedHttp(private val body: ByteArray) : ClipHttp {

        var requests = 0

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            range: LongRange?,
            maxBytes: Int,
        ): ClipHttpResponse? {
            requests++
            val from = (range?.first ?: 0L).coerceAtMost(body.size.toLong()).toInt()
            val to = (range?.last?.plus(1) ?: body.size.toLong())
                .coerceAtMost(body.size.toLong())
                .toInt()
            if (to <= from) return null
            return ClipHttpResponse(206, body.copyOfRange(from, to))
        }
    }
}
