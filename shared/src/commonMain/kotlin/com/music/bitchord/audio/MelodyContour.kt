package com.music.bitchord.audio

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A hummed or sung melody, reduced to the one thing that survives a change of
 * key, of octave and of voice: the semitone steps between its voiced notes.
 *
 * Two people humming the same tune a third apart, or a woman and a man an
 * octave apart, produce the same [intervals]; only the pitches differ, and the
 * pitches are not part of the contour. That is what makes the humming stage
 * work without a per-recording signature to match against.
 *
 * [voicedFrames] is how many analysis frames the tracker heard a pitch in, so a
 * contour from a two-second hum can be told apart from one that spent most of
 * its window in silence.
 */
data class MelodyContour(
    val intervals: List<Int>,
    val voicedFrames: Int = intervals.size,
) {
    val isEmpty: Boolean get() = intervals.isEmpty()

    companion object {
        val EMPTY = MelodyContour(emptyList(), 0)
    }
}

/**
 * Fundamental-frequency tracking, in pure Kotlin so Android, Windows, macOS and
 * Linux all run exactly the same code.
 *
 * The tracker is YIN's cumulative mean normalized difference: for each frame it
 * looks for the first lag whose difference from the frame itself dips below a
 * threshold, which is the period of the waveform's lowest strong harmonic. The
 * cumulative-mean normalisation is what stops it locking onto a harmonic
 * instead of the fundamental — a plain autocorrelation's loudest peak is often
 * the second or third harmonic of a hummed vowel.
 *
 * Everything above the tracker works in semitones, so nothing here is tied to a
 * sample rate beyond the frames it reads.
 */
object MelodyContours {

    /** Below the lowest adult male voice; a hum held at 40 Hz is a rumble, not a note. */
    const val MIN_HZ: Double = 60.0

    /** Above the highest soprano; anything faster in a sung line is breath, not pitch. */
    const val MAX_HZ: Double = 1_000.0

    /** 64 ms frames hold at least three periods of a 60 Hz note. */
    const val FRAME_MS: Int = 64

    /** A 32 ms hop gives each held note several frames without doubling the work. */
    const val HOP_MS: Int = 32

    /** YIN's aperiodicity threshold: below this the frame has a period, not noise. */
    const val YIN_THRESHOLD: Double = 0.16

    /** Frames quieter than this (as a fraction of full scale) are not sung. */
    const val SILENCE_RMS: Double = 0.004

    /** How many interval steps one contour keeps; a 10 second hum never needs more. */
    const val MAX_INTERVALS: Int = 256

    /**
     * How many frames a pitch must hold to become a note.
     *
     * A frame that straddles the join between two notes reports a pitch between
     * them, and one that catches a harmonic reports the octave below. Both are
     * single frames in the middle of a hummed note, and both would otherwise
     * become invented steps; a note the listener actually sang holds for many
     * frames. Two frames at a [HOP_MS] hop still accepts a fast 16th note.
     */
    const val STABLE_FRAMES: Int = 2

    /** The distance below which two contours name the same tune. */
    const val MATCH_THRESHOLD: Float = 0.72f

    /**
     * [samples]' melody as semitone steps, or [MelodyContour.EMPTY] when there is
     * no sustained pitch in it.
     *
     * Frames are voiced when the tracker finds a period and the frame is louder
     * than [SILENCE_RMS]; breath, room noise and consonants all fall out here
     * rather than becoming invented notes. The voiced pitches are measured
     * against their own median, so the contour starts on whatever note the
     * listener started on and describes only the moves from there.
     */
    fun extract(samples: ShortArray, sampleRate: Int): MelodyContour {
        if (samples.isEmpty() || sampleRate <= 0) return MelodyContour.EMPTY
        val frame = (sampleRate.toLong() * FRAME_MS / 1_000L).toInt().coerceAtLeast(64)
        val hop = (sampleRate.toLong() * HOP_MS / 1_000L).toInt().coerceAtLeast(1)
        val minLag = (sampleRate / MAX_HZ).toInt().coerceAtLeast(2)
        val maxLag = (sampleRate / MIN_HZ).toInt().coerceAtMost(frame - 2)
        if (maxLag <= minLag || samples.size < frame) return MelodyContour.EMPTY

        val frames = ArrayList<Double>()
        var start = 0
        while (start + frame <= samples.size) {
            val hz = pitchAt(samples, start, frame, sampleRate, minLag, maxLag)
            if (hz > 0.0) frames.add(midiOf(hz))
            start += hop
        }
        val pitches = sustained(frames)
        if (pitches.size < 3) return MelodyContour(emptyList(), frames.size)

        val median = pitches.sorted()[pitches.size / 2]
        val intervals = ArrayList<Int>(MAX_INTERVALS)
        var previous: Int? = null
        for (pitch in pitches) {
            val relative = (pitch - median).roundToInt()
            if (relative == previous) continue
            if (previous != null) {
                val step = (relative - previous).coerceIn(-12, 12)
                // A whole octave in one frame is the tracker jumping to a
                // harmonic, not a leap the listener sang; a real octave leap in
                // a hum arrives over several frames and folds to ±7 or less.
                if (abs(step) != 12) intervals.add(step)
            }
            previous = relative
            if (intervals.size >= MAX_INTERVALS) break
        }
        return MelodyContour(intervals.toList(), frames.size)
    }

