package com.music.bitchord.audio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The order one tap is tried in, without a microphone, a network or a
 * fingerprint: the stages are injected, so the test asserts exactly what the
 * cascade promises.
 *
 * Recorded playback first, then ACRCloud when configured, then the hummed
 * melody, then the sung words — and the first stage that answers ends it.
 */
class IdentificationCascadeTest {

    private val song = RecognizedSong(title = "Yellow", artist = "Coldplay")
    private val recording = PcmRecording(ShortArray(SAMPLE_RATE / 2) { 1_000 }, SAMPLE_RATE)
    private val contour = MelodyContour(listOf(2, 2, 3))

    @Test
    fun `the stages run in order and the first answer wins`() = runBlocking {
        val calls = mutableListOf<String>()
        val stages = mutableListOf<RecognitionStage>()
        val cascade = IdentificationCascade(
            fingerprint = { calls += "fingerprint"; Result.success(null) },
            acrCloud = { calls += "acrcloud"; Result.success(null) },
            melody = { calls += "melody"; null },
            lyrics = {
                calls += "lyrics"
                Result.success(LyricPhrase(heard = "look how they shine for you", query = "look how they shine for you"))
            },
            onStage = { stages += it },
        )

        val result = cascade.identify(recording) { contour }

        assertEquals(listOf("fingerprint", "acrcloud", "melody", "lyrics"), calls)
        assertEquals(
            listOf(
                RecognitionStage.FINGERPRINT,
                RecognitionStage.ACRCLOUD,
                RecognitionStage.MELODY,
                RecognitionStage.LYRICS,
            ),
            stages,
        )
        assertTrue(result is RecognitionResult.Match)
        result as RecognitionResult.Match
        assertEquals(RecognitionStage.LYRICS, result.stage)
        assertEquals("look how they shine for you", result.song.searchQuery)
        assertEquals("look how they shine for you", result.heardLyrics)
    }

    @Test
    fun `a fingerprint match skips every later stage`() = runBlocking {
        val calls = mutableListOf<String>()
        val cascade = IdentificationCascade(
            fingerprint = { calls += "fingerprint"; Result.success(song) },
            acrCloud = { calls += "acrcloud"; Result.success(null) },
            melody = { calls += "melody"; null },
            lyrics = { calls += "lyrics"; Result.success(null) },
        )

        val result = cascade.identify(recording) { contour }

        assertEquals(listOf("fingerprint"), calls)
        assertTrue(result is RecognitionResult.Match)
        assertEquals(RecognitionStage.FINGERPRINT, (result as RecognitionResult.Match).stage)
        assertEquals(song, result.song)
    }

    @Test
    fun `a hummed melody answers before the lyric stage`() = runBlocking {
        val calls = mutableListOf<String>()
        val cascade = IdentificationCascade(
            fingerprint = { calls += "fingerprint"; Result.success(null) },
            melody = { learned -> calls += "melody"; if (learned == contour) song else null },
            lyrics = { calls += "lyrics"; Result.success(null) },
        )

        val result = cascade.identify(recording) { contour }

        assertEquals(listOf("fingerprint", "melody"), calls)
        assertEquals(RecognitionStage.MELODY, (result as RecognitionResult.Match).stage)
    }

    @Test
    fun `a match teaches the melody cache`() = runBlocking {
        val learned = mutableListOf<Pair<RecognizedSong, MelodyContour>>()
        val cascade = IdentificationCascade(
            fingerprint = { Result.success(song) },
            remember = { learnedSong, learnedContour -> learned += learnedSong to learnedContour },
        )

        cascade.identify(recording) { contour }

        assertEquals(listOf(song to contour), learned)
    }

    @Test
    fun `missing desktop speech is a hint, not a failure`() = runBlocking {
        val cascade = IdentificationCascade(
            fingerprint = { Result.success(null) },
            lyrics = { Result.success(null) },
            lyricUnavailable = { "Sung words need a local speech-to-text tool on this computer." },
        )

        val result = cascade.identify(recording) { contour }

        assertTrue(result is RecognitionResult.NoMatch)
        assertEquals(
            "Sung words need a local speech-to-text tool on this computer.",
            (result as RecognitionResult.NoMatch).hint,
        )
    }

    @Test
    fun `a fingerprint that could not reach Shazam is reported when nothing else answers`() = runBlocking {
        val cascade = IdentificationCascade(
            fingerprint = { Result.failure(IllegalStateException("Could not reach Shazam")) },
            lyrics = { Result.success(null) },
        )

        val result = cascade.identify(recording) { contour }

        assertTrue(result is RecognitionResult.Failed)
        assertEquals("Could not reach Shazam", (result as RecognitionResult.Failed).reason)
    }

    @Test
    fun `the desktop extractor degrades gracefully when no speech tool is installed`() = runBlocking {
        val extractor = lyricExtractor()
        if (extractor.isAvailable) {
            // A developer machine with whisper installed exercises the other
            // half; the CI image has none, which is the case being tested.
            assertNull(extractor.unavailableReason)
        } else {
            assertNull(extractor.listen(recording))
            assertTrue("an unavailable extractor must explain itself", !extractor.unavailableReason.isNullOrBlank())
            assertFalse(extractor.isAvailable)
        }
    }
}
