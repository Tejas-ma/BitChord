package com.music.bitchord.data.canvas

import com.music.bitchord.data.canvas.discover.ClipFinder
import com.music.bitchord.data.canvas.discover.FrameScorer
import com.music.bitchord.data.canvas.discover.StoryboardDecoder
import com.music.bitchord.data.canvas.discover.StoryboardLevel
import com.music.bitchord.data.canvas.fetch.ClipFetcher
import com.music.bitchord.data.canvas.refine.LoopBoundary
import com.music.bitchord.data.canvas.refine.LoopRefiner
import com.music.bitchord.data.canvas.store.ClipRepository
import com.music.bitchord.data.canvas.store.StoredClip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.util.concurrent.ConcurrentHashMap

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
    /**
     * Where YouTube's "Most replayed" bump begins for a video, or null when it
     * has no curve. Supplied by the platform: the curve is parsed in the app,
     * and nothing here may depend on it.
     */
    private val hintStartMs: suspend (String) -> Long? = { null },
    /**
     * Turns the cut bytes into the file that is stored, or null when they
     * cannot be: the platform's one chance to remux them into something a
     * player can seek in from zero. The default stores the cut exactly as
     * fetched, which is what the desktop does.
     */
    private val finalize: suspend (bytes: ByteArray, startMs: Long, endMs: Long) -> ByteArray? =
        { bytes, _, _ -> bytes },
    private val log: (String) -> Unit = {},
) {

    private val finder = ClipFinder(http)
    private val fetcher = ClipFetcher(http)

    /**
     * Runs in flight, one per video.
     *
     * A prefetch and the foreground search for the same track would otherwise
     * fetch the watch page, the storyboard and the stream twice. The scope is
     * the loop's own, so a caller that goes away — the listener skipping past
     * the track — does not cancel the run another caller is waiting on.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, Deferred<StoredClip?>>()

    private companion object {
        /** A highlight is about a chorus long; the same length the scored path targets. */
        const val CURVE_WINDOW_MS = 15_000L

        /** Mirrors the app's `BestPart` bounds; shared code cannot import it. */
        const val FALLBACK_SKIP_HEAD_MS = 5_000L
        const val FALLBACK_SKIP_TAIL_MS = 30_000L

        /** The reasons [FrameScorer] can give, in the order the diagnostic prints them. */
        val REASONS = listOf("still", "flashing", "letterboxed", "dark", "short", "motion", "bright")
    }

    /**
     * A cut this platform could not turn into a file worth storing.
     *
     * It is not a miss: nothing was learned about the video, only that the
     * bytes on hand could not be remuxed, so it must neither fall through to
     * the scored pipeline nor be remembered.
     */
    private class UnplayableCut : Exception()

    /**
     * The clip for [videoId], or null when it has none. Never throws.
     *
     * Concurrent callers share one run per video id: whoever arrives second
     * awaits the first caller's [Deferred] rather than repeating the work.
     */
    suspend fun find(videoId: String): StoredClip? {
        if (videoId.isBlank()) return null
        repository.get(videoId)?.takeIf { it.found }?.let { return it }
        val job = inFlight[videoId] ?: run {
            val fresh = scope.async(start = CoroutineStart.LAZY) { runFind(videoId) }
            val raced = inFlight.putIfAbsent(videoId, fresh)
            if (raced != null) {
                raced
            } else {
                fresh.invokeOnCompletion { inFlight.remove(videoId, fresh) }
                fresh.start()
                fresh
            }
        }
        return job.await()
    }

    /** The work [find] shares; one run per video id at a time. */
    private suspend fun runFind(videoId: String): StoredClip? {
        val stored = repository.get(videoId)
        if (stored != null && stored.found) return stored
        return try {
            // A remembered miss is only about the scored pipeline — the curve
            // path writes no negative answer, and its curve is disk-cached —
            // so the window it names is still worth one cheap attempt before
            // standing on the "no".
            if (stored != null) return findFromCurve(videoId)
            // YouTube already knows which part of a music video people listen
            // to: its "Most replayed" curve marks the chorus, so a window cut
            // there needs no storyboard, no flash scoring and no refinement —
            // and, unlike them, it cannot land on a still. An art track has a
            // storyboard and a curve but nothing that moves in either; the
            // caller resolving the music video's id is what fixes that. When
            // there is no curve, or the cut fails, the pipeline below is
            // exactly as it was.
            findFromCurve(videoId)?.let { return it }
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
            // Why the scoring came up empty is the only way to tell a track
            // with nothing to show from a threshold that is too strict. The
            // counts are printed even at zero: a missing reason would otherwise
            // read as "not evaluated" rather than "did not fire".
            var rejected: Map<String, Int> = emptyMap()
            val window = FrameScorer.bestWindow(frames) { counts -> rejected = counts }
            val refined = window?.let { LoopRefiner.refine(frames, it.startMs, it.endMs) }
            if (window == null) {
                log(
                    "highlight: no scorable window for $videoId at ${level.width}px (" +
                        REASONS.joinToString(" ") { "$it=${rejected[it] ?: 0}" } + ")",
                )
            } else if (refined == null) {
                log("highlight: window rejected while refining $videoId")
            }
            // Scoring is a filter, not a verdict: a video whose stills cannot
            // be scored still has a chorus, and a window guessed from the
            // song's shape beats no loop at all. A fallback that fails is not
            // remembered either — it says nothing about the track.
            val fallback = refined == null
            val boundary = refined ?: fallbackBoundary(candidate.durationMs)
            val source = streamFor(videoId) ?: run {
                log("highlight: no video-only stream for $videoId")
                return null
            }
            if (fallback) {
                log(
                    "canvas: fallback window ${boundary.startMs / 1000}s-" +
                        "${boundary.endMs / 1000}s (no scorable window)",
                )
            }
            val clip = fetcher.fetch(source, boundary.startMs, boundary.endMs) ?: run {
                log("highlight: could not cut ${boundary.startMs}..${boundary.endMs} for $videoId")
                return null
            }
            // A cut the platform cannot turn into a playable file is no loop,
            // but it says nothing about the video: never remembered as a miss.
            val bytes = finalize(clip.bytes, clip.startMs, clip.endMs) ?: throw UnplayableCut()
            val file = repository.saveHit(videoId, bytes, clip.startMs, clip.endMs) ?: return null
            StoredClip(
                videoId = videoId,
                file = file,
                startMs = clip.startMs,
                endMs = clip.endMs,
                found = true,
            )
        } catch (unplayable: UnplayableCut) {
            log("highlight: could not remux the cut for $videoId; not remembered")
            null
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
     * The clip cut at [videoId]'s most-replayed window, or null.
     *
     * Deliberately writes no negative answer: an absent curve is a statement
     * about the request, not about the video — it can time out, or come back
     * empty because the upload is new — and the scored pipeline that follows
     * is the one that decides what is worth remembering. A failed cut falls
     * through the same way, once, which is why this returns rather than retries.
     */
    private suspend fun findFromCurve(videoId: String): StoredClip? {
        val start = try {
            hintStartMs(videoId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            log("highlight: curve lookup failed for $videoId — ${failure.message}")
            null
        }
        if (start == null) {
            log("canvas: no curve, scoring")
            return null
        }
        val source = try {
            streamFor(videoId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            log("highlight: curve stream failed for $videoId — ${failure.message}")
            null
        } ?: return null
        val clip = fetcher.fetch(source, start, start + CURVE_WINDOW_MS) ?: run {
            log("highlight: curve cut at ${start / 1000}s failed for $videoId; scoring instead")
            return null
        }
        val bytes = finalize(clip.bytes, clip.startMs, clip.endMs) ?: throw UnplayableCut()
        val file = repository.saveHit(videoId, bytes, clip.startMs, clip.endMs) ?: return null
        log("canvas: heatmap window ${clip.startMs / 1000}s-${clip.endMs / 1000}s (skipped scoring)")
        return StoredClip(
            videoId = videoId,
            file = file,
            startMs = clip.startMs,
            endMs = clip.endMs,
            found = true,
        )
    }

    /**
     * A window for a video whose stills gave no acceptable one.
     *
     * A music video's chorus lands somewhere past its intro, so a window
     * thirty percent in is a better guess than none, and it is clamped the
     * same way the heatmap start is: never into the intro, never off the end.
     * This is a stopgap while the scoring is tuned, not a replacement for it.
     */
    private fun fallbackBoundary(durationMs: Long): LoopBoundary {
        val wanted = maxOf(FALLBACK_SKIP_HEAD_MS, durationMs * 30 / 100)
        val start = wanted
            .coerceAtMost(durationMs - FALLBACK_SKIP_TAIL_MS - CURVE_WINDOW_MS)
            .coerceAtLeast(FALLBACK_SKIP_HEAD_MS)
        return LoopBoundary(start, start + CURVE_WINDOW_MS)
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
