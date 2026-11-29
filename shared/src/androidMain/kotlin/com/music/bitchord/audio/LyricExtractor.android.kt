package com.music.bitchord.audio

/**
 * Android's lyric stage: the platform's own headless SpeechRecognizer.
 *
 * There is no second implementation here on purpose. Voice search and singing
 * recognition ask the same recogniser the same way, so a sung line is
 * transcribed by exactly the code that already answers a spoken title — no
 * extra permission, no external app and no key.
 *
 * [listen] ignores its recording because Android's recogniser opens the
 * microphone itself; the cascade has released the PCM line before this runs,
 * which is the exclusive handoff that keeps Android's green microphone
 * indicator honest and stops the two recorders fighting over the device.
 */
actual fun lyricExtractor(): LyricExtractor = AndroidLyricExtractor

private object AndroidLyricExtractor : LyricExtractor {

    private val speech: SpeechToText get() = speechToText()

    override val isAvailable: Boolean
        get() = speech.isAvailable

    override val unavailableReason: String?
        get() = if (speech.isAvailable) {
            null
        } else {
            "This device has no in-app speech recogniser, so sung words cannot be transcribed."
        }

    override suspend fun listen(
        recording: PcmRecording?,
        timeoutMs: Int,
        onPartial: (String) -> Unit,
    ): String? {
        if (!speech.isAvailable) return null
        return speech.listen(timeoutMs = timeoutMs, onPartial = onPartial)
    }
}
