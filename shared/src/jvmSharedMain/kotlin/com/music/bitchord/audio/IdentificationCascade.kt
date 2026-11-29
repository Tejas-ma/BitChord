package com.music.bitchord.audio

/** Which stage of one listen answered it, so the sheet can say how it knew. */
enum class RecognitionStage {
    /** Shazam's fingerprint of the recording itself. */
    FINGERPRINT,

    /** ACRCloud's acoustic matcher, when the listener has configured keys. */
    ACRCLOUD,

    /** The hummed melody, matched against melodies this app already heard. */
    MELODY,

    /** Sung words, transcribed in-app and used as the search. */
    LYRICS,
}

/**
 * The listener's own ACRCloud project, when they have configured one.
 *
 * Kept as a value rather than read from settings here, because the shared
 * module has no settings store: the phone passes its saved pair in, and a build
 * without one simply leaves this stage out.
 */
data class AcrCloudConfig(
    val host: String,
    val accessKey: String,
    val accessSecret: String,
) {
    val isConfigured: Boolean
        get() = host.isNotBlank() && accessKey.isNotBlank() && accessSecret.isNotBlank()
}

/** What the singing stage heard, and the phrase to search for. */
data class LyricPhrase(val heard: String, val query: String)

/**
 * One listen, tried in order until something answers.
 *
 * The user taps the microphone once and never chooses a mode, so the mode has
 * to be inferred from the audio. Each stage is authoritative for a different
 * kind of sound and none of them can answer the others:
 *
 *  1. **Shazam's fingerprint** answers a recording played out loud, because the
 *     peaks it hashes are the master's own.
 *  2. **ACRCloud**, only when keys are configured, answers a hum or a sung line
 *     against its own catalogue — the matcher built for exactly that.
 *  3. **The melody contour** answers a tune this app has heard before, offline,
 *     from the pitch steps alone (see [MelodyContour] and [MelodySignatureStore]).
 *  4. **Sung words** are transcribed in-app and become the search, because no
 *     fingerprint holds a lyric nobody sang identically.
 *
 * A match ends the cascade there: the cheaper, more certain stages are always
 * tried before the vaguer ones, and the stage that answered travels with the
 * result so the UI can show whether it recognised the recording, the melody or
 * the words. Every successful match teaches the melody cache, so the second hum
 * of the same tune is answered offline.
 *
 * The stage lambdas are injected rather than called directly, which is what
 * lets the order and the short-circuiting be tested without a microphone, a
 * network or a fingerprint.
 */
class IdentificationCascade(
    /** Stage 1: the recording's fingerprint, through Shazam. */
    private val fingerprint: suspend (PcmRecording) -> Result<RecognizedSong?>,
    /** Stage 2: ACRCloud, or null when no keys are configured. */
    private val acrCloud: (suspend (PcmRecording) -> Result<RecognizedSong?>)? = null,
    /** Stage 3: the hummed melody, matched locally. */
    private val melody: suspend (MelodyContour) -> RecognizedSong? = { null },
    /** Stage 4: sung words, transcribed and turned into a search phrase. */
    private val lyrics: suspend (PcmRecording) -> Result<LyricPhrase?> = { Result.success(null) },
    /** Learns the contour behind a match, so the same hum answers locally next time. */
    private val remember: (RecognizedSong, MelodyContour) -> Unit = { _, _ -> },
    /** Why the lyric stage could not help, shown when every stage missed. */
    private val lyricUnavailable: () -> String? = { null },
    /** Announces each stage as it starts, so the sheet's status follows along. */
    private val onStage: (RecognitionStage) -> Unit = {},
) {

    /**
     * [recording]'s identity, or [RecognitionResult.NoMatch] when no stage
     * could name it.
     *
     * [contour] is a suspend provider so the pitch tracking can be computed on
     * a background dispatcher and then reused by stages 2 and 3 and by
     * [remember], rather than walking ten seconds of samples three times.
     */
    suspend fun identify(
        recording: PcmRecording,
        contour: suspend () -> MelodyContour,
    ): RecognitionResult {
        var fingerprintFailure: String? = null

        onStage(RecognitionStage.FINGERPRINT)
        fingerprint(recording).fold(
            onSuccess = { song ->
                if (song != null) {
                    remember(song, contour())
                    return RecognitionResult.Match(song, RecognitionStage.FINGERPRINT)
                }
            },
            onFailure = { cause -> fingerprintFailure = cause.message },
        )

        val cloud = acrCloud
        if (cloud != null) {
            onStage(RecognitionStage.ACRCLOUD)
            val song = cloud(recording).getOrNull()
            if (song != null) {
                remember(song, contour())
                return RecognitionResult.Match(song, RecognitionStage.ACRCLOUD)
            }
        }

        onStage(RecognitionStage.MELODY)
        melody(contour())?.let { song ->
            return RecognitionResult.Match(song, RecognitionStage.MELODY)
        }

        onStage(RecognitionStage.LYRICS)
        return lyrics(recording).fold(
            onSuccess = { phrase ->
                if (phrase != null) {
                    // The words are the search, not a named track: the phrase
                    // goes into the field and the unified search — local
                    // downloads first, then the online catalogues — finds the
                    // song on whichever source has it.
                    RecognitionResult.Match(
                        song = RecognizedSong(title = phrase.query, artist = ""),
                        stage = RecognitionStage.LYRICS,
                        heardLyrics = phrase.heard,
                    )
                } else if (fingerprintFailure != null) {
                    RecognitionResult.Failed(fingerprintFailure)
                } else {
                    RecognitionResult.NoMatch(lyricUnavailable())
                }
            },
            onFailure = { cause ->
                RecognitionResult.Failed(cause.message ?: fingerprintFailure ?: "Could not reach the recognisers")
            },
        )
    }
}
