package com.music.bitchord.data.canvas.fetch

import com.music.bitchord.data.canvas.ClipHttp
import java.io.ByteArrayOutputStream

/** A standalone, playable window cut out of a video's byte stream. */
class FetchedClip(
    val bytes: ByteArray,
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * Downloads only the chosen window of a video, never the video.
 *
 * YouTube's video streams are fragmented MP4: a small init segment carrying
 * `ftyp`/`moov`, a `sidx` index mapping time to byte offsets, and then
 * self-contained `moof`+`mdat` segments of a few seconds each. That makes a
 * highlight loop a range problem rather than an editing problem — fetch the
 * init segment and the two or three segments covering the window, concatenate
 * them, and the result is a small standalone MP4 both ExoPlayer and FFmpeg can
 * loop. No remuxing, no download of the rest of the song.
 *
 * A stream with no `sidx` (a progressive upload, or an answer that wasn't the
 * DASH stream asked for) is refused rather than downloaded whole: the caller's
 * contract is a strict byte cap, and "fetch the entire video to trim it" is
 * the one thing this class exists not to do.
 */
class ClipFetcher(private val http: ClipHttp) {

    /** A video-only stream and the identity its media fetch has to wear. */
    data class VideoSource(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
    )

    /**
     * Fetches [source]'s bytes covering [startMs]..[endMs].
     *
     * [maxBytes] is a hard ceiling for everything downloaded, init segment
     * included. A window whose segments would exceed it is refused.
     */
    suspend fun fetch(
        source: VideoSource,
        startMs: Long,
        endMs: Long,
        maxBytes: Int = DEFAULT_MAX_BYTES,
        headerBytes: Int = DEFAULT_HEADER_BYTES,
    ): FetchedClip? {
        if (startMs < 0 || endMs <= startMs) return null
        val head = http.get(
            source.url,
            source.headers,
            range = 0L..(headerBytes - 1L),
            maxBytes = headerBytes,
        ) ?: return null
        if (head.status !in 200..299) return null

        val index = Mp4Sidx.parse(head.bytes) ?: return null
        val wantedStart = (startMs - PREROLL_MS).coerceAtLeast(0L)
        val wantedEnd = endMs + POSTROLL_MS
        val selected = index.segments.filter { segment ->
            segment.startMs + segment.durationMs > wantedStart && segment.startMs < wantedEnd
        }
        if (selected.isEmpty()) return null
        if (selected.size > MAX_SEGMENTS) return null

        // `sidx` starts after the init segment, so everything before it is
        // `ftyp`+`moov` — exactly the init segment a fragmented file needs.
        val sidxStart = index.sidxStart
        if (sidxStart <= 0 || sidxStart > head.bytes.size) return null
        val init = head.bytes.copyOfRange(0, sidxStart.toInt())

        val out = ByteArrayOutputStream(init.size + (endMs - startMs).toInt() * 128)
        out.write(init)
        var total = init.size
        for (segment in selected) {
            if (segment.size > maxBytes - total) return null
            val rangeEnd = segment.start + segment.size - 1
            val response = http.get(
                source.url,
                source.headers,
                range = segment.start..rangeEnd,
                maxBytes = segment.size.toInt(),
            ) ?: return null
            if (response.status !in 200..206) return null
            if (response.bytes.size < segment.size) return null
            out.write(response.bytes)
            total += response.bytes.size
        }
        return FetchedClip(
            bytes = out.toByteArray(),
            startMs = selected.first().startMs.coerceAtLeast(wantedStart),
            endMs = selected.last().let { it.startMs + it.durationMs }.coerceAtMost(wantedEnd),
        )
    }

    private companion object {
        const val DEFAULT_HEADER_BYTES = 768 * 1024
        const val DEFAULT_MAX_BYTES = 6 * 1024 * 1024
        const val MAX_SEGMENTS = 8
        const val PREROLL_MS = 750L
        const val POSTROLL_MS = 400L
    }
}

/**
 * The `sidx` box of a fragmented MP4, as segments with both byte and time
 * offsets. ISO/IEC 14496-12 §8.16.3.
 */
internal object Mp4Sidx {

    class Segment(val start: Long, val size: Long, val startMs: Long, val durationMs: Long)

    class Index(
        val timescale: Long,
        /** Byte offset where the first media segment begins. */
        val mediaStart: Long,
        /** Where the `sidx` box itself starts — the end of the init segment. */
        val sidxStart: Long,
        val segments: List<Segment>,
    )

    fun parse(data: ByteArray): Index? {
        var pos = 0
        while (pos + 8 <= data.size) {
            val size32 = u32(data, pos)
            val type = String(data, pos + 4, 4, Charsets.ISO_8859_1)
            var header = 8L
            val boxSize = when (size32) {
                1L -> {
                    if (pos + 16 > data.size) return null
                    header = 16
                    u64(data, pos + 8)
                }
                0L -> (data.size - pos).toLong()
                else -> size32
            }
            if (boxSize < header || pos + boxSize > data.size) return null
            if (type == "sidx") return parseSidx(data, pos, boxSize)
            pos += boxSize.toInt()
        }
        return null
    }

    private fun parseSidx(data: ByteArray, boxStart: Int, boxSize: Long): Index? {
        if (boxStart + 32 > data.size) return null
        val version = data[boxStart + 8].toInt() and 0xFF
        val timescale = u32(data, boxStart + 16)
        if (timescale <= 0) return null
        val refsStart: Int
        val firstOffset: Long
        if (version == 0) {
            firstOffset = u32(data, boxStart + 24)
            refsStart = boxStart + 32
        } else {
            firstOffset = u64(data, boxStart + 28)
            refsStart = boxStart + 40
        }
        if (refsStart + 4 > data.size) return null
        val referenceCount = u16(data, refsStart - 2)
        var cursor = boxStart + boxSize + firstOffset
        var timeUnits = 0L
        val segments = ArrayList<Segment>(referenceCount)
        var p = refsStart
        repeat(referenceCount) {
            if (p + 12 > data.size) return null
            val reference = u32(data, p)
            val referencedSize = reference and 0x7FFFFFFFL
            val duration = u32(data, p + 4)
            p += 12
            if (referencedSize > 0) {
                segments += Segment(
                    start = cursor,
                    size = referencedSize,
                    startMs = timeUnits * 1000L / timescale,
                    durationMs = duration * 1000L / timescale,
                )
            }
            cursor += referencedSize
            timeUnits += duration
        }
        if (segments.isEmpty()) return null
        return Index(
            timescale = timescale,
            mediaStart = boxStart + boxSize + firstOffset,
            sidxStart = boxStart.toLong(),
            segments = segments,
        )
    }

    private fun u16(data: ByteArray, at: Int): Int {
        if (at + 2 > data.size) return 0
        return ((data[at].toInt() and 0xFF) shl 8) or (data[at + 1].toInt() and 0xFF)
    }

    private fun u32(data: ByteArray, at: Int): Long {
        if (at + 4 > data.size) return 0
        return ((data[at].toLong() and 0xFF) shl 24) or
            ((data[at + 1].toLong() and 0xFF) shl 16) or
            ((data[at + 2].toLong() and 0xFF) shl 8) or
            (data[at + 3].toLong() and 0xFF)
    }

    private fun u64(data: ByteArray, at: Int): Long {
        if (at + 8 > data.size) return 0
        return (u32(data, at) shl 32) or u32(data, at + 4)
    }
}
