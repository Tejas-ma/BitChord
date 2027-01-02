package com.music.bitchord.data.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Aligns two versions of the same track piece by piece.
 *
 * A single offset is correct only while both edits run at the same speed. A
 * music video routinely does not: it adds a spoken intro, skips a verse,
 * repeats a hook or cuts to a different edit in the middle. Short windows
 * across the whole track find the stretch each one matches, and the stretches
 * are stitched into a [VersionTimeMap] that maps the video timeline onto the
 * audio release timeline. Stretches no window could match are left out, so
 * lyrics stay hidden over skits and non-song footage.
 */
object VersionAlignment {

    const val DEFAULT_HOP_MS = 10.0
    const val DEFAULT_WINDOW_MS = 12_000L
    const val DEFAULT_STEP_MS = 6_000L
    const val DEFAULT_MAX_LAG_MS = 60_000L
    const val DEFAULT_MIN_CONFIDENCE = 0.45
    const val MERGE_LAG_TOLERANCE_MS = 200L
    const val MIN_OVERLAP_MS = 3_000L

    /** One matched window, in envelope frames. */
    data class WindowMatch(
        val startFrame: Int,
        val endFrame: Int,
        val lagFrames: Int,
        val confidence: Double,
    )

    /**
     * [timeMap] is null when no window matched. [offsetMs] is the first matched
     * window's shift (audio = video + offsetMs), kept for callers that still
     * need one constant shift. [songRangesMs] are the video stretches that
     * genuinely match the audio version, with the audio start for each.
     */
    data class Result(
        val timeMap: VersionTimeMap?,
        val offsetMs: Long?,
        val confidence: Double,
        val matchedRanges: List<MatchedRange>,
    ) {
        val matched: Boolean get() = timeMap != null
    }

    /** A stretch of video that matches the audio version, in milliseconds. */
    data class MatchedRange(
        val videoStartMs: Long,
        val videoEndMs: Long,
        val audioStartMs: Long,
    )

    /** What the video lyrics need from an alignment, across the host boundary. */
    data class LyricAlignment(
        val timeMap: VersionTimeMap? = null,
        val offsetMs: Long? = null,
        val confidence: Double? = null,
        val matchedRanges: List<MatchedRange> = emptyList(),
        val firstVocalStartMs: Long? = null,
    )

