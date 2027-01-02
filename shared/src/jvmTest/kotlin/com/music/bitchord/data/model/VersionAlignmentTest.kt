package com.music.bitchord.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.math.abs
import kotlin.random.Random

class VersionAlignmentTest {

    private fun assertNear(expected: Long, actual: Long, tolerance: Long) {
        assertTrue(
            abs(actual - expected) <= tolerance,
            "expected $expected +/- $tolerance but was $actual",
        )
    }

    private fun envelope(size: Int, seed: Int = 1): FloatArray {
        val random = Random(seed)
        return FloatArray(size) { random.nextFloat() }
    }

    @Test
    fun constantOffsetBuildsOneMappedSegment() {
        val audio = envelope(1200, 1)
        // Video starts with a 2 s intro, then matches the song at audio time 0.
        val introFrames = 200 // 2 s at 10 ms
        val video = FloatArray(introFrames + audio.size) { i ->
            val j = i - introFrames
            if (j in audio.indices) audio[j] else 0.01f
        }
        val result = VersionAlignment.align(video, audio)
        val map = result.timeMap
        assertNotNull(map)
        assertTrue(result.confidence > 0.9)
        // A video position 8 s in maps to audio 6 s in.
        assertNear(6_000L, map.map(8_000L), 220L)
        // The first matched stretch starts after the first window, so a position
        // at 5 s is outside every mapped stretch.
        assertTrue(result.matchedRanges.none { 5_000L in it.videoStartMs..it.videoEndMs })
    }

    @Test
    fun cutInTheMiddleCreatesTwoSegments() {
        val audio = envelope(3200, 2)
        // Video: 0..12 s of audio at 0..12 s, then a cut that skips to audio 18 s.
        val video = FloatArray(2400) { i ->
            if (i < 1200) audio[i] else audio[i + 600]
        }
        val result = VersionAlignment.align(video, audio)
        val map = result.timeMap
        assertNotNull(map)
        assertEquals(2, map.segments.size)
        assertNear(2_000L, map.map(2_000L), 120L)
        assertNear(20_000L, map.map(14_000L), 120L)
    }

    @Test
    fun unmatchedIntroStaysOutsideMatchedRanges() {
        val audio = envelope(1600, 3)
        val intro = envelope(600, 4).map { it * 0.05f }.toFloatArray()
        val video = intro + audio
        val result = VersionAlignment.align(video, audio)
        assertNotNull(result.timeMap)
        val ranges = result.matchedRanges
        assertTrue(ranges.isNotEmpty())
        assertTrue(ranges.first().videoStartMs >= 4_000L)
        assertTrue(ranges.first().videoEndMs > ranges.first().videoStartMs)
    }

    @Test
    fun silenceOrNoiseProducesNoMap() {
        val result = VersionAlignment.align(
            FloatArray(800) { 0f },
            envelope(800, 5),
        )
        assertEquals(null, result.timeMap)
        assertTrue(result.matchedRanges.isEmpty())
    }

    @Test
    fun firstSustainedVocalIgnoresShortSpeechBursts() {
        // 0.5 s bursts below the threshold, then a 2 s sustained vocal at 3 s.
        val env = FloatArray(1200) { i ->
            val ms = i * 10
            when {
                ms in 500..1_000 -> 0.6f
                ms in 1_500..2_000 -> 0.7f
                ms in 3_000..5_000 -> 0.9f
                else -> 0.01f
            }
        }
        assertEquals(3_000L, VersionAlignment.firstSustainedVocalStart(env, minDurationMs = 1_200L))
    }

    @Test
    fun firstSustainedVocalReturnsNullForSilence() {
        assertEquals(null, VersionAlignment.firstSustainedVocalStart(FloatArray(500)))
    }
}
