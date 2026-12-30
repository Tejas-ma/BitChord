/*
 * This file is adapted from Prism Connect (https://github.com/Yigder/Prism),
 * app/src/main/java/com/prism/music/connect/HttpServer.kt (the Lan object),
 * licensed under GPL-3.0. Credit to the Prism project.
 */
package com.music.bitchord.connect.handoff

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** The local network: which addresses the handoff servers answer. */
object Lan {
    fun isLocal(a: InetAddress): Boolean {
        if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress) return true
        if (a is Inet6Address) {
            val b = a.address
            if ((b[0].toInt() and 0xfe) == 0xfc) return true // unique local fc00::/7
            val mapped = b.size == 16 && (0 until 10).all { b[it].toInt() == 0 } && b[10].toInt() == -1 && b[11].toInt() == -1
            if (mapped) return isLocal(InetAddress.getByAddress(b.copyOfRange(12, 16)))
        }
        return false
    }

    /** This device's own IPv4 addresses on the local network (Wi-Fi first). */
    fun ownAddresses(): List<String> =
        ownNetworks().map { it.first }.filter { it is Inet4Address && it.isSiteLocalAddress }.mapNotNull { it.hostAddress }

    fun ownAddress(): String? = ownAddresses().firstOrNull()

    /** This device's own addresses and prefix lengths, Wi-Fi and hotspot first. */
    fun ownNetworks(): List<Pair<InetAddress, Int>> = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { i -> listOf("wlan", "swlan", "ap", "eth").indexOfFirst { i.name.startsWith(it) }.let { if (it < 0) 9 else it } }
            .flatMap { i -> i.interfaceAddresses.mapNotNull { a -> a.address?.let { it to a.networkPrefixLength.toInt() } } }
    }.getOrDefault(emptyList())

    fun sameNetwork(a: InetAddress, own: List<Pair<InetAddress, Int>>): Boolean = own.any { (mine, prefix) ->
        val x = a.address
        val y = mine.address
        if (x.size != y.size || prefix <= 0) return@any false
        val bits = minOf(prefix, x.size * 8)
        (0 until bits).all { b -> ((x[b / 8].toInt() shr (7 - b % 8)) and 1) == ((y[b / 8].toInt() shr (7 - b % 8)) and 1) }
    }
}
