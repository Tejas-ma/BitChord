/*
 * This file is adapted from Prism Connect (https://github.com/Yigder/Prism),
 * app/src/main/java/com/prism/music/connect/LinkReach.kt, licensed under
 * GPL-3.0. Credit to the Prism project.
 */
package com.music.bitchord.connect.handoff

import java.net.ConnectException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException

/**
 * Reaching another device on the local network: every address is kept, the
 * likeliest first, and each is tried in turn.
 */
object LinkReach {
    const val CONNECT_MS = 3_000
    const val MOST = 5
    const val JUST_SEEN_TRIES = 3

    fun <T> open(tries: Int = JUST_SEEN_TRIES, connect: () -> T): T {
        var n = 1
        while (true) {
            try { return connect() } catch (t: Throwable) {
                if (n++ >= tries || failure(t) !in setOf(Failure.TIMEOUT, Failure.NO_HOST)) throw t
            }
        }
    }

    enum class Failure { REFUSED, TIMEOUT, NO_HOST, NO_NETWORK, OTHER }

    fun failure(t: Throwable): Failure {
        val m = t.message.orEmpty()
        return when {
            t is SocketTimeoutException || "ETIMEDOUT" in m -> Failure.TIMEOUT
            "ECONNREFUSED" in m -> Failure.REFUSED
            "ENETUNREACH" in m || "EADDRNOTAVAIL" in m || "EINVAL" in m -> Failure.NO_NETWORK
            t is NoRouteToHostException || "EHOSTUNREACH" in m -> Failure.NO_HOST
            t is ConnectException -> Failure.OTHER
            else -> Failure.OTHER
        }
    }

    fun order(
        resolved: List<InetAddress>,
        advertised: List<String>,
        own: List<Pair<InetAddress, Int>>,
        scoped: (Inet6Address) -> InetAddress = { it },
    ): List<String> {
        val all = (resolved + advertised.mapNotNull { literal(it) }).map { a ->
            if (a is Inet6Address && a.isLinkLocalAddress && a.scopeId == 0 && a.scopedInterface == null) scoped(a) else a
        }
        return all.filterNot { it.isLoopbackAddress || it.isAnyLocalAddress || it.isMulticastAddress }
            .sortedBy { rank(it, own) }
            .mapNotNull { it.hostAddress }
            .distinct()
            .take(MOST)
    }

    private fun rank(a: InetAddress, own: List<Pair<InetAddress, Int>>): Int = when {
        a is Inet4Address && Lan.sameNetwork(a, own) -> 0
        a is Inet4Address && a.isSiteLocalAddress -> 1
        a is Inet6Address && !a.isLinkLocalAddress -> 2
        a is Inet4Address -> 3
        else -> 4
    }

    fun literal(s: String): InetAddress? {
        val parts = s.trim().split('.')
        if (parts.size != 4 || parts.any { p -> p.isEmpty() || p.length > 3 || p.any { !it.isDigit() } || p.toInt() > 255 }) return null
        return runCatching { InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray()) }.getOrNull()
    }

    /** What to tell the listener when none of a device's addresses answered. */
    fun why(name: String, failures: List<Failure>): String = when {
        failures.isEmpty() -> "Couldn't reach $name. Is BitChord open there, on the same Wi-Fi?"
        Failure.REFUSED in failures -> "$name refused the connection. Is Nearby Devices open there?"
        failures.all { it == Failure.NO_NETWORK } -> "$name is on another network."
        failures.any { it == Failure.TIMEOUT || it == Failure.NO_HOST } -> "$name didn't answer. It may be asleep or on another Wi-Fi."
        else -> "Couldn't reach $name."
    }
}
