package com.music.bitchord.playback

import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasResult
import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperCanvasResolverTest {

    private fun TestScope.workerScope(): CoroutineScope =
        CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())

    private fun song(id: String) = Song(id, "title", "artist", null)

    @Test
    fun `repeated requests for the same song reuse the running job`() = runTest {
        val scope = workerScope()
        val song = song("songA")
        val release = CompletableDeferred<Unit>()
        var lookups = 0
        val published = mutableListOf<String?>()
        val artwork = CanvasArtwork("file:///clip.mp4", source = CanvasSource.BITCHORD)
        val resolver = WallpaperCanvasResolver(
            scope = scope,
            currentSong = { song },
            cached = { null },
            networkAllowed = { true },
            lookup = {
                lookups++
                release.await()
                CanvasResult(artwork)
            },
            lateLookup = { null },
            publish = { published += it },
            log = {},
        )

        resolver.request(song, null)
        runCurrent()
        resolver.request(song, null)
        resolver.request(song, null)
        runCurrent()
        assertEquals("the lookup is not restarted", 1, lookups)

        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, lookups)
        assertEquals(listOf<String?>("file:///clip.mp4"), published)
        scope.cancel()
    }

    @Test
    fun `a late clip republishes only for the current song`() = runTest {
        val scope = workerScope()
        val current = song("songA")
        val artwork = CanvasArtwork("file:///clip.mp4", source = CanvasSource.BITCHORD)
        val published = mutableListOf<String?>()
        val logs = mutableListOf<String>()
        val resolver = WallpaperCanvasResolver(
            scope = scope,
            currentSong = { current },
            cached = { null },
            networkAllowed = { true },
            lookup = { CanvasResult(null) },
            lateLookup = { if (it.videoId == current.videoId) artwork else null },
            publish = { published += it },
            log = { logs += it },
        )

        resolver.onClipReady("songB")
        assertEquals(emptyList<String?>(), published)
        resolver.onClipReady("songA")
        assertEquals(listOf<String?>("file:///clip.mp4"), published)
        assertEquals(
            listOf("wallpaper: canvas bitchord file for songA (late)"),
            logs,
        )
        scope.cancel()
    }
}
