package com.music.bitchord.data.canvas

import com.music.bitchord.data.canvas.discover.FrameScorer
import com.music.bitchord.data.canvas.discover.LumaFrame
import com.music.bitchord.data.canvas.discover.StoryboardParser
import com.music.bitchord.data.canvas.fetch.Mp4Sidx
import com.music.bitchord.data.canvas.policy.CanvasPolicy
import com.music.bitchord.data.canvas.policy.CanvasPolicyInput
import com.music.bitchord.data.canvas.refine.LoopRefiner
import com.music.bitchord.data.canvas.store.ClipRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.sin

/**
 * The highlight pipeline's decisions, checked without a network or a decoder:
 * the storyboard format, what counts as a loopable window, the flash and fade
 * rejections, the SIDX arithmetic an exact byte range depends on, and the
 * cache's negative answers.
 */
class HighlightPipelineTest {

    // ── Storyboard ──────────────────────────────────────────────────────

    private val spec =
        "https://i.ytimg.com/sb/abc/storyboard3_L\$L/\$N.jpg?sqp=sig" +
            "|48#27#100#10#10#0#default#rsAAA" +
            "|80#45#95#10#10#2000#M\$M#rsBBB" +
            "|160#90#95#5#5#1000#M\$M#rsCCC"

    @Test
    fun `storyboard levels parse and sheets address level and sheet number`() {
        val storyboard = StoryboardParser.parse(spec)!!
        assertEquals(3, storyboard.levels.size)
        val mid = storyboard.levels[1]
        assertEquals(80, mid.width)
        assertEquals(95, mid.frameCount)
        assertEquals(2000, mid.intervalMs)
        assertEquals("BBB", mid.sigh)
        assertEquals(
            "https://i.ytimg.com/sb/abc/storyboard3_L1/M2.jpg?sqp=sig&sigh=BBB",
            storyboard.sheetUrl(mid, 2),
        )
        // 95 stills at 100 tiles a sheet is one sheet.
        assertEquals(1, storyboard.sheetCount(mid))
    }

    @Test
    fun `malformed storyboards are refused rather than half-used`() {
        assertNull(StoryboardParser.parse(""))
        assertNull(StoryboardParser.parse("https://x/y.jpg|1#1#1#1#1#0#default#s"))
        assertNull(StoryboardParser.parse("nourl|80#45#95#10#10#2000#M\$M#s"))
    }

    // ── Scoring ─────────────────────────────────────────────────────────

    private fun movingFrame(timeMs: Long, phase: Double, base: Float = 0.5f): LumaFrame {
        val grid = FloatArray(16 * 9) { index ->
            (base + 0.10f * sin((index + phase).toFloat())).coerceIn(0f, 1f)
        }
        return LumaFrame(timeMs, 16, 9, grid)
    }

    private fun stillFrame(timeMs: Long, base: Float = 0.5f): LumaFrame =
        LumaFrame(timeMs, 16, 9, FloatArray(16 * 9) { base })

    @Test
    fun `a window with moderate motion is chosen over a still intro`() {
        val frames = buildList {
            repeat(5) { i -> add(stillFrame(i * 2000L, 0.3f)) }
            repeat(9) { i -> add(movingFrame((5 + i) * 2000L, phase = i * 0.9)) }
        }
        val best = FrameScorer.bestWindow(frames, windowMs = 15_000)!!
        assertTrue(best.accepted)
        assertTrue("window should start after the still intro", best.startMs >= 8_000)
    }

    @Test
    fun `an entirely still video has no highlight`() {
        val frames = (0 until 20).map { stillFrame(it * 2000L) }
        assertNull(FrameScorer.bestWindow(frames, windowMs = 15_000))
    }

    @Test
    fun `a flashing window is rejected`() {
        val frames = (0 until 16).map { i ->
            stillFrame(i * 1000L, if (i % 2 == 0) 0.15f else 0.9f)
        }
        assertNull(FrameScorer.bestWindow(frames, windowMs = 10_000))
    }

    // ── Refining ────────────────────────────────────────────────────────

    @Test
    fun `refiner trims a fade-in and a still tail`() {
        val frames = buildList {
            repeat(3) { i -> add(stillFrame(i * 1000L, 0.02f)) }
            repeat(10) { i -> add(movingFrame((3 + i) * 1000L, phase = i * 0.8)) }
            repeat(3) { i -> add(stillFrame((13 + i) * 1000L, 0.02f)) }
        }
        val loop = LoopRefiner.refine(frames, startMs = 0, endMs = 15_000)!!
        assertTrue(loop.startMs >= 2_000)
        assertTrue(loop.endMs <= 13_000)
        assertEquals(true, loop.durationMs >= 6_000)
    }

    @Test
    fun `refiner rejects a strobing loop`() {
        val frames = (0 until 16).map { i ->
            LumaFrame(i * 1000L, 16, 9, FloatArray(16 * 9) { if (i % 2 == 0) 0.1f else 0.95f })
        }
        assertNull(LoopRefiner.refine(frames, 0, 15_000))
    }

    // ── SIDX ────────────────────────────────────────────────────────────

    @Test
    fun `sidx maps two segments onto byte offsets and times`() {
        val bytes = sidx(segments = listOf(120_000L to 4000L, 90_000L to 4000L))
        val index = Mp4Sidx.parse(bytes)!!
        assertEquals(2, index.segments.size)
        assertEquals(1000L, index.timescale)
        val first = index.segments[0]
        val second = index.segments[1]
        assertEquals(4000L, first.durationMs)
        assertEquals(first.start + 120_000L, second.start)
        assertEquals(4000L, second.startMs)
        // Media starts after the sidx box; init is everything before it.
        assertEquals(index.sidxStart + 56L, index.mediaStart)
    }

