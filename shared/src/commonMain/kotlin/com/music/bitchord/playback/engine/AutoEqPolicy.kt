package com.music.bitchord.playback.engine

import com.music.bitchord.playback.EqBand
import com.music.bitchord.playback.EqBandType
import com.music.bitchord.playback.ParametricEq
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Optional track metadata context for a future model-based classifier.
 * Not implemented here on purpose; the default provider returns null.
 */
interface TrackContextProvider {
    /** Genre metadata for [mediaId], or null when unknown. */
    fun genreFor(mediaId: String): String?

    companion object {
        val NONE: TrackContextProvider = object : TrackContextProvider {
            override fun genreFor(mediaId: String): String? = null
        }
    }
}

/**
 * Gentle automatic tonal correction on top of a device's AutoEQ baseline.
 *
 * Each window compares the smoothed tonal vector against [targetCurveDb]
 * (ten octave bands, dB relative to mean). The requested band offset is
 * `(target - measured) * strength`, hard-clamped to +/-[maxAdjustmentDb]
 * (3 dB). A change is only accepted after [consecutiveWindows] consecutive
 * windows ask for more than [hysteresisDb] (0.5 dB) of movement. Gliding the
 * result over ~300 ms is done by the controller on the control side.
 */
class AutoEqPolicy(
    strengthPercent: Float = 50f,
    private val targetCurveDb: FloatArray = FloatArray(BANDS),
    private val maxAdjustmentDb: Float = DEFAULT_MAX_ADJUSTMENT_DB,
    private val hysteresisDb: Float = DEFAULT_HYSTERESIS_DB,
    private val consecutiveWindows: Int = DEFAULT_CONSECUTIVE_WINDOWS,
) {
    private val appliedOffsets = FloatArray(BANDS)
    private val pendingOffsets = FloatArray(BANDS)
    private val pendingCount = IntArray(BANDS)
    private var strength = (strengthPercent / 100f).coerceIn(0f, 1f)

    fun setStrengthPercent(percent: Float) {
        strength = (percent / 100f).coerceIn(0f, 1f)
    }

    val strengthPercent: Float get() = strength * 100f

    /**
     * Feeds one smoothed tonal vector (ten bands, dB relative to mean) and
     * returns the accepted offsets in dB. The returned array is a copy; the
     * policy keeps its own state for the next window.
     */
    fun update(tonalRelativeDb: FloatArray): FloatArray {
        if (tonalRelativeDb.size < BANDS) return appliedOffsets.copyOf()
        for (i in 0 until BANDS) {
            val desired = ((targetCurveDb[i] - tonalRelativeDb[i]) * strength)
                .coerceIn(-maxAdjustmentDb, maxAdjustmentDb)
            val delta = desired - appliedOffsets[i]
            if (abs(delta) > hysteresisDb) {
                pendingOffsets[i] = desired
                pendingCount[i]++
                if (pendingCount[i] >= consecutiveWindows) {
                    appliedOffsets[i] = desired.coerceIn(-maxAdjustmentDb, maxAdjustmentDb)
                    pendingCount[i] = 0
                }
            } else {
                pendingCount[i] = 0
                pendingOffsets[i] = appliedOffsets[i]
            }
        }
        return appliedOffsets.copyOf()
    }

    fun currentOffsets(): FloatArray = appliedOffsets.copyOf()

    /** Immediately forces the applied offsets to zero (auto-EQ off or device change). */
    fun reset() {
        appliedOffsets.fill(0f)
        pendingOffsets.fill(0f)
        pendingCount.fill(0)
    }

    companion object {
        const val BANDS = 10
        const val DEFAULT_MAX_ADJUSTMENT_DB = 3f
        const val DEFAULT_HYSTERESIS_DB = 0.5f
        const val DEFAULT_CONSECUTIVE_WINDOWS = 3
        const val DEFAULT_EMA_SECONDS = 12f
        val FLAT_TARGET_DB: FloatArray = FloatArray(BANDS)
    }
}

/**
 * Adds dB offsets defined on the ten octave centres to a baseline of bands.
 *
 * The offset curve is interpolated on a log-frequency axis at each baseline
 * band's frequency. With no baseline bands, ten peaking bands at the octave
 * centres carry the offsets directly.
 */
object EqBandComposer {

