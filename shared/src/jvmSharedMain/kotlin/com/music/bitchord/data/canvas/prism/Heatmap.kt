package com.music.bitchord.data.canvas.prism

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.roundToInt

/** YouTube's "Most replayed" curve for a video: how much each stretch of [segmentMs] is replayed, 0..1. */
data class Heatmap(val segmentMs: Long, val intensity: List<Float>) {
    val durationMs: Long get() = segmentMs * intensity.size
}

/**
 * Where the most replayed stretch begins, ported from Prism's `BestPart`
 * (the finder needs it; BitChord's app-side `BestPart` does the same maths and
 * supplies the curve).
 */
object HeatPeak {
    const val SKIP_HEAD_MS = 5_000L
    const val SKIP_TAIL_MS = 30_000L
    const val MIN_SONG_MS = 60_000L
    private const val MIN_RISE = 0.08f
    private const val MIN_LIFT = 0.03f
    private const val TREND_HALF_MS = 45_000.0

    fun peakMs(h: Heatmap, durationMs: Long = 0): Long? {
        val duration = durationMs.takeIf { it > 0 } ?: h.durationMs
        if (duration < MIN_SONG_MS || h.intensity.size < 10) return null
        val seg = h.segmentMs
        val n = h.intensity.size
        val half = ((4_500.0 / seg).roundToInt()).coerceAtLeast(1)
        val smooth = FloatArray(n) { i ->
            var sum = 0f; var count = 0
            for (j in (i - half).coerceAtLeast(0)..(i + half).coerceAtMost(n - 1)) {
                sum += h.intensity[j]; count++
            }
            sum / count
        }
        val wide = ((TREND_HALF_MS / seg).roundToInt()).coerceAtLeast(3)
        val trend = FloatArray(n) { i ->
            val from = (i - wide).coerceAtLeast(1)
            val window = (from..(i + wide).coerceAtMost(n - 1)).map { smooth[it] }.sorted()
            window[window.size / 2]
        }
        fun rise(i: Int) = smooth[i] / trend[i].coerceAtLeast(0.05f) - 1f
        val head = maxOf(SKIP_HEAD_MS, 2 * seg)
        val candidates = (0 until n).filter { i -> i * seg >= head && i * seg <= duration - SKIP_TAIL_MS }
        if (candidates.isEmpty()) return null
        val peak = candidates.maxBy { rise(it) }
        if (rise(peak) < MIN_RISE || smooth[peak] - trend[peak] < MIN_LIFT) return null
        val floor = rise(peak) * 0.5f
        var start = peak
        while (start - 1 in candidates && rise(start - 1) >= floor) start--
        var jump = start
        for (i in start..peak) {
            if (h.intensity[i] / trend[i].coerceAtLeast(0.05f) - 1f >= floor) { jump = i; break }
        }
        return jump * seg
    }
}

// ── JSON helpers, as Prism's innertube package had them ──────────────────────

internal fun JsonObject.obj(vararg path: String): JsonObject {
    var node: JsonObject = this
    for (key in path) node = node[key] as? JsonObject ?: return JsonObject(emptyMap())
    return node
}

internal fun JsonObject.str(vararg path: String): String? {
    var node: JsonObject = this
    for (key in path.dropLast(1)) node = node[key] as? JsonObject ?: return null
    return (node[path.last()] as? JsonPrimitive)?.contentOrNull
}

internal fun JsonObject.arr(vararg path: String): JsonArray? {
    var node: JsonObject = this
    for (key in path.dropLast(1)) node = node[key] as? JsonObject ?: return null
    return node[path.last()] as? JsonArray
}