    /** ftyp + a version-0 sidx with the given (size, duration) media references. */
    private fun sidx(segments: List<Pair<Long, Long>>): ByteArray {
        val ftypSize = 16
        val sidxSize = 32 + segments.size * 12
        val buffer = ByteBuffer.allocate(ftypSize + sidxSize).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(ftypSize).put("ftyp".toByteArray()).put("isom".toByteArray()).putInt(512)
        buffer.putInt(sidxSize).put("sidx".toByteArray())
        buffer.put(0).put(byteArrayOf(0, 0, 0))
        buffer.putInt(1)      // reference id
        buffer.putInt(1000)   // timescale
        buffer.putInt(0)      // earliest presentation time
        buffer.putInt(0)      // first offset
        buffer.putShort(0)    // reserved
        buffer.putShort(segments.size.toShort())
        segments.forEach { (size, duration) ->
            buffer.putInt(size.toInt())
            buffer.putInt(duration.toInt())
            buffer.putInt(0)  // SAP
        }
        return buffer.array()
    }

    // ── Policy ──────────────────────────────────────────────────────────

    @Test
    fun `policy refuses reduced motion and metered data without opt-in`() {
        assertTrue(CanvasPolicy.allows(CanvasPolicyInput(canvasEnabled = true)))
        assertEquals(
            CanvasPolicy.Denial.REDUCED_MOTION,
            CanvasPolicy.denial(CanvasPolicyInput(canvasEnabled = true, reduceMotion = true)),
        )
        assertEquals(
            CanvasPolicy.Denial.METERED,
            CanvasPolicy.denial(
                CanvasPolicyInput(canvasEnabled = true, unmetered = false, mobileDataOptIn = false),
            ),
        )
        assertTrue(
            CanvasPolicy.allows(
                CanvasPolicyInput(canvasEnabled = true, unmetered = false, mobileDataOptIn = true),
            ),
        )
        assertFalse(
            CanvasPolicy.allowsNetwork(
                CanvasPolicyInput(
                    canvasEnabled = true,
                    unmetered = false,
                    mobileDataOptIn = true,
                    dataSaver = true,
                ),
            ),
        )
    }

    // ── Store ───────────────────────────────────────────────────────────

    @Test
    fun `clip cache stores hits and remembers misses until they expire`() {
        val dir = Files.createTempDirectory("highlight-cache").toFile()
        var now = 1_000_000L
        val repo = ClipRepository(dir, maxBytes = 1_000_000, negativeTtlMs = 10_000, clock = { now })
        assertNull(repo.get("abcdefghijk"))

        repo.saveMiss("abcdefghijk")
        val miss = repo.get("abcdefghijk")!!
        assertFalse(miss.found)

        now += 20_000
        assertNull("an expired miss is asked again", repo.get("abcdefghijk"))

        val file = repo.saveHit("abcdefghijk", ByteArray(2048) { 1 }, 1000, 16000)!!
        assertTrue(file.isFile)
        val hit = repo.get("abcdefghijk")!!
        assertTrue(hit.found)
        assertEquals(1000, hit.startMs)
        assertEquals(16_000, hit.endMs)

        repo.clear()
        assertNull(repo.get("abcdefghijk"))
        assertTrue((dir.listFiles() ?: emptyArray()).none { it.extension == "mp4" })
    }

    @Test
    fun `a clip index from before the remux is dropped, clips included`() {
        val dir = Files.createTempDirectory("highlight-index").toFile()
        File(dir, "index.json").writeText(
            """{"entries":[{"videoId":"abcdefghijk","fileName":"abcdefghijk.mp4","startMs":0,"endMs":15000,"found":true,"savedAtMs":0,"usedAtMs":0}]}""",
        )
        File(dir, "abcdefghijk.mp4").writeBytes(ByteArray(64) { 1 })

        val repo = ClipRepository(dir, clock = { 0L })

        assertNull("an unseekable clip is not handed back", repo.get("abcdefghijk"))
        assertTrue((dir.listFiles() ?: emptyArray()).none { it.extension == "mp4" })
    }

    @Test
    fun `a clip this build saved survives a reopen`() {
        val dir = Files.createTempDirectory("highlight-reopen").toFile()
        ClipRepository(dir, clock = { 0L }).saveHit("abcdefghijk", ByteArray(1024) { 1 }, 0, 15_000)

        assertTrue(ClipRepository(dir, clock = { 0L }).get("abcdefghijk")!!.found)
    }

    @Test
    fun `clip cache evicts by last use above its byte ceiling`() {
        val dir = Files.createTempDirectory("highlight-evict").toFile()
        var now = 0L
        val repo = ClipRepository(dir, maxBytes = 3_000, negativeTtlMs = 10_000, clock = { now++ })
        repo.saveHit("aaaaaaaaaaa", ByteArray(2_000) { 1 }, 0, 15_000)
        repo.saveHit("bbbbbbbbbbb", ByteArray(2_000) { 2 }, 0, 15_000)
        assertNull(repo.get("aaaaaaaaaaa"))
        assertTrue(repo.get("bbbbbbbbbbb") != null)
    }
}
