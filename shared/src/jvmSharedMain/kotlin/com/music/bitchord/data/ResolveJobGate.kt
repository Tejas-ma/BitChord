package com.music.bitchord.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * One shared search per key, and at most [maxInFlight] searches running at
 * once across every key. Callers asking for the same key while its search is
 * running wait on the same [Deferred]; the rest queue for a permit.
 */
internal class ResolveJobGate<T>(
    private val maxInFlight: Int,
    private val scope: CoroutineScope,
) {
    private val permits = Semaphore(maxInFlight)
    private val inFlight = ConcurrentHashMap<String, Deferred<T>>()

    suspend fun run(key: String, block: suspend () -> T): T {
        val job = inFlight[key] ?: run {
            val fresh = scope.async(start = CoroutineStart.LAZY) {
                permits.withPermit { block() }
            }
            val raced = inFlight.putIfAbsent(key, fresh)
            if (raced != null) {
                fresh.cancel()
                raced
            } else {
                fresh.invokeOnCompletion { inFlight.remove(key, fresh) }
                fresh.start()
                fresh
            }
        }
        return job.await()
    }
}