    /**
     * [frames] with the pitches that lasted fewer than [STABLE_FRAMES] frames
     * removed.
     *
     * Pitches are compared as whole semitones, so a note that wobbled a few
     * cents between frames is still one run, while the half-semitone reading of
     * a frame that straddled two notes is its own short run and falls out.
     */
    private fun sustained(frames: List<Double>): List<Double> {
        if (frames.isEmpty()) return frames
        val kept = ArrayList<Double>(frames.size)
        var index = 0
        while (index < frames.size) {
            val note = frames[index].roundToInt()
            var run = 1
            while (index + run < frames.size && frames[index + run].roundToInt() == note) run++
            if (run >= STABLE_FRAMES) for (offset in 0 until run) kept.add(frames[index + offset])
            index += run
        }
        return kept
    }

    /**
     * How alike two contours are, 1 for the same tune and 0 for nothing in
     * common.
     *
     * Dynamic time warping rather than an index-by-index comparison: hums are
     * not metronomic, so the same phrase can arrive as `2, 2, 3` or
     * `2, 2, 2, 3`, and a warped alignment still recognises it. The cost of a
     * pair of steps is their distance in semitones, capped at an octave so one
     * mistracked frame cannot dominate; the score is one minus the average cost
     * along the best path, scaled down a little when one contour is much longer
     * than the other.
     */
    fun similarity(first: MelodyContour, second: MelodyContour): Float {
        val a = first.intervals
        val b = second.intervals
        if (a.isEmpty() || b.isEmpty()) return 0f
        val rows = a.size + 1
        val columns = b.size + 1
        var previous = FloatArray(columns) { Float.MAX_VALUE }
        var current = FloatArray(columns)
        previous[0] = 0f
        for (i in 1 until rows) {
            current[0] = Float.MAX_VALUE
            for (j in 1 until columns) {
                val cost = abs(a[i - 1] - b[j - 1]).coerceAtMost(12) / 12f
                val best = minOf(previous[j], previous[j - 1], current[j - 1])
                current[j] = if (best == Float.MAX_VALUE) Float.MAX_VALUE else cost + best
            }
            val swap = previous
            previous = current
            current = swap
        }
        val distance = previous[columns - 1]
        if (!distance.isFinite()) return 0f
        // An optimal path makes about max(n, m) steps, one per interval of the
        // longer contour, so that is what an average step's cost divides by.
        val score = 1f - distance / maxOf(a.size, b.size).toFloat()
        val lengthShare = minOf(a.size, b.size).toFloat() / maxOf(a.size, b.size).toFloat()
        return (score * (0.8f + 0.2f * lengthShare)).coerceIn(0f, 1f)
    }

    /** Whether [first] is close enough to [second] to be the same tune. */
    fun matches(
        first: MelodyContour,
        second: MelodyContour,
        threshold: Float = MATCH_THRESHOLD,
    ): Boolean = similarity(first, second) >= threshold

    /**
     * The fundamental of one frame, or 0 when the frame has none.
     *
     * The difference function is built for every lag once and normalised as it
     * goes, so a frame costs one pass over the lag range rather than a
     * correlation per candidate. Parabolic interpolation around the chosen lag
     * gives sub-sample resolution, which is what keeps a note's measured pitch
     * from wobbling a whole semitone between frames.
     */
    private fun pitchAt(
        samples: ShortArray,
        offset: Int,
        frame: Int,
        sampleRate: Int,
        minLag: Int,
        maxLag: Int,
    ): Double {
        var energy = 0.0
        for (index in 0 until frame) {
            val value = samples[offset + index] / 32_768.0
            energy += value * value
        }
        if (sqrt(energy / frame) < SILENCE_RMS) return 0.0

        val difference = DoubleArray(maxLag + 1)
        var running = 0.0
        for (lag in 1..maxLag) {
            var sum = 0.0
            val limit = frame - lag
            var index = 0
            while (index < limit) {
                val delta = (samples[offset + index] - samples[offset + index + lag]).toDouble()
                sum += delta * delta
                index++
            }
            running += sum
            difference[lag] = if (running <= 0.0) 1.0 else sum * lag / running
        }

        var lag = minLag
        var chosen = -1
        while (lag <= maxLag) {
            if (difference[lag] < YIN_THRESHOLD) {
                // Walk down into the dip so the period is its bottom, not its
                // first sample inside the threshold.
                while (lag + 1 <= maxLag && difference[lag + 1] < difference[lag]) lag++
                chosen = lag
                break
            }
            lag++
        }
        if (chosen < 0) {
            var lowest = 1.0
            var at = -1
            for (candidate in minLag..maxLag) {
                if (difference[candidate] < lowest) {
                    lowest = difference[candidate]
                    at = candidate
                }
            }
            // A hum in a noisy room can miss the threshold; only a clearly
            // periodic frame is rescued, so noise does not become notes.
            if (at < 0 || lowest > 0.3) return 0.0
            chosen = at
        }

        val left = difference[(chosen - 1).coerceAtLeast(0)]
        val middle = difference[chosen]
        val right = difference[(chosen + 1).coerceAtMost(maxLag)]
        val denominator = left - 2.0 * middle + right
        val shift = if (abs(denominator) < 1e-12) 0.0 else (0.5 * (left - right) / denominator).coerceIn(-0.5, 0.5)
        val period = chosen + shift
        if (period <= 0.0) return 0.0
        val hz = sampleRate / period
        return if (hz < MIN_HZ || hz > MAX_HZ) 0.0 else hz
    }

    /** A frequency as a continuous MIDI note number, which is linear in semitones. */
    private fun midiOf(hz: Double): Double = 69.0 + 12.0 * log2(hz / 440.0)
}
