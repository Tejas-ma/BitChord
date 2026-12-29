package com.music.bitchord.data.canvas.prism

import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.canvas.store.ClipRepository
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Prism's clip pipeline, wired to BitChord: the finder picks which seconds,
 * the fetcher downloads only those fragments ([ClipFetch]) and keeps them as a
 * seekable MP4 ([ClipFiles]), the decoder looks at the real frames once
 * ([ClipDecode], supplied by the app), and the row is kept in BitChord's
 * [ClipRepository].
 *
 * One run per song at a time: a prefetch and the foreground search share a
 * [Deferred], and a caller that goes away only cancels its own wait.
 *
 * The row's "why" is the only thing stored on a failure: a transient one
 * (network, timeout, stream, player) is never written, so the next visit asks
 * again.
 */
class PrismClips(
    private val repository: ClipRepository,
    private val finder: ClipFinder,
    private val fetcher: ClipFetcher,
    private val files: ClipFiles,
    /** The player's waits, song by song, from asking to the loop's first frame drawn. */
    val times: CanvasTimes,
    private val log: (String) -> Unit,
    /** Reads a kept loop's real frames; the app's MediaCodec pass. Absent in tests. */
    private val refiner: ClipRefiner? = null,
    /** Called with the song id whenever a clip is saved or found in the cache, including from prefetch. */
    private val onClip: (String) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, Deferred<Outcome>>()

    /** What a run found: the artwork, the row it stored, and whether a new clip was saved. */
    class Stored(val artwork: CanvasArtwork, val clip: VideoClip, val fresh: Boolean = false)

    /** Why a run left without a loop, when the caller needs to tell a miss from a failure. */
    enum class Miss { NONE, STILL, NETWORK, BLOCKED }

    /** What a run ended with: the artwork, or the reason there is none. */
    class Outcome(val artwork: CanvasArtwork?, val miss: Miss = Miss.NONE)

    /**
     * The loop for [song] at up to [height] lines, or null. [allowed] is asked
     * before the network is touched; a loop already on the phone still plays
     * when it says no.
     */
    suspend fun fetch(
        song: Song,
        height: Int,
        allowed: () -> Boolean,
        chorusMs: Long? = null,
        now: Long = System.currentTimeMillis(),
    ): CanvasArtwork? = fetchOutcome(song, height, allowed, chorusMs, now).artwork

    /** Like [fetch], but keeps the reason a loop was not found. */
    suspend fun fetchOutcome(
        song: Song,
        height: Int,
        allowed: () -> Boolean,
        chorusMs: Long? = null,
        now: Long = System.currentTimeMillis(),
    ): Outcome {
        val key = "${song.videoId}|$height"
        val job = inFlight[key] ?: run {
            val fresh = scope.async(start = CoroutineStart.LAZY) { run(song, height, allowed, chorusMs, now) }
            val raced = inFlight.putIfAbsent(key, fresh)
            if (raced != null) {
                raced
            } else {
                fresh.invokeOnCompletion { inFlight.remove(key, fresh) }
                fresh.start()
                fresh
            }
        }
        return job.await()
    }

    /** Looks the song's video up ahead of time, so the player's own ask finds the row done. */
    suspend fun prefetch(song: Song, height: Int, allowed: () -> Boolean, now: Long = System.currentTimeMillis()) {
        if (!allowed()) return
        val job = inFlight["${song.videoId}|$height"] ?: run {
            val fresh = scope.async(start = CoroutineStart.LAZY) { run(song, height, allowed, null, now) }
            val raced = inFlight.putIfAbsent("${song.videoId}|$height", fresh)
            if (raced != null) {
                raced
            } else {
                fresh.invokeOnCompletion { inFlight.remove("${song.videoId}|$height", fresh) }
                fresh.start()
                fresh
            }
        }
        job.await()
    }

    /** The player's last wait, step by step. */
    val lastTimes: String? get() = times.last

    private suspend fun run(
        song: Song,
        height: Int,
        allowed: () -> Boolean,
        chorusMs: Long?,
        now: Long,
    ): Outcome {
        val run = times.asked(song.videoId)
        run.step("cover")
        run.step("wait")
        return try {
            val miss = MissHolder()
            val stored = loopFor(song, height, allowed, chorusMs, now, retried = false, run, miss)
            if (stored == null) {
                run.end("no loop")
                Outcome(null, miss.reason)
            } else {
                times.handed(run, stored.artwork.url)
                // A cache hit is not a new clip: waking listeners again would
                // reload the same row and feed back into this lookup for ever.
                if (stored.fresh) onClip(song.videoId)
                Outcome(stored.artwork, Miss.NONE)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            run.end("failed")
            log("clip: none (${failure.message})")
            Outcome(null, Miss.NETWORK)
        }
    }

    private class MissHolder(var reason: Miss = Miss.NONE)

    private suspend fun loopFor(
        song: Song,
        height: Int,
        allowed: () -> Boolean,
        chorusMs: Long?,
        now: Long,
        retried: Boolean,
        run: CanvasTimes.Run,
        miss: MissHolder,
    ): Stored? {
        var row = repository.row(song.videoId, now)
        if (needsFinding(row, now) && allowed()) {
            row = find(
                song, row, height, chorusMs, now,
                steps = { s -> run.note("find", s) },
                onFailure = { miss.reason = Miss.NETWORK },
            ) ?: row
        }
        run.step("find")
        var clip = row?.clip() ?: run {
            if (miss.reason == Miss.NONE) miss.reason = missFromWhy(row?.why)
            log("clip: none (${row?.why?.lowercase() ?: NoClip.NO_VIDEO.name.lowercase()})")
            return null
        }
        var got = fetcher.fetch(clip.videoId, clip.startMs, clip.endMs, height, saved = false, allowed = allowed)
        run.step("fetch")
        run.note("fetch", fetchNote(got))
        if (got is ClipFetch.None && got.why in GONE && allowed() && row?.picked != true) {
            // The video went away or changed under the row: look once more, and take what that finds.
            row = find(
                song, row, height, chorusMs, now,
                steps = { s -> run.note("find", s) },
                onFailure = { miss.reason = Miss.NETWORK },
            ) ?: return null
            run.step("find")
            clip = row.clip() ?: return null
            got = fetcher.fetch(clip.videoId, clip.startMs, clip.endMs, height, saved = false, allowed = allowed)
            run.step("fetch")
            run.note("fetch", fetchNote(got))
        }
        if (got !is ClipFetch.Got) {
            val none = got as ClipFetch.None
            // Why it is a network miss, not just that it is one: the class and
            // message, or the HTTP status, is what tells a flaky link from a
            // block. Nothing about this is stored — it is only the log line.
            val detail = none.detail.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
            log("clip: none (${none.why.name.lowercase()})$detail")
            miss.reason = missFromFetch(none)
            return null
        }
        var loop = loopIn(clip, got.startMs, got.endMs, got.keyFramesMs).copy(height = got.height)
        val current = row ?: return null
        // The second look, on the real frames, once per loop and before it is ever shown.
        if (!loop.refined && got.file.path !in unreadable) {
            val judged = try {
                refiner?.refine(got.file, loop)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            run.step("decode")
            run.note("decode", when {
                judged == null -> "not read"
                judged.flashing -> "flashing"
                judged.closeUp -> "close-up"
                else -> "calm"
            })
            when {
                judged == null -> if (refiner != null) unreadable += got.file.path
                judged.flashing -> {
                    // A part the listener picked is kept: an automatic pass must
                    // not replace their choice with another part.
                    if (current.picked) {
                        loop = loop.copy(refined = true, crops = judged.crops)
                    } else {
                    // Another part of the same video, once; if that flashes too (or there is none), no loop.
                    val next = current.otherParts().firstOrNull { it != current.startMs }
                    if (next == null || retried) {
                        repository.putRow(clipRow(song.videoId, null, NoClip.FLASHING, current, now, videoType = current.videoType))
                        run.step("write")
                        log("clip: none (${NoClip.FLASHING.name.lowercase()})")
                        miss.reason = Miss.NONE
                        return null
                    }
                    repository.putRow(
                        current.copy(
                            startMs = next,
                            endMs = next + ClipLimits.PICK_LENGTH_MS,
                            refined = false,
                            picked = false,
                            crops = "",
                            windows = current.otherParts().filter { it != next && it != current.startMs }.joinToString(","),
                        ),
                    )
                    run.step("write")
                    return loopFor(song, height, allowed, chorusMs, now, retried = true, run, miss)
                    }
                }
                // Mostly a face filling the frame: the next part is tried once, unless the listener picked this one.
                judged.closeUp && !retried && !current.picked && allowed() &&
                    current.otherParts().any { it != current.startMs } -> {
                    val next = current.otherParts().first { it != current.startMs }
                    repository.putRow(
                        current.copy(
                            startMs = next,
                            endMs = next + ClipLimits.PICK_LENGTH_MS,
                            refined = false,
                            crops = "",
                            windows = (current.otherParts().filter { it != next && it != current.startMs } + current.startMs)
                                .joinToString(","),
                        ),
                    )
                    run.step("write")
                    return loopFor(song, height, allowed, chorusMs, now, retried = true, run, miss)
                }
                else -> loop = loop.copy(
                    endMs = judged.endMs.coerceIn(loop.startMs + 1, got.endMs.coerceAtLeast(loop.startMs + 1)),
                    cropX = judged.cropX ?: loop.cropX,
                    refined = true,
                    crops = judged.crops,
                )
            }
        }
        var wrote = false
        if (loop.startMs != current.startMs || loop.endMs != current.endMs || got.height != current.height ||
            got.itag != current.itag || loop.cropX != current.cropX || loop.refined != current.refined ||
            SceneCrop.encode(loop.crops) != current.crops
        ) {
            repository.putRow(
                current.copy(
                    startMs = loop.startMs,
                    endMs = loop.endMs,
                    height = got.height,
                    itag = got.itag,
                    cropX = loop.cropX,
                    refined = loop.refined,
                    crops = SceneCrop.encode(loop.crops),
                    checkedAt = now,
                ),
                file = got.file,
            )
            wrote = true
        }
        run.step("write")
        log(
            "clip: saved ${loop.startMs / 1000}-${loop.endMs / 1000}s via ${got.itag} " +
                "${got.height}x${(got.height * 16 / 9)} avc1",
        )
        return Stored(
            artwork = CanvasArtwork(
                url = fileUrl(got.file, loop),
                title = song.title,
                artist = song.artist,
                album = song.albumName,
                source = CanvasSource.BITCHORD,
            ),
            clip = loop,
            // Only a newly fetched or newly written loop is a new clip; a row
            // read straight back from the cache is not.
            fresh = got.fromNetwork || wrote,
        )
    }

    private suspend fun find(
        song: Song, old: ClipRow?, height: Int, chorusMs: Long?, now: Long,
        steps: (String) -> Unit = {}, onFailure: () -> Unit = {},
    ): ClipRow? = try {
        val found = finder.findWithCost(song, old, height, chorusMs, now)
        steps(found.steps)
        found.row.also { repository.putRow(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Offline or a hiccup: what was known stays, and it is asked again next time.
        log("clip: find failed for ${song.videoId} — ${e.message}")
        onFailure()
        null
    }

    private fun missFromWhy(why: String?): Miss = when (why?.uppercase()) {
        NoClip.STILL.name -> Miss.STILL
        else -> Miss.NONE
    }

    private fun missFromFetch(got: ClipFetch.None): Miss = when (got.why) {
        ClipFetch.Why.NETWORK -> Miss.NETWORK
        ClipFetch.Why.NOT_ALLOWED -> Miss.BLOCKED
        else -> Miss.NONE
    }

    private fun fetchNote(got: ClipFetch): String = when (got) {
        is ClipFetch.Got -> if (got.fromNetwork) "network: ${got.steps}" else "kept"
        is ClipFetch.None -> "none: ${got.why.name.lowercase()}"
    }

    /** Files this phone couldn't read frames from: not tried again until the app restarts. */
    private val unreadable = java.util.Collections.synchronizedSet(HashSet<String>())

    companion object {
        private val GONE = setOf(ClipFetch.Why.UNPLAYABLE, ClipFetch.Why.OUT_OF_RANGE, ClipFetch.Why.NO_STREAM)

        /** A guess is asked again after Prism's recheck period. */
        const val CLIP_RECHECK_MS = 7L * 86_400_000L

        fun needsFinding(row: ClipRow?, now: Long): Boolean =
            row == null || (row.videoId == null && now - row.checkedAt > CLIP_RECHECK_MS)

        /**
         * The loop inside a kept file: it must start on a key frame, so the
         * wanted start moves to the nearest key frame that leaves at least
         * [ClipLimits.MIN_LOOP_MS] before the file ends, and the length stays
         * within 5 to 9 s. A loop already cut to the real frames keeps its end.
         */
        fun loopIn(want: VideoClip, fileStartMs: Long, fileEndMs: Long, keyFramesMs: List<Long>): VideoClip {
            val keys = (keyFramesMs + fileStartMs).filter { it >= fileStartMs && it + ClipLimits.MIN_LOOP_MS <= fileEndMs }
                .distinct().sorted()
            val start = keys.minWithOrNull(compareBy<Long>({ kotlin.math.abs(it - want.startMs) }, { it })) ?: fileStartMs
            val end = if (want.refined && start == want.startMs) {
                want.endMs.coerceIn(start + 1, fileEndMs.coerceAtLeast(start + 1))
            } else {
                (start + want.lengthMs.coerceIn(ClipLimits.MIN_LOOP_MS, ClipLimits.MAX_LOOP_MS))
                    .coerceAtMost(fileEndMs.coerceAtLeast(start + 1))
            }
            val kept = want.refined && start == want.startMs
            return want.copy(
                startMs = start,
                endMs = end,
                fileStartMs = fileStartMs,
                refined = kept,
                crops = if (kept) want.crops else emptyList(),
            )
        }

        /** The file's address for the player; the loop's seconds ride along so another part is another clip. */
        fun fileUrl(file: File, loop: VideoClip): String = "file://" + file.absolutePath + "#" + loop.startMs + "-" + loop.endMs
    }
}
