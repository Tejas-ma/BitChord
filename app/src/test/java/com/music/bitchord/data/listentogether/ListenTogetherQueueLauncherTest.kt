package com.music.bitchord.data.listentogether

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenTogetherQueueLauncherTest {

    private fun tracks(count: Int) = (1..count).map { index ->
        PartyTrack(
            videoId = "v$index",
            title = "Song $index",
            artist = "Artist $index",
            thumbnailUrl = "https://example.test/art/$index.jpg",
            durationMs = 180_000L,
        )
    }

    @Test
    fun queueIsLimitedTo26TracksForLargePlaylists() {
        for (count in listOf(1, 26, 100, 500)) {
            val plan = PartyQueueLimits.planSetQueue(tracks(count), 0)
            assertEquals(minOf(count, 26), plan.tracks.size)
            assertEquals(count, plan.total)
            assertEquals(count > 26, plan.shortened)
            assertEquals(count - minOf(count, 26), plan.dropped)
            assertTrue(PartyQueueLimits.setQueueFrameBytes(plan.tracks, plan.index) <= PartyQueueLimits.MAX_FRAME_BYTES)
        }
    }

    @Test
    fun oversizedTrackMetadataIsTrimmedUnder16Kb() {
        val longText = "A".repeat(900)
        val bulky = (1..26).map { index ->
            PartyTrack(
                videoId = "v$index",
                title = longText,
                artist = longText,
                thumbnailUrl = "https://example.test/$longText",
                durationMs = 180_000L,
            )
        }
        val plan = PartyQueueLimits.planSetQueue(bulky, 0)
        assertTrue(plan.shortened)
        assertTrue(plan.tracks.size in 1..25)
        assertTrue(PartyQueueLimits.setQueueFrameBytes(plan.tracks, plan.index) <= PartyQueueLimits.MAX_FRAME_BYTES)
        assertTrue(PartyQueueLimits.planQueueAdd(bulky, false).tracks.size <= PartyQueueLimits.MAX_UPCOMING_TRACKS)
    }

    @Test
    fun slowServerWaitsPastEightSecondsThenSendsAndConfirms() = runTest {
        val state = MutableStateFlow(ListenTogether.State())
        var sendQueueCalls = 0
        var sendTrackCalls = 0
        val launcher = ListenTogetherQueueLauncher(
            state = state,
            createParty = {
                state.value = state.value.copy(code = "ABCDEF", connection = ListenTogether.Connection.CONNECTING)
                Result.success("ABCDEF")
            },
            sendQueue = { list, index ->
                sendQueueCalls++
                val plan = PartyQueueLimits.planSetQueue(list, index)
                state.value = state.value.copy(
                    queue = PartyQueue(seq = 1, index = 0, items = plan.tracks),
                )
                plan
            },
            sendTrack = { track, _, playing ->
                sendTrackCalls++
                state.value = state.value.copy(
                    playback = state.value.playback.copy(
                        seq = 1,
                        track = track,
                        isPlaying = playing,
                    ),
                )
            },
            connectTimeoutMs = 60_000L,
            confirmTimeoutMs = 5_000L,
        )
        val result = CompletableDeferred<ListenTogetherQueueResult>()
        launch {
            result.complete(launcher.launch(tracks(100), confirmReplace = { true }))
        }
        // The server wakes up 20 seconds after the room was created: past the
        // old 8-second cut-off, and still inside the new wait.
        launch {
            delay(20_000L)
            state.value = state.value.copy(connection = ListenTogether.Connection.LIVE)
        }
        runCurrent()
        assertEquals(0, sendQueueCalls)
        advanceUntilIdle()
        assertEquals(1, sendQueueCalls)
        assertEquals(1, sendTrackCalls)
        val started = result.await() as ListenTogetherQueueResult.Started
        assertEquals(26, started.sentTracks)
        assertEquals(100, started.totalTracks)
        assertTrue(started.shortened)
    }

    @Test
    fun noInternetFailsAndRetryWorks() = runTest {
        val state = MutableStateFlow(ListenTogether.State())
        var attempts = 0
        val launcher = ListenTogetherQueueLauncher(
            state = state,
            createParty = {
                attempts++
                if (attempts == 1) {
                    Result.failure(IllegalStateException("No internet"))
                } else {
                    state.value = state.value.copy(code = "ABCDEF", connection = ListenTogether.Connection.LIVE)
                    Result.success("ABCDEF")
                }
            },
            sendQueue = { list, index ->
                val plan = PartyQueueLimits.planSetQueue(list, index)
                state.value = state.value.copy(queue = PartyQueue(seq = 1, index = 0, items = plan.tracks))
                plan
            },
            sendTrack = { track, _, playing ->
                state.value = state.value.copy(playback = state.value.playback.copy(seq = 1, track = track, isPlaying = playing))
            },
            connectTimeoutMs = 5_000L,
            confirmTimeoutMs = 5_000L,
        )
        val first = launcher.launch(tracks(1), confirmReplace = { true })
        assertTrue(first is ListenTogetherQueueResult.Failed)
        assertEquals("No internet", (first as ListenTogetherQueueResult.Failed).message)
        val retry = launcher.launch(tracks(1), confirmReplace = { true })
        assertTrue(retry is ListenTogetherQueueResult.Started)
    }

    @Test
    fun connectTimeoutFailsForRetry() = runTest {
        val state = MutableStateFlow(
            ListenTogether.State(code = "ABCDEF", connection = ListenTogether.Connection.CONNECTING),
        )
        var sendQueueCalls = 0
        val launcher = ListenTogetherQueueLauncher(
            state = state,
            sendQueue = { list, index ->
                sendQueueCalls++
                PartyQueueLimits.planSetQueue(list, index)
            },
            connectTimeoutMs = 30_000L,
            confirmTimeoutMs = 5_000L,
        )
        val result = launcher.launch(tracks(1), confirmReplace = { true })
        assertTrue(result is ListenTogetherQueueResult.Failed)
        assertEquals(0, sendQueueCalls)
    }

    @Test
    fun hostOnlyPartyTellsGuestWithoutAskingOrSending() = runTest {
        val state = MutableStateFlow(
            ListenTogether.State(
                code = "ABCDEF",
                hostOnlyControl = true,
                you = PartyMember(memberId = "guest", isHost = false),
                connection = ListenTogether.Connection.LIVE,
            ),
        )
        var asked = false
        var sent = false
        val launcher = ListenTogetherQueueLauncher(
            state = state,
            sendQueue = { list, index ->
                sent = true
                PartyQueueLimits.planSetQueue(list, index)
            },
        )
        val result = launcher.launch(tracks(1), confirmReplace = { asked = true; true })
        assertEquals(ListenTogetherQueueResult.HostOnly, result)
        assertTrue(!asked)
        assertTrue(!sent)
    }

    @Test
    fun existingRoomAsksBeforeReplacingAndCancelSendsNothing() = runTest {
        val state = MutableStateFlow(
            ListenTogether.State(
                code = "ABCDEF",
                you = PartyMember(memberId = "host", isHost = true),
                connection = ListenTogether.Connection.LIVE,
            ),
        )
        var asked = 0
        var sent = 0
        val launcher = ListenTogetherQueueLauncher(
            state = state,
            sendQueue = { list, index ->
                sent++
                PartyQueueLimits.planSetQueue(list, index).also {
                    state.value = state.value.copy(queue = PartyQueue(seq = 1, index = 0, items = it.tracks))
                }
            },
            sendTrack = { track, _, playing ->
                state.value = state.value.copy(playback = state.value.playback.copy(seq = 1, track = track, isPlaying = playing))
            },
        )
        val cancelled = launcher.launch(tracks(1), confirmReplace = { asked++; false })
        assertEquals(ListenTogetherQueueResult.Cancelled, cancelled)
        assertEquals(1, asked)
        assertEquals(0, sent)

        val started = launcher.launch(tracks(1), confirmReplace = { asked++; true })
        assertTrue(started is ListenTogetherQueueResult.Started)
        assertEquals(2, asked)
        assertEquals(1, sent)
    }

    @Test
    fun doubleTapOnlyCreatesOneRoom() = runTest {
        val state = MutableStateFlow(ListenTogether.State())
        val gate = CompletableDeferred<Unit>()
        var creates = 0
        val launcher = ListenTogetherQueueLauncher(
            state = state,
            createParty = {
                creates++
                gate.await()
                state.value = state.value.copy(
                    code = "ABCDEF",
                    connection = ListenTogether.Connection.LIVE,
                    queue = PartyQueue(seq = 1, index = 0, items = tracks(1)),
                )
                Result.success("ABCDEF")
            },
            sendQueue = { list, index ->
                val plan = PartyQueueLimits.planSetQueue(list, index)
                state.value = state.value.copy(queue = state.value.queue.copy(seq = 2, items = plan.tracks))
                plan
            },
            sendTrack = { track, _, playing ->
                state.value = state.value.copy(
                    playback = state.value.playback.copy(seq = 2, track = track, isPlaying = playing),
                )
            },
        )
        val first = CompletableDeferred<ListenTogetherQueueResult>()
        val second = CompletableDeferred<ListenTogetherQueueResult>()
        launch { first.complete(launcher.launch(tracks(1), confirmReplace = { true })) }
        runCurrent()
        launch { second.complete(launcher.launch(tracks(1), confirmReplace = { true })) }
        runCurrent()
        assertEquals(ListenTogetherQueueResult.Busy, second.await())
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(first.await() is ListenTogetherQueueResult.Started)
        assertEquals(1, creates)
    }
}
