package com.music.bitchord.data.canvas

import com.music.bitchord.data.canvas.prism.ClipLimits
import com.music.bitchord.data.canvas.prism.ClipRow
import com.music.bitchord.data.canvas.store.ClipRepository
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Pick another part" uses the existing clip index and survives a restart. */
class ClipPartsTest {

    private fun row(songId: String, start: Long, windows: String, picked: Boolean = false) = ClipRow(
        songId = songId,
        videoId = "clip-video",
        why = "",
        videoType = "MUSIC_VIDEO_TYPE_OMV",
        height = 720,
        itag = 137,
        startMs = start,
        endMs = start + ClipLimits.PICK_LENGTH_MS,
        cropX = 0.5f,
        barLeft = 0f,
        barTop = 0f,
        barRight = 0f,
        barBottom = 0f,
        windows = windows,
        refined = true,
        picked = picked,
        rejectedVideos = "",
        prefer = null,
        checkedAt = 1_000L,
    )

    @Test
    fun `parts lists the current part first, then the other good parts`() {
        val dir = Files.createTempDirectory("clip-parts").toFile()
        val repo = ClipRepository(dir)
        repo.putRow(row("song-1", 10_000, "42000,18000,10000,55000"), file = java.io.File(dir, "clip.mp4").apply { writeBytes(byteArrayOf(1)) })
        val parts = assertNotNull(repo.parts("song-1"))
        assertEquals("clip-video", parts.videoId)
        assertEquals(10_000L, parts.current)
        assertEquals(listOf(10_000L, 42_000L, 18_000L, 55_000L), parts.all)
        // A song without a stored clip has nothing to pick.
        assertNull(repo.parts("missing"))
    }

    @Test
    fun `picking a part persists across restarts and moves the old part into others`() {
        val dir = Files.createTempDirectory("clip-parts-pick").toFile()
        val repo = ClipRepository(dir)
        repo.putRow(row("song-1", 10_000, "42000,18000"), file = java.io.File(dir, "clip.mp4").apply { writeBytes(byteArrayOf(1)) })
        assertTrue(repo.pickPart("song-1", 18_000))
        assertEquals(18_000L, repo.parts("song-1")?.current)

        // A new repository reading the same folder remembers the choice.
        val reopened = ClipRepository(dir)
        val after = assertNotNull(reopened.parts("song-1"))
        assertEquals(18_000L, after.current)
        assertTrue(10_000L in after.others)
        assertTrue(42_000L in after.others)
        assertFalse(18_000L in after.others)
    }

    @Test
    fun `an automatic search does not replace a picked part`() {
        val dir = Files.createTempDirectory("clip-parts-auto").toFile()
        val repo = ClipRepository(dir)
        repo.putRow(row("song-1", 10_000, "42000"), file = java.io.File(dir, "clip.mp4").apply { writeBytes(byteArrayOf(1)) })
        assertTrue(repo.pickPart("song-1", 42_000))
        // Automatic finder writes a different part with picked = false.
        repo.putRow(row("song-1", 77_000, "10000", picked = false))
        assertEquals(42_000L, repo.parts("song-1")?.current)
    }

    @Test
    fun `a song with no loop cannot be picked`() {
        val dir = Files.createTempDirectory("clip-parts-none").toFile()
        val repo = ClipRepository(dir)
        assertFalse(repo.pickPart("song-1", 1_000))
        repo.putRow(row("song-1", 0, "", picked = false).copy(videoId = null, why = "NO_VIDEO"))
        assertNull(repo.parts("song-1"))
        assertFalse(repo.pickPart("song-1", 1_000))
    }
}
