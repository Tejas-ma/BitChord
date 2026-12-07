package com.music.bitchord.data.listentogether

import platform.Foundation.NSLock

/**
 * The Apple half of [ClockLock].
 *
 * Foundation's `NSLock` is the mutex tvOS already has; the critical sections in
 * [ServerClock] are a handful of deque operations, so a spin-free, non-recursive
 * lock is the right primitive.
 */
internal actual class ClockLock actual constructor() {
    private val lock = NSLock()

    actual fun <T> withLock(block: () -> T): T {
        lock.lock()
        return try {
            block()
        } finally {
            lock.unlock()
        }
    }
}
