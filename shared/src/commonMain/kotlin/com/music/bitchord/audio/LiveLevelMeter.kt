package com.music.bitchord.audio

/**
 * The level behind the recognition sheet's waveform, smoothed for the eye.
 *
 * The two microphones BitChord listens with are not comparable at the source:
 * the speech recogniser reports a level on its own calibrated decibel scale
 * that saturates quickly, while the song capture reports the plain RMS of one
 * buffer. Fed straight to the waveform the second arrives as a handful of
 * near-flat readings — the song path's bars sat at the bottom of the box while
 * voice search's moved — so both now pass through this meter and the drawing
 * code sees one scale.
 *
 * Three things happen here, and they are the three the waveform needs:
 *
 *  * **A running peak** normalises whatever the microphone is actually
 *    receiving. A phone lying beside a speaker hears the track far quieter than
 *    a hum three centimetres from the mouth, and without this the quiet source
 *    is a flat line while the loud one fills the box. The peak is floored at
 *    [noiseFloor], so a silent room is not amplified into a full-height hiss,
 *    and it decays at [peakDecay], so a loud passage does not leave the next
 *    quiet one invisible.
 *  * **A fast attack and a slow release**, which is how a level meter behaves:
 *    the waveform jumps to a transient immediately and falls back over a few
 *    frames rather than flickering between readings.
 *  * **[reset]**, so a stopped or dismissed sheet cannot leave a stale value
 *    on screen or carry one into the next attempt.
 *
 * It is deliberately in `commonMain`: Android, Windows, macOS and Linux run
 * exactly this, so the same hum draws the same shape everywhere.
 */
class LiveLevelMeter(
    /** Share of the way to a louder reading taken per update, 0..1. */
    private val attack: Float = 0.6f,
    /** Share of the way down to a quieter reading taken per update, 0..1. */
    private val release: Float = 0.14f,
    /**
     * How far the normalised reading is pushed above its running peak. Above 1
     * so a source that is steady at its own peak still fills the waveform
     * instead of hovering below the top.
     */
    private val sensitivity: Float = 1.5f,
    /** How quickly the running peak forgets a louder passage, per update. */
    private val peakDecay: Float = 0.96f,
    /**
     * The smallest running peak, as a [levelOfRms]-scaled level. It stops a
     * silent room's noise floor being amplified into a waveform that looks
     * like speech.
     */
    private val noiseFloor: Float = 0.05f,
) {
    /** The smoothed level, 0..1, ready to draw. */
    var value: Float = 0f
        private set

    private var peak: Float = noiseFloor

    /**
     * Folds one reading in and returns the level to draw.
     *
     * [level] is what the microphone reported, 0..1 on the same scale
     * [amplitudeOf] and the speech recogniser use. It is called once per
     * reading rather than per drawing frame, which is what makes the release
     * depend on how long the listener has been quiet rather than on how often
     * the sheet recomposes.
     */
    fun accept(level: Float): Float {
        val reading = level.coerceIn(0f, 1f)
        peak = maxOf(reading, maxOf(peak * peakDecay, noiseFloor))
        val target = (reading / peak * sensitivity).coerceIn(0f, 1f)
        val share = if (target > value) attack else release
        value += (target - value) * share
        return value
    }

    /** Back to silence, for a stopped, cancelled or dismissed capture. */
    fun reset() {
        value = 0f
        peak = noiseFloor
    }
}
