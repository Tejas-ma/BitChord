package com.music.bitchord.data.canvas

import com.music.bitchord.data.canvas.discover.ClipFinder
import com.music.bitchord.data.canvas.discover.FrameScorer
import com.music.bitchord.data.canvas.discover.StoryboardDecoder
import com.music.bitchord.data.canvas.discover.StoryboardLevel
import com.music.bitchord.data.canvas.fetch.ClipFetcher
import com.music.bitchord.data.canvas.refine.LoopRefiner
import com.music.bitchord.data.canvas.store.ClipRepository
import com.music.bitchord.data.canvas.store.StoredClip
import kotlinx.coroutines.CancellationException

/**
 * The last animated-cover source before the still sleeve: a ~15s highlight cut
 * from the track's official music video.
 *
 * The work is staged so each stage can say no cheaply:
 *
 *  1. a remembered clip or a remembered miss answers immediately ([repository]);
 *  2. the watch page gives the video's duration and signed storyboard spec;
 *  3. the coarse stills are scored for a moderate-motion, non-flashing window;
 *  4. the finer stills around that window tighten both edges ([LoopRefiner]);
 *  5. a video-only stream is resolved and only the chosen window's byte ranges
 *     are downloaded ([ClipFetcher]);
 *  6. the standalone MP4 goes into the clip cache keyed by video id.
 *
 * Only stages 2 and 3 write a negative answer. A missing storyboard really
 * means this track will never have a highlight; a failed stream resolve or a
 * timed-out range request can be the network, and must be retried next time.
 */
class HighlightLoop(
    private val repository: ClipRepository,
    private val decoder: StoryboardDecoder,
    private val http: ClipHttp = OkHttpClipHttp,
    private val streamFor: suspend (String) -> ClipFetcher.VideoSource?,
    private val log: (String) -> Unit = {},
) {

    private val finder = ClipFinder(http)
    private val fetcher = ClipFetcher(http)

    /** The clip for [videoId], or null when it has none. Never throws. */
    suspend fun find(videoId: String): StoredClip? {
        if (videoId.isBlank()) return null
        repository.get(videoId)?.let { cached ->
            return if (cached.found) cached else null
        }
        return try {
            val candidate = finder.find(videoId) ?: run {
                log("highlight: no storyboard for $videoId")
                repository.saveMiss(videoId)
                return null
            }
            val level = candidate.storyboard.temporalLevel()
            if (level == null) {
                repository.saveMiss(videoId)
                return null
            }
            val frames = finder.frames(candidate, level, decoder)
            val window = FrameScorer.bestWindow(frames) ?: run {
                log("highlight: no scorable window for $videoId at ${level.width}px")
                repository.saveMiss(videoId)
                return null
            }
            val boundary = LoopRefiner.refine(frames, window.startMs, window.endMs) ?: run {
                log("highlight: window rejected while refining $videoId")
                repository.saveMiss(videoId)
                return null
            }
            val source = streamFor(videoId) ?: run {
                log("highlight: no video-only stream for $videoId")
                return null
            }
            val clip = fetcher.fetch(source, boundary.startMs, boundary.endMs) ?: run {
                log("highlight: could not cut ${boundary.startMs}..${boundary.endMs} for $videoId")
                return null
            }
            val file = repository.saveHit(videoId, clip.bytes, clip.startMs, clip.endMs) ?: return null
            StoredClip(
                videoId = videoId,
                file = file,
                startMs = clip.startMs,
                endMs = clip.endMs,
                found = true,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            log("highlight: $videoId failed — ${failure.message}")
            null
        }
    }

    /** Prefetch entry point; identical work, named for the scheduler's call site. */
    suspend fun prefetch(videoId: String) {
        find(videoId)
    }

    /**
     * The level used for both scoring and refinement.
     *
     * Prefers the tightest time sampling available rather than the cheapest
     * spatial one: a two-second still interval is what makes a fifteen-second
     * window meaningful, while a ten-second one would score four frames. Ties
     * go to the narrower level, which is cheaper to download.
     */
    private fun com.music.bitchord.data.canvas.discover.Storyboard.temporalLevel(): StoryboardLevel? {
        val usable = levels.filter { it.width > 0 && it.height > 0 && it.frameCount > 0 }
        if (usable.isEmpty()) return null
        val timed = usable.filter { it.intervalMs > 0 }
        return (timed.ifEmpty { usable })
            .minWithOrNull(compareBy<StoryboardLevel> { it.intervalMs }.thenBy { it.width })
    }
}
