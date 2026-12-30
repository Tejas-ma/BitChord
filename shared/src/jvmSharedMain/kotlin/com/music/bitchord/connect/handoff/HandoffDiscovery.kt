/*
 * This file is adapted from Prism Connect (https://github.com/Yigder/Prism),
 * desktop/src/main/kotlin/desktop/connect/ServiceFinder.kt and Nearby.kt,
 * licensed under GPL-3.0. Credit to the Prism project.
 */
package com.music.bitchord.connect.handoff

import com.music.bitchord.data.DebugLog as Log
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "HandoffDiscovery"

/** A BitChord device found with mDNS. */
data class FoundHandoff(
    val key: String,
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val id: String? = null,
    val kind: String = "phone",
) {
    val host: String get() = hosts.first()
}

private fun localAddress(): InetAddress? =
    Lan.ownNetworks().map { it.first }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        ?: Lan.ownAddresses().firstOrNull()?.let { runCatching { InetAddress.getByName(it) }.getOrNull() }
        ?: runCatching { InetAddress.getLocalHost() }.getOrNull()?.takeUnless { it.isLoopbackAddress }
        ?: runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
        }.getOrNull()

/** Announces this computer on the local network as a BitChord handoff service. */
class HandoffAnnouncer(
    private val deviceId: String,
    private val deviceName: String,
    private val port: Int,
) {
    private var mdns: JmDNS? = null
    private var service: ServiceInfo? = null

    fun start(): Boolean = runCatching {
        val address = localAddress() ?: error("no address to advertise")
        val created = JmDNS.create(address)
        val attrs = mapOf(
            "id" to deviceId,
            "v" to Handoff.VERSION.toString(),
            "k" to HandoffPeer.KIND_COMPUTER,
            "a" to (Lan.ownAddresses().joinToString(",") { it }.ifBlank { address.hostAddress ?: "" }),
        )
        val info = ServiceInfo.create(
            Handoff.SERVICE + ".local.",
            Handoff.NAME_PREFIX + deviceName.take(40),
            port,
            0,
            0,
            attrs,
        )
        created.registerService(info)
        mdns = created
        service = info
        Log.d(TAG, "announcing $deviceName on ${address.hostAddress}:$port")
        true
    }.onFailure { Log.d(TAG, "could not announce: ${it.message}") }.getOrDefault(false)

    fun stop() {
        runCatching { service?.let { mdns?.unregisterService(it) } }
        runCatching { mdns?.close() }
        service = null
        mdns = null
    }
}

/** Finds BitChord handoff services on the local network with mDNS. */
class HandoffBrowser(private val ownId: String? = null) {
    private val _peers = MutableStateFlow<List<FoundHandoff>>(emptyList())
    val peers: StateFlow<List<FoundHandoff>> = _peers.asStateFlow()
    private var mdns: JmDNS? = null

    fun start(): Boolean = runCatching {
        if (mdns != null) return true
        val created = JmDNS.create(localAddress())
        created.addServiceListener(
            Handoff.SERVICE + ".local.",
            object : ServiceListener {
                override fun serviceAdded(event: ServiceEvent) = resolve(created, event)
                override fun serviceResolved(event: ServiceEvent) = publish(event.info)
                override fun serviceRemoved(event: ServiceEvent) = forget(event)
            },
        )
        mdns = created
        Log.d(TAG, "browsing for ${Handoff.SERVICE}")
        true
    }.onFailure { Log.d(TAG, "could not browse: ${it.message}") }.getOrDefault(false)

    private fun resolve(source: JmDNS, event: ServiceEvent) {
        runCatching {
            val info = event.info ?: source.getServiceInfo(event.type, event.name)
            publish(info)
        }.onFailure { Log.d(TAG, "could not resolve ${event.name}: ${it.message}") }
    }

    private fun publish(info: ServiceInfo?) {
        if (info == null) return
        val id = runCatching { info.getPropertyString("id") }.getOrNull()?.takeIf { it.isNotBlank() }
        if (id != null && id == ownId) return
        val version = runCatching { info.getPropertyString("v") }.getOrNull()?.toIntOrNull()
        if (version != null && version != Handoff.VERSION) return
        val addresses = runCatching { info.inet4Addresses.toList() + info.inet6Addresses.toList() }.getOrNull().orEmpty()
        val said = runCatching { info.getPropertyString("a") }.getOrNull()?.split(',')?.map { it.trim() }.orEmpty()
        val hosts = LinkReach.order(addresses, said, Lan.ownNetworks())
        if (hosts.isEmpty() || info.port !in 1..65_535) return
        val kind = runCatching { info.getPropertyString("k") }.getOrNull().orEmpty().ifBlank { "phone" }
        val label = runCatching { info.name }.getOrNull().orEmpty()
            .removePrefix(Handoff.NAME_PREFIX)
            .ifBlank { info.name ?: "BitChord" }
        val found = FoundHandoff(
            key = runCatching { info.name }.getOrNull() ?: "$id@$hosts",
            name = label,
            hosts = hosts,
            port = info.port,
            id = id,
            kind = kind,
        )
        synchronized(_peers) {
            _peers.value = (_peers.value.filterNot { it.key == found.key } + found).sortedBy { it.name.lowercase() }
        }
        Log.d(TAG, "found ${found.name} at ${found.hosts} : ${found.port}")
    }

    private fun forget(event: ServiceEvent) {
        val name = runCatching { event.name }.getOrNull() ?: return
        synchronized(_peers) { _peers.value = _peers.value.filterNot { it.key == name } }
    }

    fun stop() {
        runCatching { mdns?.close() }
        mdns = null
        _peers.value = emptyList()
    }
}
