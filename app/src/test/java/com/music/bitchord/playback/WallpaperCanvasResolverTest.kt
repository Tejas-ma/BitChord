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

    @Test
    fun `mobile-blocked when the clip is uncached and network is off`() = runTest {
        val scope = workerScope()
        val song = song("songA")
        val published = mutableListOf<String?>()
        val status = mutableListOf<LiveCoverStatus?>()
        val resolver = WallpaperCanvasResolver(
            scope = scope,
            currentSong = { song },
            cached = { null },
            networkAllowed = { false },
            lookup = { CanvasResult(null) },
            lateLookup = { null },
            publish = { published += it },
            log = {},
            status = { status += it },
        )

        resolver.request(song, null)
        advanceUntilIdle()
        assertEquals(listOf<String?>(null), published)
        assertEquals(listOf(LiveCoverStatus.MOBILE_BLOCKED), status)
        scope.cancel()
    }

    @Test
    fun `no-clip when a fresh lookup finds nothing`() = runTest {
        val scope = workerScope()
        val song = song("songA")
        val published = mutableListOf<String?>()
        val status = mutableListOf<LiveCoverStatus?>()
        val resolver = WallpaperCanvasResolver(
            scope = scope,
            currentSong = { song },
            cached = { null },
            networkAllowed = { true },
            lookup = { CanvasResult(null) },
            lateLookup = { null },
            publish = { published += it },
            log = {},
            status = { status += it },
        )

        resolver.request(song, null)
        advanceUntilIdle()
        assertEquals(listOf<String?>(null), published)
        assertEquals(listOf(LiveCoverStatus.LOADING, LiveCoverStatus.NO_CLIP), status)
        scope.cancel()
    }

    @Test
    fun `settings-off and lyrics paths set the right status and drop the job`() = runTest {
        val scope = workerScope()
        val song = song("songA")
        val status = mutableListOf<LiveCoverStatus?>()
        var lookups = 0
        val resolver = WallpaperCanvasResolver(
            scope = scope,
            currentSong = { song },
            cached = { null },
            networkAllowed = { true },
            lookup = {
                lookups++
                CanvasResult(null)
            },
            lateLookup = { null },
            publish = { if (it != null) error("should not publish a clip") },
            log = {},
            status = { status += it },
        )

        resolver.request(song, "off")
        assertEquals(listOf(LiveCoverStatus.OFF), status)
        assertEquals(0, lookups)

        resolver.request(song, "lyrics")
        assertEquals(listOf(LiveCoverStatus.OFF, LiveCoverStatus.LYRICS), status)
        assertEquals(0, lookups)

        resolver.request(song, null)
        advanceUntilIdle()
        assertEquals(1, lookups)
        assertEquals(
            listOf(
                LiveCoverStatus.OFF,
                LiveCoverStatus.LYRICS,
                LiveCoverStatus.LOADING,
                LiveCoverStatus.NO_CLIP,
            ),
            status,
        )
        scope.cancel()
    }

    @Test
    fun `a song change cancels the in-flight lookup and clears the clip`() = runTest {
        val scope = workerScope()
        val songA = song("songA")
        val songB = song("songB")
        val release = CompletableDeferred<Unit>()
        var lookups = 0
        val published = mutableListOf<String?>()
        val resolver = WallpaperCanvasResolver(
            scope = scope,
            currentSong = { songA },
            cached = { null },
            networkAllowed = { true },
            lookup = {
                lookups++
                release.await()
                CanvasResult(CanvasArtwork("file:///clip.mp4", source = CanvasSource.BITCHORD))
            },
            lateLookup = { null },
            publish = { published += it },
            log = {},
        )

        resolver.request(songA, null)
        runCurrent()
        resolver.onSongChanged("songB")
        runCurrent()
        assertEquals(1, lookups)
        assertEquals(listOf<String?>(null), published)

        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, lookups)
        assertEquals(listOf<String?>(null), published)
        scope.cancel()
    }

    @Test
    fun `a clip that arrives after the song changed is ignored`() = runTest {
        val scope = workerScope()
        val songA = song("songA")
        val songB = song("songB")
        val artwork = CanvasArtwork("file:///clip.mp4", source = CanvasSource.BITCHORD)
        val published = mutableListOf<String?>()
        val resolver = WallpaperCanvasResolver(
            scope = scope,
            currentSong = { songB },
            cached = { null },
            networkAllowed = { true },
            lookup = { CanvasResult(null) },
            lateLookup = { if (it.videoId == songA.videoId) artwork else null },
            publish = { published += it },
            log = {},
        )

        resolver.request(songA, null)
        runCurrent()
        resolver.onSongChanged(songB.videoId)
        runCurrent()
        resolver.onClipReady(songA.videoId)
        advanceUntilIdle()
        assertEquals(listOf<String?>(null), published)
        scope.cancel()
    }

    @Test
    fun `the status reflects the current wallpaper state after idle gaps`() = runTest {
        val scope = workerScope()
        val song = song("songA")
        val published = mutableListOf<String?>()
        val status = mutableListOf<LiveCoverStatus?>()
        val resolver = WallpaperCanvasResolver(
            scope = scope,
            currentSong = { song },
            cached = { null },
            networkAllowed = { true },
            lookup = { CanvasResult(null) },
            lateLookup = { null },
            publish = { published += it },
            log = {},
            status = { status += it },
        )

        resolver.request(song, null)
        runCurrent()
        assertEquals(listOf(LiveCoverStatus.LOADING, LiveCoverStatus.NO_CLIP), status)
        assertEquals(listOf<String?>(null), published)

        resolver.request(song, "off")
        runCurrent()
        assertEquals(
            listOf(LiveCoverStatus.LOADING, LiveCoverStatus.NO_CLIP, LiveCoverStatus.OFF),
            status,
        )
        assertEquals(listOf<String?>(null, null), published)
        scope.cancel()
    }
}
