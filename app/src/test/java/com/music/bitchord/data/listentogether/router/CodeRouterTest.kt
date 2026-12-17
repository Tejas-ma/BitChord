package com.music.bitchord.data.listentogether.router

import com.music.bitchord.data.listentogether.servers.ServerStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CodeRouterTest {
    private class FakeClock(var now: Long = 1_000L)

    private fun candidate(
        id: String,
        address: String = "https://$id.example",
        status: ServerStatus = ServerStatus.Unknown,
        isBest: Boolean = false,
        trusted: Boolean = true,
    ) = RouteCandidate(id, address, status, isBest, trusted)

    private fun router(
        candidates: List<RouteCandidate>,
        tagResolver: (String) -> String? = { null },
        trusted: (RouteCandidate) -> Boolean = { true },
        clock: () -> Long = { 1_000L },
        options: RouterOptions = RouterOptions(),
        preview: suspend (String, String) -> PreviewOutcome,
    ) = CodeRouter({ candidates }, preview, tagResolver, trusted, clock, options)

    @Test
    fun `invalid code makes no call`() = runTest {
        var calls = 0
        val router = router(listOf(candidate("a"))) { _, _ -> calls++; PreviewOutcome.NotFound }
        assertEquals(RouteResult.InvalidCode, router.findServer("abc"))
        assertEquals(RouteResult.InvalidCode, router.findServer("abcdefg"))
        assertEquals(0, calls)
    }

    @Test
    fun `no candidates returns NoServers`() = runTest {
        val router = router(emptyList()) { _, _ -> PreviewOutcome.NotFound }
        assertEquals(RouteResult.NoServers, router.findServer("ABC123"))
    }

    @Test
    fun `one server found normalises the code`() = runTest {
        var seenCode: String? = null
        var seenAddress: String? = null
        val router = router(listOf(candidate("a", "https://a.example"))) { address, code ->
            seenAddress = address
            seenCode = code
            PreviewOutcome.Found("Host", 2, false)
        }
        val result = router.findServer("ab-c 123")
        assertTrue(result is RouteResult.Found)
        result as RouteResult.Found
        assertEquals("a", result.candidateId)
        assertEquals("https://a.example", result.address)
        assertEquals("Host", result.hostName)
        assertEquals(2, result.memberCount)
        assertFalse(result.isFull)
        assertEquals("ABC123", seenCode)
        assertEquals("https://a.example", seenAddress)
    }

    @Test
    fun `three servers with one found returns that server`() = runTest {
        val router = router(
            listOf(candidate("a"), candidate("b"), candidate("c")),
        ) { address, _ ->
            if (address == "https://b.example") PreviewOutcome.Found("B", 1, false)
            else PreviewOutcome.NotFound
        }
        val result = router.findServer("ABC123") as RouteResult.Found
        assertEquals("b", result.candidateId)
    }

    @Test
    fun `two found within grace are ambiguous`() = runTest {
        val router = router(listOf(candidate("a"), candidate("b"))) { address, _ ->
            delay(if (address == "https://a.example") 10L else 100L)
            PreviewOutcome.Found(address, 1, false)
        }
        val result = router.findServer("ABC123") as RouteResult.Ambiguous
        assertEquals(listOf("a", "b"), result.matches.map { it.candidateId })
        assertEquals(listOf("https://a.example", "https://b.example"), result.matches.map { it.address })
    }

    @Test
    fun `second found after grace is not ambiguous`() = runTest {
        var lateCanceled = false
        val router = router(listOf(candidate("a"), candidate("b"))) { address, _ ->
            if (address == "https://a.example") {
                delay(10L)
                PreviewOutcome.Found("A", 1, false)
            } else {
                try {
                    delay(1_000L)
                    PreviewOutcome.Found("B", 1, false)
                } catch (cancel: CancellationException) {
                    lateCanceled = true
                    throw cancel
                }
            }
        }
        val result = router.findServer("ABC123") as RouteResult.Found
        assertEquals("a", result.candidateId)
        assertTrue(lateCanceled)
    }

    @Test
    fun `all not found is not partial`() = runTest {
        val router = router(listOf(candidate("a"), candidate("b"))) { _, _ -> PreviewOutcome.NotFound }
        assertEquals(RouteResult.NotFound(partial = false), router.findServer("ABC123"))
    }

    @Test
    fun `some failed makes NotFound partial`() = runTest {
        val router = router(listOf(candidate("a"), candidate("b"))) { address, _ ->
            if (address == "https://a.example") PreviewOutcome.NotFound
            else PreviewOutcome.Failed("boom")
        }
        assertEquals(RouteResult.NotFound(partial = true), router.findServer("ABC123"))
    }

    @Test
    fun `preview timeout is 3500 ms`() = runTest {
        var elapsed = 0L
        val start = testScheduler.currentTime
        val router = router(listOf(candidate("a"))) { _, _ ->
            delay(10_000L)
            PreviewOutcome.Found("late", 1, false)
        }
        val result = router.findServer("ABC123")
        elapsed = testScheduler.currentTime - start
        assertEquals(RouteResult.NotFound(partial = true), result)
        assertEquals(RouterOptions.PREVIEW_TIMEOUT_MS, elapsed)
    }

    @Test
    fun `asks at most MAX_ASKED servers`() = runTest {
        var calls = 0
        val many = (1..12).map { candidate("s$it") }
        val router = router(many) { _, _ -> calls++; PreviewOutcome.NotFound }
        assertEquals(RouteResult.NotFound(partial = true), router.findServer("ABC123"))
        assertEquals(RouterOptions.MAX_ASKED, calls)
    }

    @Test
    fun `runs at most 4 previews in parallel`() = runTest {
        var active = 0
        var peak = 0
        var calls = 0
        val many = (1..8).map { candidate("s$it") }
        val router = router(many) { _, _ ->
            calls++
            active++
            if (active > peak) peak = active
            delay(100L)
            active--
            PreviewOutcome.NotFound
        }
        assertEquals(RouteResult.NotFound(partial = false), router.findServer("ABC123"))
        assertEquals(RouterOptions.MAX_ASKED, calls)
        assertTrue("peak was $peak", peak <= RouterOptions.MAX_PARALLEL)
        assertEquals(RouterOptions.MAX_PARALLEL, peak)
    }

    @Test
    fun `remaining requests are cancelled after a result`() = runTest {
        var canceled = false
        val router = router(listOf(candidate("a"), candidate("b"))) { address, _ ->
            if (address == "https://a.example") {
                delay(10L)
                PreviewOutcome.Found("A", 1, false)
            } else {
                try {
                    delay(10_000L)
                    PreviewOutcome.NotFound
                } catch (cancel: CancellationException) {
                    canceled = true
                    throw cancel
                }
            }
        }
        val result = router.findServer("ABC123")
        assertTrue(result is RouteResult.Found)
        assertTrue(canceled)
    }

    @Test
    fun `negative cache stops repeats and expires after TTL`() = runTest {
        val clock = FakeClock(1_000L)
        var calls = 0
        val router = router(listOf(candidate("a")), clock = { clock.now }, preview = { _, _ ->
            calls++
            PreviewOutcome.NotFound
        })
        assertEquals(RouteResult.NotFound(partial = false), router.findServer("ABC123"))
        assertEquals(RouteResult.NotFound(partial = false), router.findServer("ABC123"))
        assertEquals(1, calls)
        clock.now += RouterOptions.NEGATIVE_TTL_MS - 1L
        router.findServer("ABC123")
        assertEquals(1, calls)
        clock.now += 1L
        router.findServer("ABC123")
        assertEquals(2, calls)
    }

    @Test
    fun `found results are never cached`() = runTest {
        var calls = 0
        val router = router(listOf(candidate("a")), preview = { _, _ ->
            calls++
            PreviewOutcome.Found("A", 1, false)
        })
        assertTrue(router.findServer("ABC123") is RouteResult.Found)
        assertTrue(router.findServer("ABC123") is RouteResult.Found)
        assertEquals(2, calls)
    }

    @Test
    fun `down server inside skip window is skipped until window ends`() = runTest {
        val clock = FakeClock(1_000L)
        var calls = 0
        val down = candidate("a", status = ServerStatus.Down("offline", 0L, 5_000L))
        val router = router(listOf(down), clock = { clock.now }, preview = { _, _ -> calls++; PreviewOutcome.NotFound })
        assertEquals(RouteResult.NotFound(partial = true), router.findServer("ABC123"))
        assertEquals(0, calls)
        clock.now = 5_000L
        assertEquals(RouteResult.NotFound(partial = false), router.findServer("ABC123"))
        assertEquals(1, calls)
    }

    @Test
    fun `untrusted server is skipped unless includeUntrusted`() = runTest {
        var calls = 0
        val untrusted = candidate("a", trusted = false)
        val router = router(listOf(untrusted), preview = { _, _ -> calls++; PreviewOutcome.NotFound })
        assertEquals(RouteResult.NotFound(partial = true), router.findServer("ABC123"))
        assertEquals(0, calls)
        assertEquals(RouteResult.NotFound(partial = false), router.findServer("ABC123", includeUntrusted = true))
        assertEquals(1, calls)
    }

    @Test
    fun `trusted predicate can reject a candidate`() = runTest {
        var calls = 0
        val router = router(
            listOf(candidate("a")),
            trusted = { false },
            preview = { _, _ -> calls++; PreviewOutcome.NotFound },
        )
        assertEquals(RouteResult.NotFound(partial = true), router.findServer("ABC123"))
        assertEquals(0, calls)
    }

    @Test
    fun `tag resolver server is asked first`() = runTest {
        val asked = mutableListOf<String>()
        val router = router(
            listOf(candidate("a"), candidate("b"), candidate("c")),
            tagResolver = { "c" },
            options = RouterOptions(maxParallel = 1),
            preview = { address, _ -> asked += address.substringAfter("https://").substringBefore(".example"); PreviewOutcome.NotFound },
        )
        router.findServer("ABC123")
        assertEquals(listOf("c", "a", "b"), asked)
    }

    @Test
    fun `best then list order`() = runTest {
        val asked = mutableListOf<String>()
        val router = router(
            listOf(candidate("a"), candidate("b", isBest = true), candidate("c"), candidate("d")),
            options = RouterOptions(maxParallel = 1),
            preview = { address, _ -> asked += address.substringAfter("https://").substringBefore(".example"); PreviewOutcome.NotFound },
        )
        router.findServer("ABC123")
        assertEquals(listOf("b", "a", "c", "d"), asked)
    }

    @Test
    fun `never asks the same server twice`() = runTest {
        var calls = 0
        val router = router(
            listOf(
                candidate("a", "https://x.example"),
                candidate("a", "https://y.example"),
                candidate("b", "https://x.example"),
            ),
            preview = { _, _ -> calls++; PreviewOutcome.NotFound },
        )
        assertEquals(RouteResult.NotFound(partial = false), router.findServer("ABC123"))
        assertEquals(1, calls)
    }

    @Test
    fun `toString hides addresses and codes`() = runTest {
        val candidate = candidate("a", "https://secret-host.example")
        val addressFragment = "secret-host"
        assertFalse(candidate.toString().contains(addressFragment))
        val foundRouter = router(listOf(candidate), preview = { _, _ -> PreviewOutcome.Found("HostName", 1, false) })
        val found = foundRouter.findServer("ABC123") as RouteResult.Found
        assertFalse(found.toString().contains(addressFragment))
        assertFalse(found.toString().contains("ABC123"))
        assertTrue(found.toString().contains("a"))

        val ambiguous = RouteResult.Ambiguous(listOf(AmbiguousMatch("a", "https://secret-host.example", "Host")))
        assertFalse(ambiguous.toString().contains(addressFragment))
        assertFalse(ambiguous.matches[0].toString().contains(addressFragment))
    }
}
