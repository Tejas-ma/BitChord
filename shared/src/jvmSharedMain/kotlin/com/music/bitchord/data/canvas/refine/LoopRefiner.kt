package com.music.bitchord.data.canvas.refine

import com.music.bitchord.data.canvas.discover.LumaFrame
import kotlin.math.abs

/** The trimmed start and end of the loop, in the source video's timeline. */
data class LoopBoundary(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * Tightens a window chosen from coarser stills.
 *
 * The scouting pass picks roughly the right fifteen seconds; this pass looks
 * at the frames immediately around both edges at a finer resolution and walks
 * them inward while the picture is still a fade, a title card, or otherwise
 * unchanged. It also gives the loop a last flash check with better samples:
 * a four-second strobe averaged over a coarse level can hide as "moderate
 * motion", while consecutive one-second stills show the jumps.
 */
object LoopRefiner {

    private const val MIN_DURATION_MS = 6_000L
    private const val MAX_DURATION_MS = 16_000L
    private const val TRIM_MOTION = 0.008f
    private const val TRIM_LUMA = 0.09f
    private const val FLASH_JUMP = 0.22f
    private const val MAX_FLASHES = 1

    /**
     * [frames] should cover the chosen window plus a second on each side.
     * Returns null when no acceptable loop can be made — the caller then treats
     * the track as having no usable highlight.
     */
    fun refine(
        frames: List<LumaFrame>,
        startMs: Long,
        endMs: Long,
        minDurationMs: Long = MIN_DURATION_MS,
        maxDurationMs: Long = MAX_DURATION_MS,
    ): LoopBoundary? {
        if (frames.size < 3) return null
        val sorted = frames.sortedBy { it.timeMs }
        var from = sorted.indexOfFirst { it.timeMs >= startMs }.let { if (it < 0) 0 else it }
        var to = sorted.indexOfLast { it.timeMs <= endMs }.let { if (it < 0) sorted.lastIndex else it }
        if (to - from < 2) return null

        // Walk inward over fade-ins and title cards: a still, nearly black
        // frame at either edge is not part of the moment worth repeating.
        while (from < to - 1 && isQuietEdge(sorted[from], sorted[from + 1])) from++
        while (to > from + 1 && isQuietEdge(sorted[to], sorted[to - 1])) to--

        if (hasHeavyFlash(sorted.subList(from, to + 1))) return null

        var refinedStart = sorted[from].timeMs
        var refinedEnd = sorted[to].timeMs
        if (refinedEnd - refinedStart > maxDurationMs) {
            // Keep the later part of a too-long window: the scouting pass
            // already centred it on the interesting stretch, and trimming the
            // tail loses less than trimming the build-up.
            refinedStart = refinedEnd - maxDurationMs
        }
        if (refinedEnd - refinedStart < minDurationMs) return null
        return LoopBoundary(refinedStart, refinedEnd)
    }

    /** Whether consecutive stills show more than [MAX_FLASHES] full-frame brightness jumps. */
    fun hasHeavyFlash(frames: List<LumaFrame>): Boolean {
        var flashes = 0
        for (i in 1 until frames.size) {
            if (abs(frames[i].mean - frames[i - 1].mean) > FLASH_JUMP) flashes++
            if (flashes > MAX_FLASHES) return true
        }
        return false
    }

    /**
     * A frame that is either nearly black or barely different from its
     * neighbour — a title card, a fade, or a held shot at the edge. Either is
     * enough to walk past; requiring both left the last still frame inside the
     * loop, where its cut to the chorus registered as a brightness flash.
     */
    private fun isQuietEdge(frame: LumaFrame, neighbour: LumaFrame): Boolean =
        frame.mean < TRIM_LUMA || frame.motionFrom(neighbour) < TRIM_MOTION
}
