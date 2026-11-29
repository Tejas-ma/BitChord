package com.music.bitchord.audio

/**
 * The singing stage's transcription, per platform.
 *
 * A hummed melody is matched from its pitch contour, but sung *words* are not
 * in any fingerprint: Shazam's matcher looks for the recording, and a sung line
 * is not it. The words are transcribed instead and become the search.
 *
 * Android answers with the platform's own headless recogniser, the same
 * in-app one voice search uses. The desktop has no built-in recogniser that
 * needs no key, so its actual drives a local speech-to-text tool when one is
 * installed and reports itself unavailable when none is — never blocking, and
 * never leaving the app.
 *
 * Microphone handoff is the caller's job and is strict: the PCM capture is
 * released before [listen] is called, so two recorders never hold the device at
 * once. On the desktop the capture is handed over instead, because the tool
 * transcribes a file rather than opening a microphone.
 */
interface LyricExtractor {

    /** Whether this build can transcribe at all, right now. */
    val isAvailable: Boolean

    /**
     * Why it cannot, in words the sheet can show — null while it can.
     *
     * Absence is an ordinary state, not an error: a desktop with no speech tool
     * simply has no lyric stage, and the recognition sheet says so instead of
     * spinning.
     */
    val unavailableReason: String?

    /**
     * Transcribes one sung line and returns what was heard, or null when
     * nothing was.
     *
     * [recording] is the PCM the cascade already captured; Android ignores it
     * because its recogniser listens live, the desktop transcribes it from an
     * audio file. [onPartial] carries the best transcript so far while the
     * recogniser is still working, so the sheet can show the words appearing.
     */
    suspend fun listen(
        recording: PcmRecording?,
        timeoutMs: Int = LYRIC_TIMEOUT_MS,
        onPartial: (String) -> Unit = {},
    ): String?
}

/** Long enough for a sung line, short enough that a silent room gives up. */
const val LYRIC_TIMEOUT_MS: Int = 15_000

/**
 * The platform's lyric transcriber.
 *
 * Kept as an expect/actual rather than a compile-time flag so the shared
 * cascade asks the same question on Android and every desktop OS, and a build
 * without one degrades to "no lyric stage" instead of failing to start.
 */
expect fun lyricExtractor(): LyricExtractor
