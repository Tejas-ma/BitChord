package com.music.bitchord.data.listentogether

import kotlin.concurrent.Volatile
import kotlin.time.TimeSource

/**
 * This device's offset from the party server's clock.
 *
 * Everything the party shares is expressed on the server's timeline — a
 * position and the server time it was true at — so a device that cannot
 * translate that timeline into its own cannot be in sync, however fast its
 * connection is. This is the translation.
 *
 * The method is NTP's, cut down to the part that matters over one WebSocket.
 * Each sample is a ping stamped on the way out and a pong carrying the server's
 * own reading:
 *
 * ```
 * offset     = serverMs - (t0 + t1) / 2
 * roundTrip  = t1 - t0
 * ```
 *
 * and the error on that offset is at most half the round trip, because the only
 * thing being assumed is that the two legs took the same time. Which is why the
 * sample with the *smallest* round trip wins rather than the newest or the
 * average: on mobile data a single request delayed behind a radio wake-up is
 * wrong by hundreds of milliseconds, and averaging folds that error in instead
 * of discarding it. A short burst of pings on connect therefore converges
 * faster than a long series would.
 *
 * The local half of every sample is a monotonic reading, not
 * `System.currentTimeMillis`. The wall clock is stepped — by the network
 * operator, by the user setting the time, by a DST change — and any step lands
 * directly in the offset and moves this device's playhead relative to everyone
 * else's. The default here is `TimeSource.Monotonic`, which never goes
 * backwards on any target; Android injects `SystemClock.elapsedRealtime`,
 * which additionally counts through deep sleep, exactly the timeline a
 * playhead should be measured against.
 *
 * The class lives in `commonMain` so the tvOS data layer can use it too, which
 * is why the lock below is an `expect`/`actual` pair rather than
 * `@Synchronized` and the fields use `kotlin.concurrent.Volatile`: both of
 * those are JVM-only.
 */
class ServerClock(
    /**
     * This device's monotonic milliseconds. Injected because the right source differs per platform:
     * Android wants `SystemClock.elapsedRealtime`, which counts through deep sleep, and a desktop
     * has `System.nanoTime`. Both are monotonic, which is the whole requirement — see the note on
     * the wall clock above. The default is [TimeSource.Monotonic] shared by every target.
     */
    private val localNowMs: () -> Long = ::monotonicNowMs,
) {

    private data class Sample(val offsetMs: Long, val roundTripMs: Long, val takenAtMs: Long)

    /** Guards [samples] and the two published readings; see [ClockLock]. */
    private val lock = ClockLock()

    private val samples = ArrayDeque<Sample>()

    /**
     * [offsetMs] with `Long.MIN_VALUE` standing in for "no sample yet".
     *
     * Kept as a plain primitive rather than a nullable property so the field
     * can be `@Volatile` on every target, Kotlin/Native included.
     */
    @Volatile
    private var offsetValueMs: Long = UNSYNCED

    @Volatile
    private var roundTripValueMs: Long = 0

    /** This device's offset from the server, or null until the first pong lands. */
    val offsetMs: Long?
        get() = offsetValueMs.takeIf { it != UNSYNCED }

    /** The round trip of the sample [offsetMs] came from, in milliseconds. */
    val roundTripMs: Long
        get() = roundTripValueMs

    /** True once at least one round trip has completed. */
    val synced: Boolean get() = offsetMs != null

    fun record(sentAtLocalMs: Long, serverMs: Long, receivedAtLocalMs: Long) {
        lock.withLock {
            val roundTrip = (receivedAtLocalMs - sentAtLocalMs).coerceAtLeast(0)
            val midpoint = sentAtLocalMs + roundTrip / 2
            samples.addLast(Sample(serverMs - midpoint, roundTrip, receivedAtLocalMs))
            while (samples.size > WINDOW) samples.removeFirst()

            // Stale samples are dropped before choosing, or one lucky round trip
            // early in a session would pin the offset for the whole of it — and
            // clocks do drift, on a phone by milliseconds per minute.
            val cutoff = receivedAtLocalMs - SAMPLE_TTL_MS
            val usable = samples.filter { it.takenAtMs >= cutoff }.ifEmpty { samples.toList() }
            val best = usable.minBy { it.roundTripMs }
            offsetValueMs = best.offsetMs
            roundTripValueMs = best.roundTripMs
        }
    }

    /** The server's clock, read from here. Null until the first pong lands. */
    fun serverNowMs(): Long? = offsetMs?.let { localNowMs() + it }

    fun reset() {
        lock.withLock {
            samples.clear()
            offsetValueMs = UNSYNCED
            roundTripValueMs = 0
        }
    }

    /** This device's monotonic reading, for stamping a ping on its way out. */
    fun nowMs(): Long = localNowMs()

    companion object {
        private const val WINDOW = 12
        private const val SAMPLE_TTL_MS = 120_000L

        /**
         * The "not synced" marker for [offsetValueMs]. A real offset is the
         * difference between two epoch-millisecond clocks, nowhere near this.
         */
        private const val UNSYNCED = Long.MIN_VALUE
    }
}

/**
 * One process-wide monotonic origin, so a default [ServerClock] measures from a
 * fixed point instead of allocating a new `TimeSource` mark per instance.
 */
private val monotonicOrigin = TimeSource.Monotonic.markNow()

/** This device's monotonic milliseconds on any target, from a fixed origin. */
internal fun monotonicNowMs(): Long = monotonicOrigin.elapsedNow().inWholeMilliseconds

/**
 * The small mutex [ServerClock] records under.
 *
 * `@Synchronized` and `synchronized {}` are JVM-only, and this project does not
 * depend on atomicfu, so each platform supplies the primitive it actually has:
 * a monitor on the JVM and Android, an `NSLock` on Apple targets. The critical
 * sections are a dozen deque operations long, so none of them is worth a
 * re-entrant lock's extra cost.
 */
internal expect class ClockLock() {
    fun <T> withLock(block: () -> T): T
}
