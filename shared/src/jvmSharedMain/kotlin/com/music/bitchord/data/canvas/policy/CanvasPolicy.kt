package com.music.bitchord.data.canvas.policy

/**
 * Everything a decision to show — or go and fetch — a canvas depends on.
 *
 * One object rather than a chain of `if`s at every call site: the phone's
 * player, the desktop player and the prefetch scheduler all have to agree on
 * when a video is allowed, and a setting that is honoured in one of them but
 * not the others is how "it still plays when I said don't" gets reported.
 *
 * Data usage is deliberately part of the policy rather than the caller's
 * business: a canvas is a decoration that loops for the length of a track, so
 * it is the first thing that should go quiet on a metered connection.
 */
data class CanvasPolicyInput(
    /** The listener's animated-canvas setting. */
    val canvasEnabled: Boolean,
    /** System or app "reduce motion" — a looping video is exactly what it asks to avoid. */
    val reduceMotion: Boolean = false,
    /** The device is in battery saver, or the desktop reports low power. */
    val powerSaver: Boolean = false,
    /** Android's thermal status is SEVERE or worse. */
    val thermalSevere: Boolean = false,
    /** The player is on screen and in the foreground. */
    val foreground: Boolean = true,
    /** Nothing is covering the player (a settings sheet, another window, the lock screen). */
    val visible: Boolean = true,
    /** There is a real track with a catalogue identity to look the video up by. */
    val validSong: Boolean = true,
    /** A network is reachable at all. */
    val online: Boolean = true,
    /** On Wi-Fi (or an unmetered link). */
    val unmetered: Boolean = true,
    /** The listener opted in to canvas over mobile data. */
    val mobileDataOptIn: Boolean = false,
    /** Android's Data Saver is restricting background/unmetered use. */
    val dataSaver: Boolean = false,
) {
    /** Whether the network side of the policy allows a fetch. */
    val networkAllowed: Boolean
        get() = online && (unmetered || (mobileDataOptIn && !dataSaver))
}

/**
 * The single gate for canvas playback and lookups.
 *
 * Ordered from the cheapest, most absolute refusal to the situational ones, so
 * the reported reason is the one a listener would name first — a canvas that is
 * off stays off regardless of what the battery is doing.
 */
object CanvasPolicy {

    enum class Denial {
        DISABLED,
        REDUCED_MOTION,
        POWER_SAVER,
        THERMAL,
        BACKGROUND,
        HIDDEN,
        NO_TRACK,
        OFFLINE,
        METERED,
        DATA_SAVER,
    }

    /** Null when a canvas is allowed; otherwise the first rule that refuses it. */
    fun denial(input: CanvasPolicyInput): Denial? = when {
        !input.canvasEnabled -> Denial.DISABLED
        input.reduceMotion -> Denial.REDUCED_MOTION
        input.powerSaver -> Denial.POWER_SAVER
        input.thermalSevere -> Denial.THERMAL
        !input.foreground -> Denial.BACKGROUND
        !input.visible -> Denial.HIDDEN
        !input.validSong -> Denial.NO_TRACK
        !input.online -> Denial.OFFLINE
        input.mobileDataOptIn && input.dataSaver -> Denial.DATA_SAVER
        !input.unmetered && !input.mobileDataOptIn -> Denial.METERED
        else -> null
    }

    fun allows(input: CanvasPolicyInput): Boolean = denial(input) == null

    /** Only the network half — what a prefetch job should check before spending data. */
    fun allowsNetwork(input: CanvasPolicyInput): Boolean = input.networkAllowed
}
