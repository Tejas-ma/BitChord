package com.music.bitchord.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.VersionTimeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * How a music video's timeline maps onto the audio version's timeline, whose
 * lyrics are shown in fullscreen video.
 *
 * [timeMap] is YouTube Music's own pairing (per-stretch, so intros and cuts
 * map individually). When it is absent, [offsetMs] is the measured shift with
 * the sign "audio time = video time + offsetMs". [failed] says neither was
 * available, so the manual lyrics offset control should be offered.
 */
data class VideoLyricTiming(
    val timeMap: VersionTimeMap? = null,
    val offsetMs: Long? = null,
    val failed: Boolean = false,
) {
    val revision: Long
        get() = (timeMap?.hashCode()?.toLong() ?: 0L) * 31L +
            (offsetMs ?: Long.MIN_VALUE) + if (failed) 1L else 0L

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
            value = VideoLyricTiming(timeMap = map, failed = false)
            return@produceState
        }
        val measured = withContext(Dispatchers.IO) {
            runCatching { PlayerPlatform.host.versionAlignmentOffsetMs(song, audio) }.getOrNull()
        }
        value = VideoLyricTiming(offsetMs = measured, failed = measured == null)
    }
    return timing
}
