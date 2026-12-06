package com.music.bitchord.data.canvas.schedule

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Warms the next couple of tracks' highlight loops, but only after the
 * listener has settled.
 *
 * Resolving a loop costs a watch-page fetch, a few storyboard images and a
 * video stream lookup; doing that for every track the moment it is queued
 * would fight the current track's own lookup for the network and would spend
 * that work on queue entries people skip straight past. So the first eight
 * seconds of a track are quiet, and a skip cancels the pending job outright.
 *
 * Requests are coalesced per song: a prefetch and an on-demand lookup for the
 * same track share one job, and a repeated prefetch after the settle delay
 * does not start a second download.
 */
class CanvasAhead(
    private val scope: CoroutineScope,
    private val settleMs: Long = 8_000,
    private val ahead: Int = 2,
) {

    private val inFlight = HashMap<String, Deferred<Unit>>()
    private var pending: Job? = null

    /**
     * Called when the playing track changes.
     *
     * [upcoming] is the next songs in play order, as `key to load`. Only the
     * first [ahead] are fetched. Passing an empty list — the end of the queue —
     * just cancels the previous settle window.
     */
    fun onTrackChanged(currentKey: String, upcoming: List<Pair<String, suspend () -> Unit>>) {
        pending?.cancel()
        pending = null
        if (upcoming.isEmpty()) return
        pending = scope.launch {
            delay(settleMs)
            upcoming.take(ahead).forEach { (key, load) ->
                if (key == currentKey) return@forEach
                launch { coalesced(key, load) }
            }
        }
    }

    /** A skip or a closed player: drop the settle job and forget in-flight work. */
    fun cancel() {
        pending?.cancel()
        pending = null
        synchronized(inFlight) {
            inFlight.values.forEach { it.cancel() }
            inFlight.clear()
        }
    }

    /** The upcoming tracks after the one at [index], wrapped to the queue length. */
    fun upcomingFrom(queue: List<String>, index: Int, count: Int = ahead): List<String> {
        if (queue.isEmpty()) return emptyList()
        return (1..count).mapNotNull { step ->
            if (queue.size <= 1) null else queue[(index + step) % queue.size]
        }
    }

    private suspend fun coalesced(key: String, load: suspend () -> Unit) {
        val job = synchronized(inFlight) {
            inFlight[key] ?: scope.async {
                runCatching { load() }
                Unit
            }.also { inFlight[key] = it }
        }
        runCatching { job.await() }
        synchronized(inFlight) {
            if (inFlight[key] === job) inFlight.remove(key)
        }
    }
}
