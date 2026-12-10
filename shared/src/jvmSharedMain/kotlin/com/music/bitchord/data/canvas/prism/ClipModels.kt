package com.music.bitchord.data.canvas.prism

/**
 * Prism's shapes for a clip cut from a music video, ported for BitChord's
 * canvas pipeline. The stored row ([ClipRow]) is BitChord's, not Room's: the
 * fields are the ones Prism's `canvas_clips` table held, so the "why" and the
 * TTL semantics carry over unchanged (see `store.ClipRepository`).
 */

/** The loop itself: which seconds of which video, and how it sits in an upright frame. */
data class VideoClip(
    val videoId: String,
    /** The loop in the video's time; [startMs] is on a key frame once [refined]. */
    val startMs: Long,
    val endMs: Long,
    /** The height of the stream it is cut from (1080, 720, 480…). */
    val height: Int,
    /** Where an upright crop sits across the picture inside the bars: 0 left edge, 0.5 centre, 1 right edge. */
    val cropX: Float = 0.5f,
    val bars: Bars = Bars.NONE,
    /** False while this is the storyboard's guess; true once cut to the real frames. */
    val refined: Boolean = false,
    /** The video's time at the kept file's own 0; 0 until fetched. */
    val fileStartMs: Long = 0,
    val crops: List<SceneCrop> = emptyList(),
) {
    val lengthMs: Long get() = endMs - startMs

    /** Where the crop sits at [videoMs] of the video: the scene's own place if it has one, else the loop's. */
    fun cropAt(videoMs: Long): Float = crops.lastOrNull { it.fromMs <= videoMs }?.cropX?.takeIf { it >= 0f } ?: cropX

    /** What the clip is kept under on the phone: it outlives YouTube's links, which expire in hours. */
    val key: String get() = "prism-clip://$videoId/$height/$startMs-$endMs"
}

/** One scene's crop: from [fromMs] of the video on, the crop sits at [cropX]; below 0 means the loop's own. */
data class SceneCrop(val fromMs: Long, val cropX: Float) {
    companion object {
        fun encode(crops: List<SceneCrop>): String = crops.joinToString(",") { "${it.fromMs}:${it.cropX}" }
        fun decode(stored: String): List<SceneCrop> = stored.split(',').mapNotNull { part ->
            val ms = part.substringBefore(':').trim().toLongOrNull()
            val x = part.substringAfter(':', "").trim().toFloatOrNull()
            if (ms != null && x != null) SceneCrop(ms, x) else null
        }
    }
}

/** Black bars baked into a video, as shares of its width and height. */
data class Bars(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    val any: Boolean get() = left > 0f || top > 0f || right > 0f || bottom > 0f

    companion object { val NONE = Bars() }
}

/** Why a song has no loop from its video (stored by name: don't rename). */
enum class NoClip {
    NO_VIDEO,
    NOT_OFFICIAL,
    TITLE,
    STILL,
    RESTRICTED,
    NO_STREAM,
    FLASHING,
    NOT_A_SONG,
    REJECTED,
}

/** YouTube Music's `musicVideoType` (without its MUSIC_VIDEO_TYPE_ prefix) for an official music video. */
const val OFFICIAL = "OMV"

/** The loop lengths every part of the port shares. */
object ClipLimits {
    const val MIN_LOOP_MS = 5_000L
    const val MAX_LOOP_MS = 9_000L
    /** A part a listener picks runs this long from where they tapped. */
    const val PICK_LENGTH_MS = 8_000L
}

/** One song's canvas row: the clip found for it, or why there is none. */
data class ClipRow(
    val songId: String,
    val videoId: String?,
    /** "" when there is a loop, else the reason there is none ([NoClip]'s name). */
    val why: String,
    /** YouTube Music's own word for the video ("OMV"…), kept for diagnostics. */
    val videoType: String?,
    /** The stream the loop is cut from: its height in pixels and its itag (0 until fetched). */
    val height: Int,
    val itag: Int,
    val startMs: Long,
    val endMs: Long,
    val cropX: Float,
    val barLeft: Float,
    val barTop: Float,
    val barRight: Float,
    val barBottom: Float,
    /** The other good parts' starts (ms, comma-separated), best first. */
    val windows: String,
    val refined: Boolean,
    val picked: Boolean,
    val rejectedVideos: String,
    val prefer: String?,
    val checkedAt: Long,
    val crops: String = "",
)

fun ClipRow.clip(): VideoClip? = videoId?.let {
    VideoClip(
        videoId = it,
        startMs = startMs,
        endMs = endMs,
        height = height,
        cropX = cropX,
        bars = Bars(barLeft, barTop, barRight, barBottom),
        refined = refined,
        crops = SceneCrop.decode(crops),
    )
}

fun ClipRow.otherParts(): List<Long> = windows.split(',').mapNotNull { it.trim().toLongOrNull() }

fun ClipRow.rejected(): Set<String> = rejectedVideos.split(',').filter { it.isNotBlank() }.toSet()

/** A row for [songId] with [clip] (or none, and [why]), keeping what the listener chose in [old]. */
fun clipRow(
    songId: String,
    clip: VideoClip?,
    why: NoClip?,
    old: ClipRow?,
    now: Long,
    videoType: String? = null,
    itag: Int = 0,
    otherParts: List<Long> = emptyList(),
    picked: Boolean = old?.picked ?: false,
): ClipRow = ClipRow(
    songId = songId,
    videoId = clip?.videoId,
    why = if (clip == null) (why ?: NoClip.NO_VIDEO).name else "",
    videoType = videoType,
    height = clip?.height ?: 0,
    itag = itag,
    startMs = clip?.startMs ?: 0,
    endMs = clip?.endMs ?: 0,
    cropX = clip?.cropX ?: 0.5f,
    barLeft = clip?.bars?.left ?: 0f,
    barTop = clip?.bars?.top ?: 0f,
    barRight = clip?.bars?.right ?: 0f,
    barBottom = clip?.bars?.bottom ?: 0f,
    windows = otherParts.joinToString(","),
    refined = clip?.refined ?: false,
    picked = picked && clip != null,
    rejectedVideos = old?.rejectedVideos.orEmpty(),
    prefer = old?.prefer,
    checkedAt = now,
    crops = SceneCrop.encode(clip?.crops.orEmpty()),
)
