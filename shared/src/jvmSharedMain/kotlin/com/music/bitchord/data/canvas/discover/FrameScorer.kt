package com.music.bitchord.data.canvas.discover

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A decoded still, as a small grid of luminance values in 0..1.
 *
 * Storyboard tiles are tiny (48×27 at the coarsest level), so a 16×9 grid is
 * more than enough for the two things the scorer asks of it: is this frame
 * mostly black, and did the picture change since the last one. Keeping the
 * platform's decoder at arm's length means Android's `BitmapFactory` and the
 * desktop's `ImageIO` both feed exactly the same numbers.
 */
class LumaFrame(
    val timeMs: Long,
    val width: Int,
    val height: Int,
    val luma: FloatArray,
) {
    val mean: Float by lazy {
        if (luma.isEmpty()) 0f else luma.sum() / luma.size
    }

    /** Standard deviation: near zero for a flat frame, high for a busy one. */
    val deviation: Float by lazy {
        if (luma.isEmpty()) 0f else {
            val avg = mean
            sqrt(luma.sumOf { (it - avg) * (it - avg).toDouble() }.toFloat() / luma.size)
        }
    }

    /**
     * How much of the frame is a black band at the top or bottom — letterboxing,
     * or a video framed for a wider screen than the tile. Rows count as banding
     * below [threshold] mean luminance, and only contiguous edge rows count:
     * a intentionally dark scene is not the same thing.
     */
    fun letterboxFraction(threshold: Float = 0.045f): Float {
        if (width <= 0 || height <= 0 || luma.isEmpty()) return 0f
        fun rowMean(y: Int): Float {
            var sum = 0f
            for (x in 0 until width) sum += luma[y * width + x]
            return sum / width
        }
        var top = 0
        while (top < height && rowMean(top) < threshold) top++
        var bottom = 0
        while (bottom < height - top && rowMean(height - 1 - bottom) < threshold) bottom++
        return (top + bottom).toFloat() / height
    }

    /** Mean absolute luminance change against [previous], 0..1. */
    fun motionFrom(previous: LumaFrame): Float {
        if (previous.luma.size != luma.size || luma.isEmpty()) return 0f
        var sum = 0f
        for (i in luma.indices) sum += abs(luma[i] - previous.luma[i])
        return sum / luma.size
    }
}

/** One candidate ~15s window and why it scored the way it did. */
data class WindowScore(
    val startMs: Long,
    val endMs: Long,
    val score: Float,
    val motion: Float,
    val meanLuma: Float,
    val letterbox: Float,
    val flashes: Int,
    val still: Boolean,
    val reasons: List<String> = emptyList(),
) {
    val accepted: Boolean get() = reasons.isEmpty()
}

/**
 * Picks the window worth looping.
 *
 * A music video is not uniformly interesting: the intro and the outro are
 * often a title card and a fade, and a chorus is the part people replay. With
 * only a storyboard to go on — no audio, no replay counts — the proxiable
 * signal is "something is happening on screen, but not a strobe". So the
 * scorer wants moderate frame-to-frame change inside a window, rejects a
 * window that is nearly still, one that is a hard cut every second, and one
 * with more than a handful of full-frame brightness jumps.
 *
 * The flash test is deliberately loose here: this runs on the coarse
 * storyboard, where stills are a second or more apart, so a hard cut and a
 * strobe look the same and both read as a brightness jump. [LoopRefiner]
 * makes the fine-grained frame pass and keeps the strict limit.
 */
object FrameScorer {

    const val DEFAULT_WINDOW_MS: Long = 15_000
    private const val MIN_WINDOW_COVERAGE = 0.8f
    private const val MIN_MOTION = 0.010f
    private const val MAX_MOTION = 0.24f
    private const val TARGET_MOTION = 0.055f
    private const val MIN_MEAN_LUMA = 0.10f
    private const val MAX_MEAN_LUMA = 0.92f
    private const val MAX_LETTERBOX = 0.34f
    // One-second-apart stills cannot tell a cut from a flash, so the coarse
    // pass tolerates the jumps a cut-based video produces and leaves the real
    // strobe rejection to the finer frames in LoopRefiner.
    private const val FLASH_JUMP = 0.35f
    private const val MAX_FLASHES = 4

