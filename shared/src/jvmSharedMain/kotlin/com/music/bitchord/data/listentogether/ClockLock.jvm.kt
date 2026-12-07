package com.music.bitchord.data.listentogether

/**
 * The JVM and Android half of [ClockLock].
 *
 * A plain monitor is exactly what `@Synchronized` used to provide, without the
 * annotation that only exists on this side of the multiplatform sources.
 */
internal actual class ClockLock actual constructor() {
    private val monitor = Any()

    actual fun <T> withLock(block: () -> T): T = synchronized(monitor, block)
}
