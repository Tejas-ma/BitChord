package com.music.bitchord.lansync

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Estimates the host's wall clock minus this device's wall clock from ping/pong
 * samples, following Prism's PartyClock (https://github.com/Yigder/Prism, GPL-3.0):
 * keep a short history, favour the samples with the lowest round-trip time, and
 * take the median offset among the best ones. A round trip that varies by a few
 * milliseconds moves the offset by much less than the raw reading would.
 */
class LanSyncClock(
    private val keep: Int = KEPT,
    private val best: Int = BEST,
    private val nearRttMs: Long = NEAR_RTT_MS,
) {
    private data class Sample(val offsetMs: Double, val rttMs: Long, val atNanos: Long)

    private val samples = ArrayDeque<Sample>()

    @Synchronized
    fun reset() = samples.clear()

    @Synchronized
    fun sampleCount(): Int = samples.size

    /**
     * Adds one four-stamp sample. [clientSentMs] and [clientRecvMs] are this
     * device's wall clock; [hostReceiveMs] and [hostSendMs] are the host's.
     * Returns the current offset estimate, or null when the sample is impossible
     * (negative or absurd round trip) and was dropped.
     */
    fun addSample(
        clientSentMs: Long,
        hostReceiveMs: Long,
        hostSendMs: Long,
        clientRecvMs: Long,
        atNanos: Long = System.nanoTime(),
    ): Double? {
        val rtt = (clientRecvMs - clientSentMs) - (hostSendMs - hostReceiveMs)
        if (rtt < 0L || rtt > MAX_RTT_MS) return null
        val offset = ((hostReceiveMs - clientSentMs).toDouble() + (hostSendMs - clientRecvMs).toDouble()) / 2.0
        synchronized(this) {
            samples.addLast(Sample(offset, rtt, atNanos))
            while (samples.size > keep) samples.removeFirst()
        }
        return estimateMs()
    }

    /** Median offset of the best-RTT samples within [nearRttMs] of the lowest RTT. */
    @Synchronized
    fun estimateMs(): Double? {
        if (samples.isEmpty()) return null
        val minRtt = samples.minOf { it.rttMs }
        val selected = samples
            .filter { it.rttMs - minRtt <= nearRttMs }
            .sortedBy { it.rttMs }
            .take(best)
            .map { it.offsetMs }
            .sorted()
        val mid = selected.size / 2
        return if (selected.size % 2 == 1) selected[mid] else (selected[mid - 1] + selected[mid]) / 2.0
    }

    @Synchronized
    fun isReady(): Boolean = samples.size >= READY

    /** Converts a host wall-clock time to this device's wall clock (best effort). */
    fun hostToLocal(hostEpochMs: Long): Long =
        (hostEpochMs - (estimateMs() ?: 0.0)).roundToLong()

    private companion object {
        const val KEPT = 40
        const val BEST = 10
        const val NEAR_RTT_MS = 50L
        const val READY = 5
        const val MAX_RTT_MS = 60_000L
    }
}

/** What a follower should do to match the host. */
enum class LanSyncFollowAction { NONE, SPEED, SEEK }

data class LanSyncFollowDecision(
    val action: LanSyncFollowAction,
    val speed: Float = 1f,
    val seekToMs: Long = 0L,
    val driftMs: Long = 0L,
)

/**
 * Prism's PartyFollow step, without the player: a small drift gets a slight
 * speed correction (bounded so audio pitch is not noticeably changed); a large
 * drift gets a seek. Dead-band drift leaves speed alone.
 */
class LanSyncFollower(
    private val deadbandMs: Long = 35L,
    val seekMs: Long = 900L,
    private val maxSpeedDelta: Float = 0.05f,
    private val correctionSpanMs: Double = 20_000.0,
) {
    fun decide(localPositionMs: Long, targetPositionMs: Long): LanSyncFollowDecision {
        val drift = targetPositionMs - localPositionMs
        if (abs(drift) >= seekMs) {
            return LanSyncFollowDecision(
                action = LanSyncFollowAction.SEEK,
                seekToMs = targetPositionMs.coerceAtLeast(0L),
                driftMs = drift,
            )
        }
        if (abs(drift) < deadbandMs) {
            return LanSyncFollowDecision(LanSyncFollowAction.NONE, driftMs = drift)
        }
        val delta = (drift / correctionSpanMs).toFloat().coerceIn(-maxSpeedDelta, maxSpeedDelta)
        return LanSyncFollowDecision(
            action = LanSyncFollowAction.SPEED,
            speed = 1f + delta,
            driftMs = drift,
        )
    }
}

/** True when [driftMs] is small enough for speed correction rather than a seek. */
fun LanSyncFollower.isSmallDrift(driftMs: Long): Boolean = abs(driftMs) < seekMs

/**
 * Limits wrong pairing-code attempts, like Prism's party door: after a few
 * wrong codes from one address that address is blocked for a growing time, and
 * after too many wrong codes in total the host rotates its code and refuses new
 * requests for a short spell.
 */
class LanSyncAttemptLimiter(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class AddressState(var wrong: Int = 0, var blockedUntilMs: Long = 0L)

    private val byAddress = mutableMapOf<String, AddressState>()
    private var totalWrong = 0
    private var refuseNewUntilMs = 0L

    @Synchronized
    fun allows(address: String?): Boolean {
        val now = clock()
        if (now < refuseNewUntilMs) return false
        val state = byAddress[address.orEmpty()] ?: return true
        return now >= state.blockedUntilMs
    }

    @Synchronized
    fun recordWrong(address: String?): Boolean {
        val now = clock()
        totalWrong++
        val key = address.orEmpty()
        val state = byAddress.getOrPut(key) { AddressState() }
        state.wrong++
        if (state.wrong >= MAX_WRONG_ADDRESS) {
            val over = state.wrong - MAX_WRONG_ADDRESS
            val lock = (BASE_LOCK_MS shl over.coerceAtMost(8)).coerceAtMost(MAX_LOCK_MS)
            state.blockedUntilMs = now + lock
        }
        if (totalWrong >= MAX_WRONG_ALL) {
            totalWrong = 0
            refuseNewUntilMs = now + NEW_DEVICE_REFUSE_MS
            byAddress.clear()
            return true
        }
        return false
    }

    @Synchronized
    fun recordSuccess(address: String?) {
        byAddress.remove(address.orEmpty())
    }

    @Synchronized
    fun reset() {
        byAddress.clear()
        totalWrong = 0
        refuseNewUntilMs = 0L
    }

    private companion object {
        const val MAX_WRONG_ADDRESS = 5
        const val MAX_WRONG_ALL = 20
        const val BASE_LOCK_MS = 60_000L
        const val MAX_LOCK_MS = 60 * 60_000L
        const val NEW_DEVICE_REFUSE_MS = 30_000L
    }
}
