package com.music.bitchord.data.listentogether.latency

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

enum class LatencyLevel {
    Disconnected,
    Good,
    Fair,
    Poor;

    companion object {
        const val GOOD_BELOW_MS = 100L
        const val FAIR_MAX_MS = 250L

        fun from(latencyMs: Long?, live: Boolean): LatencyLevel {
            if (!live || latencyMs == null) return Disconnected
            return when {
                latencyMs < GOOD_BELOW_MS -> Good
                latencyMs <= FAIR_MAX_MS -> Fair
                else -> Poor
            }
        }
    }
}

/**
 * Keeps the median of the last few ping round trips and the time of the last
 * pong. Reads and writes are safe from the socket and UI threads.
 */
class LatencyTracker {
    private val lock = Any()
    private val samples = ArrayDeque<Long>()
    private val _latencyMs = MutableStateFlow<Long?>(null)
    val latencyMs: StateFlow<Long?> = _latencyMs.asStateFlow()
    private val _latencyLevel = MutableStateFlow(LatencyLevel.Disconnected)
    val latencyLevel: StateFlow<LatencyLevel> = _latencyLevel.asStateFlow()
    private val lastPong = AtomicLong(0L)
    private var live = false

    val lastPongAtMs: Long get() = lastPong.get()

    fun onPong(roundTripMs: Long, nowMs: Long) {
        lastPong.set(nowMs)
        if (roundTripMs < 0L || roundTripMs > MAX_ROUND_TRIP_MS) return
        synchronized(lock) {
            samples.addLast(roundTripMs)
            while (samples.size > WINDOW_SIZE) samples.removeFirst()
            publishLocked()
        }
    }

    fun reset() {
        lastPong.set(0L)
        synchronized(lock) {
            samples.clear()
            publishLocked()
        }
    }

    fun onDisconnected() {
        synchronized(lock) {
            samples.clear()
            publishLocked()
        }
    }

    fun setLive(live: Boolean) {
        synchronized(lock) {
            this.live = live
            publishLocked()
        }
    }

    private fun publishLocked() {
        val median = medianOf(samples)
        _latencyMs.value = median
        _latencyLevel.value = LatencyLevel.from(median, live)
    }

    private fun medianOf(values: List<Long>): Long? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) / 2
        } else {
            sorted[mid]
        }
    }

    companion object {
        const val WINDOW_SIZE = 5
        const val MAX_ROUND_TRIP_MS = 60_000L
    }
}