    fun applyTonalOffsets(baseline: List<EqBand>, offsets: FloatArray): List<EqBand> {
        val cleanBaseline = ParametricEq.sanitizeAll(baseline)
        if (cleanBaseline.isEmpty()) {
            val out = ArrayList<EqBand>(BANDS)
            for (i in 0 until BANDS) {
                out.add(
                    EqBand(
                        EqBandType.PEAK,
                        ParametricEq.OCTAVE_CENTERS_HZ[i],
                        if (i < offsets.size) offsets[i].coerceIn(-MAX_BAND_GAIN_DB, MAX_BAND_GAIN_DB) else 0f,
                        OCTAVE_Q,
                    ),
                )
            }
            return out
        }
        val out = ArrayList<EqBand>(cleanBaseline.size)
        for (i in cleanBaseline.indices) {
            val band = cleanBaseline[i]
            val add = if (offsets.isEmpty()) 0f else interpolateOffset(offsets, band.freqHz)
            out.add(
                band.copy(
                    gainDb = (band.gainDb + add).coerceIn(-MAX_BAND_GAIN_DB, MAX_BAND_GAIN_DB),
                ),
            )
        }
        return out
    }

    /** Linear interpolation of a ten-point octave offset curve at [freqHz] on a log axis. */
    fun interpolateOffset(offsets: FloatArray, freqHz: Float): Float {
        val n = minOf(offsets.size, ParametricEq.OCTAVE_CENTERS_HZ.size)
        if (n == 0) return 0f
        val centres = ParametricEq.OCTAVE_CENTERS_HZ
        if (freqHz <= centres[0]) return offsets[0]
        if (freqHz >= centres[n - 1]) return offsets[n - 1]
        val logF = ln(freqHz.toDouble())
        for (i in 0 until n - 1) {
            if (freqHz <= centres[i + 1]) {
                val c0 = ln(centres[i].toDouble())
                val c1 = ln(centres[i + 1].toDouble())
                val t = ((logF - c0) / (c1 - c0)).toFloat().coerceIn(0f, 1f)
                return offsets[i] + (offsets[i + 1] - offsets[i]) * t
            }
        }
        return offsets[n - 1]
    }

    /**
     * Final engine curve: baseline bands (or user bands when there is no
     * baseline) plus one combined correction curve on the ten octave centres,
     * with user bands folded in. The result is capped at ten bands.
     */
    fun composeEngineBands(
        userBands: List<EqBand>,
        baselineBands: List<EqBand>,
        correctionOffsetsDb: FloatArray,
    ): List<EqBand> {
        val cleanUser = ParametricEq.sanitizeAll(userBands)
        val cleanBaseline = ParametricEq.sanitizeAll(baselineBands)
        val result: MutableList<EqBand>
        if (cleanBaseline.isNotEmpty()) {
            val corrected = applyTonalOffsets(cleanBaseline, correctionOffsetsDb).toMutableList()
            for (u in cleanUser) {
                if (abs(u.gainDb) < 0.05f) continue
                var bestIdx = -1
                var bestDist = Float.MAX_VALUE
                for (i in corrected.indices) {
                    val d = abs(ln(corrected[i].freqHz / u.freqHz))
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                if (corrected.size < ParametricEq.MAX_BANDS && (bestIdx < 0 || bestDist > ln(2.0).toFloat())) {
                    corrected.add(u)
                } else if (bestIdx >= 0) {
                    val target = corrected[bestIdx]
                    corrected[bestIdx] = target.copy(
                        gainDb = (target.gainDb + u.gainDb).coerceIn(-MAX_BAND_GAIN_DB, MAX_BAND_GAIN_DB),
                    )
                }
            }
            result = corrected
        } else if (cleanUser.isNotEmpty()) {
            result = applyTonalOffsets(cleanUser, correctionOffsetsDb).toMutableList()
        } else {
            var hasOffset = false
            for (i in correctionOffsetsDb.indices) {
                if (abs(correctionOffsetsDb[i]) >= 0.01f) {
                    hasOffset = true
                    break
                }
            }
            result = if (hasOffset) applyTonalOffsets(emptyList(), correctionOffsetsDb).toMutableList() else mutableListOf()
        }
        return ParametricEq.sanitizeAll(result)
    }

    const val BANDS = 10
    private const val OCTAVE_Q = 1.0f
    private const val MAX_BAND_GAIN_DB = 18f
}
