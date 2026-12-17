package com.music.bitchord.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ResolveJobGateTest {

    private fun workerScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test
    fun `the same key shares one running search`() = runBlocking {
        val scope = workerScope()
        val gate = ResolveJobGate<String>(2, scope)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val first = async {
            gate.run("songA") {
                calls.incrementAndGet()
                started.complete(Unit)
                release.await()
                "videoA"
            }
        }
        started.await()
        val second = async {
            gate.run("songA") {
                calls.incrementAndGet()
                "videoA"
            }
        }
        delay(150)
        assertEquals("one search for repeated asks", 1, calls.get())
        release.complete(Unit)
        assertEquals("videoA", first.await())
        assertEquals("videoA", second.await())
        assertEquals(1, calls.get())
        scope.cancel()
    }

    @Test
    fun `at most two searches run in flight`() = runBlocking {
        val scope = workerScope()
        val gate = ResolveJobGate<Int>(2, scope)
        val release = CompletableDeferred<Unit>()
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        val jobs = (1..4).map { i ->
            async {
                gate.run("song$i") {
                    val now = active.incrementAndGet()
                    maxActive.updateAndGet { maxOf(it, now) }
                    release.await()
                    active.decrementAndGet()
                    i
                }
            }
        }
        delay(200)
        assertEquals("only two searches start at once", 2, active.get())
        release.complete(Unit)
        assertEquals(listOf(1, 2, 3, 4), jobs.awaitAll().sorted())
        assertEquals(2, maxActive.get())
        scope.cancel()
    }
}