    /**
     * Best window in [frames], or null when every window is unusable.
     *
     * [frames] must be in time order. The window is anchored at each frame and
     * grows to roughly [windowMs]; a still sample rate of one frame per few
     * seconds means exact 15 000 ms is rarely landable, so coverage down to
     * [MIN_WINDOW_COVERAGE] of the requested length is accepted.
     *
     * [onRejected], when given, is handed how many candidate windows each
     * rejection reason ruled out — but only when nothing was accepted. It is
     * for diagnostics alone; the answer is the same with or without it.
     */
    fun bestWindow(
        frames: List<LumaFrame>,
        windowMs: Long = DEFAULT_WINDOW_MS,
        maxWindows: Int = 240,
        onRejected: ((Map<String, Int>) -> Unit)? = null,
    ): WindowScore? {
        if (frames.size < 2) return null
        val span = frames.last().timeMs - frames.first().timeMs
        if (span < windowMs * MIN_WINDOW_COVERAGE) {
            // A clip shorter than the window: score the whole thing rather than
            // declaring it unusable.
            return score(frames, 0, frames.lastIndex, requestedMs = windowMs)
        }
        var best: WindowScore? = null
        val rejectedCounts = linkedMapOf<String, Int>()
        var startIndex = 0
        var windows = 0
        while (startIndex < frames.size - 1 && windows++ < maxWindows) {
            val startMs = frames[startIndex].timeMs
            var endIndex = startIndex
            while (endIndex + 1 < frames.size && frames[endIndex + 1].timeMs - startMs < windowMs) {
                endIndex++
            }
            if (frames[endIndex].timeMs - startMs >= windowMs * MIN_WINDOW_COVERAGE) {
                score(frames, startIndex, endIndex, requestedMs = windowMs)?.let { candidate ->
                    if (candidate.accepted && (best == null || candidate.score > best!!.score)) {
                        best = candidate
                    } else {
                        candidate.reasons.forEach { rejectedCounts.merge(it, 1, Int::plus) }
                    }
                }
            }
            startIndex++
        }
        if (best == null) onRejected?.invoke(rejectedCounts)
        return best
    }

    /** Score one inclusive slice of [frames]. Returns null when it cannot be scored. */
    fun score(
        frames: List<LumaFrame>,
        from: Int,
        to: Int,
        requestedMs: Long = DEFAULT_WINDOW_MS,
    ): WindowScore? {
        if (from < 0 || to >= frames.size || to - from < 1) return null
        val slice = frames.subList(from, to + 1)
        val startMs = slice.first().timeMs
        val endMs = slice.last().timeMs
        val reasons = mutableListOf<String>()

        var motionSum = 0f
        var flashes = 0
        var maxLetterbox = 0f
        var lumaSum = 0f
        for (i in slice.indices) {
            val frame = slice[i]
            lumaSum += frame.mean
            maxLetterbox = maxOf(maxLetterbox, frame.letterboxFraction())
            if (i > 0) {
                val previous = slice[i - 1]
                motionSum += frame.motionFrom(previous)
                if (abs(frame.mean - previous.mean) > FLASH_JUMP) flashes++
            }
        }
        val motion = motionSum / (slice.size - 1).coerceAtLeast(1)
        val meanLuma = lumaSum / slice.size

        if (maxLetterbox > MAX_LETTERBOX) reasons += "letterboxed"
        if (motion < MIN_MOTION) reasons += "still"
        if (motion > MAX_MOTION) reasons += "motion"
        if (flashes > MAX_FLASHES) reasons += "flashing"
        if (meanLuma < MIN_MEAN_LUMA) reasons += "dark"
        if (meanLuma > MAX_MEAN_LUMA) reasons += "bright"
        val duration = endMs - startMs
        if (duration < requestedMs * MIN_WINDOW_COVERAGE) reasons += "short"

        // Moderate change is the target; both a frozen frame and a hyper-cut
        // montage lose. A little extra for a window that is actually moving
        // through several shots (high deviation) and for landing mid-song,
        // where the chorus usually is.
        val motionFit = 1f - (abs(motion - TARGET_MOTION) / MAX_MOTION).coerceIn(0f, 1f)
        val brightnessFit = 1f - (abs(meanLuma - 0.5f) / 0.5f).coerceIn(0f, 1f)
        val variety = slice.map { it.deviation }.average().toFloat().coerceIn(0f, 0.4f) / 0.4f
        val placement = 0.1f
        val score = 60f * motionFit + 20f * brightnessFit + 15f * variety +
            5f * (1f - maxLetterbox) + placement

        return WindowScore(
            startMs = startMs,
            endMs = endMs,
            score = score - reasons.size * 25f,
            motion = motion,
            meanLuma = meanLuma,
            letterbox = maxLetterbox,
            flashes = flashes,
            still = motion < MIN_MOTION,
            reasons = reasons,
        )
    }
}