    /**
     * Runs [crossCorrelate]-style normalized correlation over short windows
     * and builds a piecewise map. [sourceEnvelope] is the video's envelope,
     * [targetEnvelope] the audio release's, both sampled at [hopMs].
     *
     * [sourceStartMs] and [targetStartMs] let callers decode regions that do
     * not start at zero while keeping true track times in the result.
     */
    fun align(
        sourceEnvelope: FloatArray,
        targetEnvelope: FloatArray,
        hopMs: Double = DEFAULT_HOP_MS,
        windowMs: Long = DEFAULT_WINDOW_MS,
        stepMs: Long = DEFAULT_STEP_MS,
        maxLagMs: Long = DEFAULT_MAX_LAG_MS,
        minConfidence: Double = DEFAULT_MIN_CONFIDENCE,
        sourceStartMs: Long = 0L,
        targetStartMs: Long = 0L,
    ): Result {
        if (sourceEnvelope.isEmpty() || targetEnvelope.isEmpty() || hopMs <= 0.0) {
            return Result(null, null, 0.0, emptyList())
        }
        val windowFrames = max(1, (windowMs / hopMs).toLong().toInt())
        val stepFrames = max(1, (stepMs / hopMs).toLong().toInt())
        val minOverlapFrames = min(windowFrames, max(1, (MIN_OVERLAP_MS / hopMs).toLong().toInt()))
        val maxLagFrames = (maxLagMs / hopMs).toLong().toInt()

        val sourcePrefix = DoubleArray(sourceEnvelope.size + 1)
        val sourceSqPrefix = DoubleArray(sourceEnvelope.size + 1)
        for (i in sourceEnvelope.indices) {
            val v = sourceEnvelope[i].toDouble()
            sourcePrefix[i + 1] = sourcePrefix[i] + v
            sourceSqPrefix[i + 1] = sourceSqPrefix[i] + v * v
        }
        val targetPrefix = DoubleArray(targetEnvelope.size + 1)
        val targetSqPrefix = DoubleArray(targetEnvelope.size + 1)
        for (i in targetEnvelope.indices) {
            val v = targetEnvelope[i].toDouble()
            targetPrefix[i + 1] = targetPrefix[i] + v
            targetSqPrefix[i + 1] = targetSqPrefix[i] + v * v
        }

        val matches = ArrayList<WindowMatch>()
        var start = 0
        while (start + minOverlapFrames <= sourceEnvelope.size) {
            val end = min(sourceEnvelope.size, start + windowFrames)
            val len = end - start
            if (len < minOverlapFrames) break
            val sumSrc = sourcePrefix[end] - sourcePrefix[start]
            val sumSrcSq = sourceSqPrefix[end] - sourceSqPrefix[start]
            val denSrc = sumSrcSq - sumSrc * sumSrc / len
            if (denSrc <= 1e-6) {
                start += stepFrames
                continue
            }
            val lagMin = max(-maxLagFrames, -start)
            val lagMax = min(maxLagFrames, targetEnvelope.size - len - start)
            if (lagMin > lagMax) {
                start += stepFrames
                continue
            }
            var bestLag = 0
            var bestR = -2.0
            for (lag in lagMin..lagMax) {
                val tStart = start + lag
                val sumTgt = targetPrefix[tStart + len] - targetPrefix[tStart]
                val sumTgtSq = targetSqPrefix[tStart + len] - targetSqPrefix[tStart]
                val denTgt = sumTgtSq - sumTgt * sumTgt / len
                if (denTgt <= 1e-6) continue
                var cross = 0.0
                for (k in 0 until len) {
                    cross += sourceEnvelope[start + k] * targetEnvelope[tStart + k]
                }
                val num = cross - sumSrc * sumTgt / len
                val denom = sqrt(denSrc * denTgt)
                if (denom > 1e-9) {
                    val r = num / denom
                    if (r > bestR) {
                        bestR = r
                        bestLag = lag
                    }
                }
            }
            // Reject only a best match sitting on the configured lag limit
            // itself (likely noise). Edge-clamped ranges at the start or end
            // of a short clip are real matches, not boundary guesses.
            val atLagLimit = maxLagFrames > 0 && abs(bestLag) >= maxLagFrames
            if (bestR >= minConfidence && !atLagLimit) {
                matches += WindowMatch(start, end, bestLag, bestR)
            }
            start += stepFrames
        }

        if (matches.isEmpty()) return Result(null, null, 0.0, emptyList())

        // Stitch windows that overlap or follow one another and agree on the
        // lag. A jump larger than the tolerance is a cut, not drift: start a
        // new segment there so the map stays honest on both sides of it.
        data class Merge(
            var startFrame: Int,
            var endFrame: Int,
            var weightedLag: Double,
            var weight: Double,
            var weightedConfidence: Double,
        )

        val merged = ArrayList<Merge>()
        var current: Merge? = null
        val toleranceFrames = max(1, (MERGE_LAG_TOLERANCE_MS / hopMs).toLong().toInt())
        for (m in matches) {
            val cur = current
            val len = (m.endFrame - m.startFrame).toDouble()
            if (cur != null &&
                m.startFrame <= cur.endFrame &&
                abs(m.lagFrames - (cur.weightedLag / cur.weight)) <= toleranceFrames
            ) {
                cur.endFrame = max(cur.endFrame, m.endFrame)
                cur.weightedLag += m.lagFrames * len
                cur.weight += len
                cur.weightedConfidence += m.confidence * len
            } else {
                cur?.let(merged::add)
                current = Merge(
                    startFrame = m.startFrame,
                    endFrame = m.endFrame,
                    weightedLag = m.lagFrames * len,
                    weight = len,
                    weightedConfidence = m.confidence * len,
                )
            }
        }
        current?.let(merged::add)

        val segments = ArrayList<VersionTimeMap.Segment>(merged.size)
        val ranges = ArrayList<MatchedRange>(merged.size)
        var totalWeight = 0.0
        var totalConfidence = 0.0
        merged.forEachIndexed { index, merge ->
            val lagFrames = merge.weightedLag / merge.weight
            val fromFrame = merge.startFrame
            // A later segment owns from its own start onward, so cap this one
            // at the next segment's start to keep the map non-overlapping.
            val nextStart = merged.getOrNull(index + 1)?.startFrame ?: merge.endFrame
            val endFrame = max(fromFrame + 1, min(merge.endFrame, nextStart))
            val fromMs = sourceStartMs + (fromFrame * hopMs).toLong()
            val toMs = (targetStartMs + ((fromFrame + lagFrames) * hopMs).toLong()).coerceAtLeast(0L)
            val durationMs = ((endFrame - fromFrame) * hopMs).toLong()
            if (durationMs <= 0L) return@forEachIndexed
            val maxTargetMs = targetStartMs + ((targetEnvelope.size - 0) * hopMs).toLong()
            val clampedDuration = min(durationMs, (maxTargetMs - toMs).coerceAtLeast(0L))
            if (clampedDuration <= 0L) return@forEachIndexed
            segments += VersionTimeMap.Segment(fromMs, toMs, clampedDuration)
            ranges += MatchedRange(
                videoStartMs = fromMs,
                videoEndMs = fromMs + durationMs,
                audioStartMs = toMs,
            )
            totalWeight += merge.weight
            totalConfidence += merge.weightedConfidence
        }
        if (segments.isEmpty()) return Result(null, null, 0.0, emptyList())
        val confidence = if (totalWeight > 0.0) totalConfidence / totalWeight else 0.0
        val first = segments.first()
        return Result(
            timeMap = VersionTimeMap(segments),
            offsetMs = first.toStartMs - first.fromStartMs,
            confidence = confidence,
            matchedRanges = ranges,
        )
    }

    /**
     * First sustained above-threshold stretch in an energy/vocal envelope,
     * in milliseconds, or null. Short speech bursts fall below
     * [minDurationMs]; a held sung note passes it.
     */
    fun firstSustainedVocalStart(
        vocalEnvelope: FloatArray,
        hopMs: Double = DEFAULT_HOP_MS,
        minDurationMs: Long = 1_200L,
        thresholdRatio: Float = 0.35f,
        floor: Float = 0.02f,
    ): Long? {
        if (vocalEnvelope.isEmpty() || hopMs <= 0.0) return null
        val peak = vocalEnvelope.maxOrNull() ?: 0f
        if (peak <= floor) return null
        val threshold = max(floor, peak * thresholdRatio)
        val minFrames = max(1, (minDurationMs / hopMs).toLong().toInt())
        var runStart = -1
        for (i in vocalEnvelope.indices) {
            if (vocalEnvelope[i] >= threshold) {
                if (runStart < 0) runStart = i
                if (i - runStart + 1 >= minFrames) return (runStart * hopMs).toLong()
            } else {
                runStart = -1
            }
        }
        return null
    }
}
