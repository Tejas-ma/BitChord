package com.music.bitchord.gestures

import kotlin.math.abs

/** One action a head movement can mean. */
enum class HeadGesture {
    NEXT,
    PREVIOUS,
    TOGGLE_PLAY,
    VOLUME_UP,
    VOLUME_DOWN,
}

/**
 * Head attitude in degrees at one moment.
 *
 * [yawDeg] is positive when the head turns right and negative when it turns left.
 * [pitchDeg] is positive when the head nods down and negative when it looks up.
 * [rollDeg] is positive when the head tilts toward the right shoulder and negative
 * toward the left shoulder.
 */
data class HeadPose(
    val timestampMs: Long,
    val pitchDeg: Float,
    val yawDeg: Float,
    val rollDeg: Float,
)

/**
 * Turns a stream of head poses into discrete playback gestures.
 *
 * The first pose after creation, reset, or a gap in the stream is the neutral
 * reference. A gesture fires only when one axis moves past its threshold while
 * dominating the other two axes for a short dwell time. The engine then waits
 * until the head comes back near neutral, so one movement cannot fire twice.
 * A volume tilt keeps repeating while the tilt is held.
 *
 * All state is plain Kotlin so the same rules run in common tests and on desktop.
 */
class HeadGestureEngine(
    private val turnThresholdDeg: Float = 24f,
    private val nodThresholdDeg: Float = 24f,
    private val tiltThresholdDeg: Float = 24f,
    private val neutralDeg: Float = 12f,
    private val dominanceMarginDeg: Float = 6f,
    private val dwellMs: Long = 90L,
    private val cooldownMs: Long = 550L,
    private val stalenessGapMs: Long = 600L,
    private val volumeRepeatMs: Long = 450L,
) {
    private var hasBaseline = false
    private var baseYaw = 0f
    private var basePitch = 0f
    private var baseRoll = 0f
    private var lastPoseMs = 0L
    private var candidate: HeadGesture? = null
    private var candidateSinceMs = 0L
    private var active: HeadGesture? = null
    private var lastTriggerMs = Long.MIN_VALUE / 4
    private var lastVolumeMs = 0L

    /** Forgets the neutral reference and any gesture in progress. */
    fun reset() {
        hasBaseline = false
        lastPoseMs = 0L
        candidate = null
        candidateSinceMs = 0L
        active = null
        lastTriggerMs = Long.MIN_VALUE / 4
        lastVolumeMs = 0L
    }

    /**
     * Feeds one pose into the engine and returns the gesture it completes, if any.
     *
     * Poses older than or equal to the previous one are ignored.
     */
    fun onPose(pose: HeadPose): HeadGesture? {
        if (hasBaseline && pose.timestampMs <= lastPoseMs) return null

        val gap = !hasBaseline || pose.timestampMs - lastPoseMs > stalenessGapMs
        lastPoseMs = pose.timestampMs
        if (gap) {
            baseYaw = pose.yawDeg
            basePitch = pose.pitchDeg
            baseRoll = pose.rollDeg
            hasBaseline = true
            candidate = null
            active = null
            return null
        }

        val yaw = pose.yawDeg - baseYaw
        val pitch = pose.pitchDeg - basePitch
        val roll = pose.rollDeg - baseRoll

        if (active == null && candidate == null && isNeutral(yaw, pitch, roll)) {
            // Follow slow posture drift while the head rests near neutral.
            baseYaw += yaw * BASELINE_DRIFT
            basePitch += pitch * BASELINE_DRIFT
            baseRoll += roll * BASELINE_DRIFT
        }

        val current = active
        if (current != null) {
            if (isNeutral(yaw, pitch, roll)) {
                active = null
                candidate = null
                return null
            }
            if ((current == HeadGesture.VOLUME_UP || current == HeadGesture.VOLUME_DOWN) &&
                pose.timestampMs - lastVolumeMs >= volumeRepeatMs &&
                tiltGesture(yaw, pitch, roll) == current
            ) {
                lastVolumeMs = pose.timestampMs
                return current
            }
            return null
        }

        val proposed = gestureFor(yaw, pitch, roll) ?: run {
            candidate = null
            return null
        }
        if (pose.timestampMs - lastTriggerMs < cooldownMs) {
            candidate = null
            return null
        }
        if (candidate != proposed) {
            candidate = proposed
            candidateSinceMs = pose.timestampMs
            if (dwellMs > 0L) return null
        }
        if (pose.timestampMs - candidateSinceMs < dwellMs) return null

        candidate = null
        active = proposed
        lastTriggerMs = pose.timestampMs
        if (proposed == HeadGesture.VOLUME_UP || proposed == HeadGesture.VOLUME_DOWN) {
            lastVolumeMs = pose.timestampMs
        }
        return proposed
    }

    private fun isNeutral(yaw: Float, pitch: Float, roll: Float): Boolean =
        abs(yaw) < neutralDeg && abs(pitch) < neutralDeg && abs(roll) < neutralDeg

    private fun gestureFor(yaw: Float, pitch: Float, roll: Float): HeadGesture? {
        val yawGesture = abs(yaw) >= turnThresholdDeg && dominates(yaw, pitch, roll)
        val pitchGesture = pitch >= nodThresholdDeg && dominates(pitch, yaw, roll)
        val rollGesture = abs(roll) >= tiltThresholdDeg && dominates(roll, yaw, pitch)
        val matches = listOfNotNull(
            yawGesture.takeIf { it }?.let { if (yaw > 0f) HeadGesture.NEXT else HeadGesture.PREVIOUS },
            pitchGesture.takeIf { it }?.let { HeadGesture.TOGGLE_PLAY },
            rollGesture.takeIf { it }?.let { if (roll > 0f) HeadGesture.VOLUME_UP else HeadGesture.VOLUME_DOWN },
        )
        return matches.singleOrNull()
    }

    private fun tiltGesture(yaw: Float, pitch: Float, roll: Float): HeadGesture? =
        if (abs(roll) >= tiltThresholdDeg && dominates(roll, yaw, pitch)) {
            if (roll > 0f) HeadGesture.VOLUME_UP else HeadGesture.VOLUME_DOWN
        } else null

    private fun dominates(axis: Float, otherA: Float, otherB: Float): Boolean =
        abs(axis) > maxOf(abs(otherA), abs(otherB)) + dominanceMarginDeg

    private companion object {
        const val BASELINE_DRIFT = 0.05f
    }
}
