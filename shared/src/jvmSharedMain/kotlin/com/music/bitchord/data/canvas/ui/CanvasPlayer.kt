package com.music.bitchord.data.canvas.ui

/**
 * Why a mounted canvas is not playing.
 *
 * One list for both apps so "paused because the window lost focus" and
 * "paused because Reduce Motion is on" are reported the same way, and so a
 * decoder is released for the same reasons on the phone and the desktop.
 */
enum class CanvasStopReason {
    NONE,
    DISABLED,
    BACKGROUND,
    COVERED,
    PAUSED_TOO_LONG,
    REDUCED_MOTION,
    POWER_SAVER,
    THERMAL,
    WINDOW_BLUR,
    LOW_POWER,
}

/**
 * The last word on whether a canvas decoder should be running.
 *
 * Playback and lookup are deliberately separate gates: a listener scrolling a
 * queue with the player backgrounded should still get cached clips resolved,
 * but no decoder should be decoding frames into a surface nobody can see. The
 * rules here are about the decoder; [com.music.bitchord.data.canvas.policy.CanvasPolicy]
 * is about spending the network.
 *
 * Pausing too long is its own reason: a player left paused for half a minute
 * has released its decoder, and coming back re-opens the clip rather than
 * resuming a decoding loop that has been burning frames behind a still.
 */
object CanvasPlayer {

    const val DEFAULT_PAUSED_RELEASE_MS: Long = 30_000

    fun stopReason(
        enabled: Boolean = true,
        foreground: Boolean = true,
        covered: Boolean = false,
        pausedMs: Long = 0L,
        pausedReleaseMs: Long = DEFAULT_PAUSED_RELEASE_MS,
        reduceMotion: Boolean = false,
        powerSaver: Boolean = false,
        thermalSevere: Boolean = false,
        windowFocused: Boolean = true,
        lowPower: Boolean = false,
    ): CanvasStopReason = when {
        !enabled -> CanvasStopReason.DISABLED
        reduceMotion -> CanvasStopReason.REDUCED_MOTION
        powerSaver || lowPower -> CanvasStopReason.POWER_SAVER
        thermalSevere -> CanvasStopReason.THERMAL
        !windowFocused -> CanvasStopReason.WINDOW_BLUR
        !foreground -> CanvasStopReason.BACKGROUND
        covered -> CanvasStopReason.COVERED
        pausedMs >= pausedReleaseMs -> CanvasStopReason.PAUSED_TOO_LONG
        else -> CanvasStopReason.NONE
    }

    fun shouldPlay(
        enabled: Boolean = true,
        foreground: Boolean = true,
        covered: Boolean = false,
        pausedMs: Long = 0L,
        pausedReleaseMs: Long = DEFAULT_PAUSED_RELEASE_MS,
        reduceMotion: Boolean = false,
        powerSaver: Boolean = false,
        thermalSevere: Boolean = false,
        windowFocused: Boolean = true,
        lowPower: Boolean = false,
    ): Boolean = stopReason(
        enabled = enabled,
        foreground = foreground,
        covered = covered,
        pausedMs = pausedMs,
        pausedReleaseMs = pausedReleaseMs,
        reduceMotion = reduceMotion,
        powerSaver = powerSaver,
        thermalSevere = thermalSevere,
        windowFocused = windowFocused,
        lowPower = lowPower,
    ) == CanvasStopReason.NONE

    /** Whether the decoder should be torn down rather than left paused. */
    fun shouldRelease(reason: CanvasStopReason): Boolean = when (reason) {
        CanvasStopReason.BACKGROUND,
        CanvasStopReason.COVERED,
        CanvasStopReason.PAUSED_TOO_LONG,
        CanvasStopReason.WINDOW_BLUR,
        CanvasStopReason.DISABLED,
        CanvasStopReason.REDUCED_MOTION,
        CanvasStopReason.POWER_SAVER,
        CanvasStopReason.LOW_POWER,
        CanvasStopReason.THERMAL,
        -> true
        CanvasStopReason.NONE -> false
    }
}
