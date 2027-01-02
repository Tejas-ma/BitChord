package com.music.bitchord

import com.music.bitchord.download.BITCHORD_VIDEO_ID_FIELD
import com.music.bitchord.download.DetectedDownloadFile
import com.music.bitchord.download.DownloadCandidate
import com.music.bitchord.download.DownloadMatcher
import com.music.bitchord.download.EmbeddedVideoId
import com.music.bitchord.download.FlacTagger
import com.music.bitchord.download.Mp4Tagger
import com.music.bitchord.download.WebmTagger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadMatcherTest {

    private val candidates = listOf(
        DownloadCandidate("abc", "Song (Live)", "Artist", 180_000L),
        DownloadCandidate("def", "Song", "Artist", 180_000L),
        DownloadCandidate("ghi", "Song (Remix)", "Artist", 180_000L),
    )

    @Test
    fun `video id from file metadata wins`() {
        val file = DetectedDownloadFile(
            uri = "content://media/1",
            videoId = "ghi",
            title = "Song",
            artist = "Artist",
            durationText = "3:00",
        )
        assertEquals("ghi", DownloadMatcher.match(file, candidates)?.videoId)
    }

    @Test
    fun `falls back to title artist and duration within three seconds`() {
        val close = DetectedDownloadFile("content://1", null, "song", "artist", "3:02")
        val far = DetectedDownloadFile("content://2", null, "song", "artist", "3:04")
        assertEquals("def", DownloadMatcher.match(close, candidates)?.videoId)
        assertNull(DownloadMatcher.match(far, candidates))
    }

    @Test
    fun `title alone never matches, and remixes and live stay separate`() {
        assertNull(
            DownloadMatcher.match(
                DetectedDownloadFile("content://1", null, "Song", "", "3:00"),
                candidates,
            ),
        )
        assertNull(
            DownloadMatcher.match(
                DetectedDownloadFile("content://1", null, "Song", "Different Artist", "3:00"),
                candidates,
            ),
        )
        assertNull(
            DownloadMatcher.match(
                DetectedDownloadFile("content://1", null, "Song", "Artist", null),
                candidates,
            ),
        )
        val live = DetectedDownloadFile("content://1", null, "Song (Live)", "Artist", "3:00")
        assertEquals("abc", DownloadMatcher.match(live, candidates)?.videoId)
        val remix = DetectedDownloadFile("content://1", null, "Song - Remix", "Artist", "3:00")
        assertEquals("ghi", DownloadMatcher.match(remix, candidates)?.videoId)
    }

    @Test
    fun `duration parser accepts common formats`() {
        assertEquals(180_000L, DownloadMatcher.parseDurationMs("3:00"))
        assertEquals(3_725_000L, DownloadMatcher.parseDurationMs("1:02:05"))
        assertNull(DownloadMatcher.parseDurationMs(""))
    }

    @Test
    fun `taggers write and reader finds the embedded video id`() {
        val mp4 = box("ftyp", "isom".toByteArray()) + box("moov", ByteArray(0))
        val taggedMp4 = Mp4Tagger.tag(mp4, "t", "a", null, null, null, false, videoId = "vid-mp4")
        assertEquals("vid-mp4", EmbeddedVideoId.fromBytes(taggedMp4))

        val streamInfo = ByteArray(34)
        val flac = "fLaC".toByteArray() +
            byteArrayOf(0x80.toByte(), 0, 0, streamInfo.size.toByte()) + streamInfo +
            byteArrayOf(0xFF.toByte())
        val taggedFlac = FlacTagger.tag(flac, "t", "a", null, null, null, "image/jpeg", videoId = "vid-flac")
        assertEquals("vid-flac", EmbeddedVideoId.fromBytes(taggedFlac))

        val header = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) +
            byteArrayOf(0x84.toByte()) + ByteArray(4)
        val body = ByteArray(8)
        val webm = header + byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67) +
            byteArrayOf(0x01, 0, 0, 0, 0, 0, 0, body.size.toByte()) + body
        val taggedWebm = WebmTagger.tag(webm, "t", "a", null, null, null, "image/jpeg", videoId = "vid-webm")
        assertEquals("vid-webm", EmbeddedVideoId.fromBytes(taggedWebm))
        assertEquals(BITCHORD_VIDEO_ID_FIELD, "BITCHORD_VIDEO_ID")
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val size = 8 + payload.size
        return byteArrayOf(
            (size ushr 24).toByte(), (size ushr 16).toByte(),
            (size ushr 8).toByte(), size.toByte(),
        ) + type.toByteArray(Charsets.ISO_8859_1) + payload
    }
}
