package com.music.bitchord.data.listentogether

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** What launching a release's queue into Listen together ended with. */
sealed interface ListenTogetherQueueResult {
    data class Started(
        val sentTracks: Int,
        val totalTracks: Int,
        val shortened: Boolean,
    ) : ListenTogetherQueueResult

    data object HostOnly : ListenTogetherQueueResult
    data object Busy : ListenTogetherQueueResult
    data object Cancelled : ListenTogetherQueueResult
    data class Failed(val message: String?) : ListenTogetherQueueResult
}

/**
 * Starts a Listen together room (when needed), sends the release queue once
 * the socket is live, waits for the server to confirm it, and asks the server
 * to start the first song.
 *
 * The client socket opens in the background after [ListenTogether.createParty],
 * and a free party server can take many seconds to wake up. There is no short
 * timeout around the connection: the launcher waits up to [connectTimeoutMs],
 * then reports a failure so the UI can offer Retry.
 */
internal class ListenTogetherQueueLauncher(
    private val state: StateFlow<ListenTogether.State> = ListenTogether.state,
    private val createParty: suspend () -> Result<String> = { ListenTogether.createParty() },
    private val sendQueue: (List<PartyTrack>, Int) -> PartyQueuePlan = ListenTogether::setQueue,
    private val sendTrack: (PartyTrack, Long, Boolean) -> Unit = { track, positionMs, isPlaying ->
        ListenTogether.setTrack(track, positionMs, isPlaying)
    },
    private val connectTimeoutMs: Long = 90_000L,
    private val confirmTimeoutMs: Long = 15_000L,
) {
    private val lock = Any()
    private var running = false

    private data class LiveOutcome(val live: Boolean, val error: String?)

    suspend fun launch(
        tracks: List<PartyTrack>,
        confirmReplace: suspend () -> Boolean,
    ): ListenTogetherQueueResult {
        synchronized(lock) {
            if (running) return ListenTogetherQueueResult.Busy
            running = true
        }
        try {
            if (tracks.isEmpty()) return ListenTogetherQueueResult.Failed(null)
            val before = state.value
            if (before.inParty && before.controlsLocked) return ListenTogetherQueueResult.HostOnly
            if (before.inParty && !confirmReplace()) return ListenTogetherQueueResult.Cancelled

            if (!state.value.inParty) {
                val created = createParty()
                if (created.isFailure) {
                    return ListenTogetherQueueResult.Failed(created.exceptionOrNull()?.message)
                }
            }
            if (state.value.connection != ListenTogether.Connection.LIVE) {
                val live = awaitLive()
                if (!live.live) return ListenTogetherQueueResult.Failed(live.error)
            }
            if (state.value.controlsLocked) return ListenTogetherQueueResult.HostOnly

            val baseQueueSeq = state.value.queue.seq
            val baseError = state.value.error
            val sent = sendQueue(tracks, 0)
            if (sent.tracks.isEmpty()) return ListenTogetherQueueResult.Failed(null)
            val firstIndex = sent.index.coerceIn(sent.tracks.indices)
            val first = sent.tracks[firstIndex]

            val queueState = withTimeoutOrNull(confirmTimeoutMs) {
                state.first { current ->
                    val newError = current.error != null && current.error != baseError
                    newError || (
                        current.queue.seq > baseQueueSeq &&
                            current.queue.items.getOrNull(firstIndex)?.videoId == first.videoId
                        )
                }
            } ?: return ListenTogetherQueueResult.Failed(null)
            if (queueState.error != null && queueState.error != baseError) {
                return ListenTogetherQueueResult.Failed(queueState.error)
            }

            val basePlaybackSeq = queueState.playback.seq
            sendTrack(first, 0L, true)
            val playing = withTimeoutOrNull(confirmTimeoutMs) {
                state.first { current ->
                    val newError = current.error != null && current.error != baseError
                    newError || (
                        current.playback.seq > basePlaybackSeq &&
                            current.playback.track?.videoId == first.videoId &&
                            current.playback.isPlaying
                        )
                }
            } ?: return ListenTogetherQueueResult.Failed(null)
            if (playing.error != null && playing.error != baseError) {
                return ListenTogetherQueueResult.Failed(playing.error)
            }
            return ListenTogetherQueueResult.Started(
                sentTracks = sent.tracks.size,
                totalTracks = sent.total,
                shortened = sent.shortened,
            )
        } finally {
            synchronized(lock) { running = false }
        }
    }

    /** Once live, or the reason it could not connect within the timeout. */
    private suspend fun awaitLive(): LiveOutcome {
        if (state.value.connection == ListenTogether.Connection.LIVE) return LiveOutcome(true, null)
        val baseError = state.value.error
        val outcome = withTimeoutOrNull(connectTimeoutMs) {
            state.first { current ->
                current.connection == ListenTogether.Connection.LIVE ||
                    (current.error != null && current.error != baseError)
            }
        } ?: return LiveOutcome(false, null)
        if (outcome.connection == ListenTogether.Connection.LIVE) return LiveOutcome(true, null)
        return LiveOutcome(false, outcome.error)
    }
}
