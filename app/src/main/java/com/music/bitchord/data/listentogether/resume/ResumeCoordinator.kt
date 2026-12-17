package com.music.bitchord.data.listentogether.resume

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Checks that a live party socket still answers after the app returns to the
 * foreground or the network changes. A reconnecting socket wakes its backoff
 * instead of starting a second connection attempt.
 */
class ResumeCoordinator(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val delayFn: suspend (Long) -> Unit,
    private val hooks: Hooks,
) {
    interface Hooks {
        fun hasParty(): Boolean
        fun isConnected(): Boolean
        fun isReconnecting(): Boolean
        fun sendPing(): Boolean
        fun lastPongAtMs(): Long
        fun forceReconnect()
        fun wakeBackoff()
    }

    private val lock = Any()
    private var lastAcceptedAt: Long? = null
    private var verifying = false

    fun onForeground() = handle()

    fun onNetworkChanged() = handle()

    private fun handle() {
        if (!hooks.hasParty()) return
        val t = now()
        var wake = false
        var verify = false
        synchronized(lock) {
            if (verifying) return
            val last = lastAcceptedAt
            if (last != null && t - last < DEBOUNCE_MS) return
            lastAcceptedAt = t
            when {
                hooks.isReconnecting() -> wake = true
                hooks.isConnected() -> {
                    verifying = true
                    verify = true
                }
            }
        }
        if (wake) hooks.wakeBackoff()
        if (verify) startVerification(t)
    }

    private fun startVerification(t0: Long) {
        val sent = try {
            hooks.sendPing()
        } catch (failure: Exception) {
            synchronized(lock) { verifying = false }
            throw failure
        }
        if (!sent) {
            synchronized(lock) { verifying = false }
            hooks.forceReconnect()
            hooks.wakeBackoff()
            return
        }
        scope.launch {
            try {
                var elapsed = 0L
                while (elapsed < VERIFY_TIMEOUT_MS) {
                    delayFn(POLL_INTERVAL_MS)
                    elapsed += POLL_INTERVAL_MS
                    if (hooks.lastPongAtMs() > t0) return@launch
                }
                hooks.forceReconnect()
                hooks.wakeBackoff()
            } finally {
                synchronized(lock) { verifying = false }
            }
        }
    }

    companion object {
        const val DEBOUNCE_MS = 2_000L
        const val VERIFY_TIMEOUT_MS = 3_000L
        const val POLL_INTERVAL_MS = 100L
    }
}
