package com.music.bitchord.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricStartAlignment
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.VersionAlignment
import com.music.bitchord.data.model.VersionTimeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Under this confidence the alignment is treated as a weak match. */
internal const val VIDEO_LYRIC_WEAK_CONFIDENCE = 0.55

/**
 * How a music video's timeline maps onto the audio version's timeline, whose
 * lyrics are shown in fullscreen video.
 *
 * [timeMap] is YouTube Music's own pairing or the measured piecewise map (so
 * intros, skits and cuts each map individually). When it is absent, [offsetMs]
 * is the measured shift with the sign "audio time = video time + offsetMs".
 * [matchedRanges] are the video stretches that actually match the song;
 * positions outside them hide the lyrics. [firstVocalStartMs] is the fallback
 * for a weak match: the first sustained vocal in the audio release, used to
 * pull the first real sung line into place.
 */
data class VideoLyricTiming(
    val timeMap: VersionTimeMap? = null,
    val offsetMs: Long? = null,
    val failed: Boolean = false,
    val confidence: Double? = null,
    val matchedRanges: List<VersionAlignment.MatchedRange> = emptyList(),
    val firstVocalStartMs: Long? = null,
) {
    val revision: Long
        get() = (timeMap?.hashCode()?.toLong() ?: 0L) * 31L +
            (offsetMs ?: Long.MIN_VALUE) +
            ((confidence ?: -1.0) * 1_000_000.0).toLong() * 7L +
            (firstVocalStartMs ?: -1L) * 13L +
            matchedRanges.hashCode() * 17L +
            if (failed) 1L else 0L

    /** True when nothing solid matched and the manual sync controls should show. */
    val weakMatch: Boolean
        get() = timeMap == null && offsetMs == null ||
            (confidence != null && confidence < VIDEO_LYRIC_WEAK_CONFIDENCE)

    /** Video timeline -> audio timeline. */
    fun videoToAudio(positionMs: Long): Long = when {
        timeMap != null -> timeMap.map(positionMs).coerceAtLeast(0L)
        offsetMs != null -> (positionMs + offsetMs).coerceAtLeast(0L)
        else -> positionMs.coerceAtLeast(0L)
    }

    /** Audio timeline -> video timeline, the inverse used when tapping a line. */
    fun audioToVideo(positionMs: Long): Long = when {
        timeMap != null -> timeMap.inverted().map(positionMs).coerceAtLeast(0L)
        offsetMs != null -> (positionMs - offsetMs).coerceAtLeast(0L)
        else -> positionMs.coerceAtLeast(0L)
    }

    /**
     * Whether [videoPositionMs] falls inside a stretch that matches the audio
     * version. An offset-only alignment carries no ranges, so it counts as
     * always in song.
     */
    fun inSong(videoPositionMs: Long): Boolean =
        matchedRanges.isEmpty() ||
            matchedRanges.any { videoPositionMs >= it.videoStartMs && videoPositionMs <= it.videoEndMs }

    companion object {
        fun rangesOf(map: VersionTimeMap): List<VersionAlignment.MatchedRange> =
            map.segments.map {
                VersionAlignment.MatchedRange(
                    videoStartMs = it.fromStartMs,
                    videoEndMs = it.fromStartMs + it.durationMs,
                    audioStartMs = it.toStartMs,
                )
            }
    }
}

internal fun videoToAudioPosition(positionMs: Long, timing: VideoLyricTiming?): Long =
    timing?.videoToAudio(positionMs) ?: positionMs

internal fun audioToVideoPosition(positionMs: Long, timing: VideoLyricTiming?): Long =
    timing?.audioToVideo(positionMs) ?: positionMs

/** The position lyrics read at: video mapped to audio, then the user's offset once. */
internal fun lyricPositionAt(videoPositionMs: Long, timing: VideoLyricTiming?, userOffsetMs: Int): Long =
    adjustedLyricsPosition(videoToAudioPosition(videoPositionMs, timing), userOffsetMs)

/** The player seek for an audio-timeline lyric line: user offset undone, then audio mapped back to video. */
internal fun lyricSeekPosition(lineTimeMs: Long, timing: VideoLyricTiming?, userOffsetMs: Int): Long =
    audioToVideoPosition(adjustedLyricsSeekTarget(lineTimeMs, userOffsetMs), timing)

/**
 * Lyric lines as the fullscreen video should show them: when the match is weak
 * and a sustained vocal start is known, the first real sung line is pulled
 * onto it (credits, gaps and spoken cues are ignored).
 */
internal fun videoLyricLinesFor(lines: List<LyricLine>, timing: VideoLyricTiming?): List<LyricLine> {
    if (timing == null || !timing.weakMatch) return lines
    val vocalStart = timing.firstVocalStartMs ?: return lines
    return LyricStartAlignment.alignFirstLineToVocalStart(lines, vocalStart)
}

/**
 * Resolves the audio version and its alignment for a music-video track. Null
 * for ordinary audio tracks. Runs off the main thread; the audio row is
 * cached in [YtMusicRepository].
 */
@Composable
internal fun rememberVideoLyricTiming(song: Song): VideoLyricTiming? {
    val timing by produceState<VideoLyricTiming?>(initialValue = null, song.videoId, song.isVideo) {
        if (!song.isVideo) {
            value = null
            return@produceState
        }
        val audio = withContext(Dispatchers.IO) {
            runCatching { YtMusicRepository.resolveAudio(song) }.getOrNull()
        }
        if (audio == null || audio.videoId == song.videoId || audio.isVideo) {
            value = VideoLyricTiming(failed = true)
            return@produceState
        }
        val map = YtMusicRepository.versionTimeMap(song.videoId, audio.videoId)
        if (map != null) {
            value = VideoLyricTiming(
                timeMap = map,
                failed = false,
                confidence = 1.0,
                matchedRanges = VideoLyricTiming.rangesOf(map),
            )
            return@produceState
        }
        val alignment = withContext(Dispatchers.IO) {
            runCatching { PlayerPlatform.host.versionLyricAlignment(song, audio) }.getOrNull()
                ?: runCatching {
                    PlayerPlatform.host.versionAlignmentOffsetMs(song, audio)?.let {
                        VersionAlignment.LyricAlignment(offsetMs = it)
                    }
                }.getOrNull()
        }
        if (alignment == null) {
            TrackLog.w("VideoLyricTiming", "No lyric alignment for '${song.title}' (${song.videoId})", song.videoId)
            value = VideoLyricTiming(failed = true)
            return@produceState
        }
        val confidence = alignment.confidence
        val failed = when {
            alignment.timeMap != null -> confidence != null && confidence < VIDEO_LYRIC_WEAK_CONFIDENCE
            alignment.offsetMs != null -> confidence != null && confidence < VIDEO_LYRIC_WEAK_CONFIDENCE
            else -> true
        }
        TrackLog.d(
            "VideoLyricTiming",
            "Lyric timing for '${song.title}': map=${alignment.timeMap != null}, offset=${alignment.offsetMs}, " +
                "confidence=$confidence, ranges=${alignment.matchedRanges.size}, vocal=${alignment.firstVocalStartMs}",
            song.videoId,
        )
        value = VideoLyricTiming(
            timeMap = alignment.timeMap,
            offsetMs = alignment.offsetMs,
            failed = failed,
            confidence = confidence,
            matchedRanges = alignment.matchedRanges,
            firstVocalStartMs = alignment.firstVocalStartMs,
        )
    }
    return timing
}
