package com.music.bitchord.data.blend

import com.music.bitchord.data.DebugLog as Log
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A live pairing session: the code to show, and the addresses it is reachable at.
 *
 * [qrCode] is the short form drawn as a QR square; [code] is the full pasted/shared
 * code, which stays the canonical invitation.
 */
data class BlendPairingSession(
    val code: String,
    val qrCode: String,
    val port: Int,
    val ips: List<String>,
)

/** Whether a code completed the two-way swap or only the one-way fallback. */
data class BlendJoinResult(
    val playlist: BlendPlaylist,
    val mutual: Boolean,
)

/** The body a joining device posts to a host, and the host's reply is a plain profile. */
@Serializable
private data class BlendPairRequest(
    val token: String,
    val profile: BlendProfile,
)

/**
 * Pairing over the room's own network, with nothing to sign into.
 *
 * The sheet lists every non-loopback IPv4 address this device has — Wi-Fi,
 * Ethernet and the phone's mobile-hotspot interface all arrive through the same
 * `NetworkInterface` enumeration — and puts them in one `BITBLEND1:` code with
 * the port the sheet's own server is on and a random pairing token. A camera or
 * a paste box on the other device gets the same code whether the two are on one
 * Wi-Fi network, a LAN, or one of them is a hotspot.
 *
 * The server runs only while the Blend sheet is open. `POST
 * /bitchord/blend/pair` checks the token, saves the resulting mutual Blend on
 * the spot, and answers with the host's profile — the reply is what lets the
 * joining device save the identical Blend at once. A code whose addresses do not
 * answer (two different networks, a firewall, a stale code) still creates the
 * Blend from the profile in the code with [BlendPlaylist.isMutualSync] false;
 * "Send my code back" finishes it later.
 */
class BlendNetworkPairer(
    private val repository: BlendRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var server: EmbeddedServer<*, *>? = null

    @Volatile
    private var boundPort: Int = 0

    @Volatile
    private var token: String = ""

    @Volatile
    private var localProfile: BlendProfile = BlendProfile("You", "")

    @Volatile
    private var sessionCode: String? = null

    private val _session = MutableStateFlow<BlendPairingSession?>(null)

    /** The live code, or null when the sheet is closed. */
    val session: StateFlow<BlendPairingSession?> = _session.asStateFlow()

    private val _joining = MutableStateFlow(false)

    /** Whether a scan or a paste is currently being probed. */
    val joining: StateFlow<Boolean> = _joining.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)

    /** The one line under the code after a scan, or null before one. */
    val message: StateFlow<String?> = _message.asStateFlow()

    /**
     * Starts serving this profile, or refreshes what is being served.
     *
     * Idempotent: called on every recomposition of the sheet with a newer
     * profile (a name just typed, a track just played), it updates the profile
     * the server answers with and the payload behind the QR without reopening
     * the port. Returns null when no port could be bound, in which case the
     * sheet still works as a paste box — the profile in the code is enough.
     */
    @Synchronized
    fun start(profile: BlendProfile): BlendPairingSession? {
        localProfile = profile
        val running = server
        if (running != null) {
            val refreshed = payload()
            sessionCode = BlendCodec.encode(refreshed)
            _session.value = BlendPairingSession(
                code = sessionCode!!,
                qrCode = BlendCodec.encodeQr(refreshed),
                port = boundPort,
                ips = localAddresses(),
            )
            return _session.value
        }
        token = UUID.randomUUID().toString().replace("-", "")
        var chosen = 0
        var engine: EmbeddedServer<*, *>? = null
        for (candidate in PORT_START..(PORT_START + PORT_TRIES)) {
            val started = runCatching {
                // Bound to every interface, explicitly: a phone handing out a
                // hotspot is reached on the hotspot's own address, not on
                // loopback, and the default host is not something to rely on.
                embeddedServer(CIO, host = PAIRING_HOST, port = candidate) {
                    install(WebSockets) {}
                    routing {
                        post("/bitchord/blend/pair") {
                            val body = runCatching { call.receiveText() }.getOrNull()
                            val request = body?.let {
                                runCatching {
                                    json.decodeFromString(BlendPairRequest.serializer(), it)
                                }.getOrNull()
                            }
                            if (request == null || request.token != token || request.profile.peerId.isBlank()) {
                                call.respondText(
                                    "not this Blend",
                                    ContentType.Text.Plain,
                                    HttpStatusCode.Forbidden,
                                )
                                return@post
                            }
                            val answered = runCatching {
                                repository.saveMutual(localProfile, request.profile)
                                localProfile
                            }.getOrNull()
                            if (answered == null) {
                                call.respondText(
                                    "could not save",
                                    ContentType.Text.Plain,
                                    HttpStatusCode.InternalServerError,
                                )
                            } else {
                                call.respondText(
                                    json.encodeToString(BlendProfile.serializer(), answered),
                                    ContentType.Application.Json,
                                    HttpStatusCode.OK,
                                )
                            }
                        }
                    }
                }.start(wait = false)
            }.onFailure { Log.d(TAG, "port $candidate: ${it.message}") }.getOrNull() ?: continue
            engine = started
            chosen = candidate
            break
        }
        if (engine == null) {
            Log.d(TAG, "no port available; Blend pairing is paste-only")
            _session.value = null
            return null
        }
        server = engine
        boundPort = chosen
        val current = payload()
        val code = BlendCodec.encode(current)
        sessionCode = code
        _session.value = BlendPairingSession(code, BlendCodec.encodeQr(current), chosen, localAddresses())
        Log.d(TAG, "Blend pairing served on $chosen")
        return _session.value
    }

    /** Stops serving when the sheet closes; a detail-page "send back" starts it again. */
    @Synchronized
    fun stop() {
        runCatching { server?.stop(gracePeriodMillis = 0, timeoutMillis = 500) }
        server = null
        boundPort = 0
        sessionCode = null
        _session.value = null
    }

    /** The current `BITBLEND1:` code, or null while the sheet is closed. */
    fun code(): String? = sessionCode

    /**
     * Scans or pastes a code: probe its addresses at once, and either complete
     * the two-way swap or save the one-way Blend from the profile inside it.
     *
     * Every address is tried concurrently with a short timeout, because a phone
     * on a hotspot is reachable at one of four or five addresses and only one of
     * them works. Failure is not an error: [BlendJoinResult.mutual] is false and
     * the profile in the code is still a Blend.
     */
    suspend fun join(code: String, profile: BlendProfile): BlendJoinResult? {
        val payload = BlendCodec.decode(code) ?: run {
            _message.value = "That is not a BitChord Blend code."
            return null
        }
        // A QR code carries no profile, so the host has to answer before a Blend
        // can be made at all; a full code still degrades to the one-way Blend.
        val qrOnly = payload.profile.peerId.isBlank()
        // A device's own code is the easiest one to scan by accident — a
        // screenshot on the same phone, a code copied back, a code this sheet
        // itself is showing. Pairing it would save "You + You" at 100% and
        // write over the real Blend with that peer, so it is refused instead.
        if (!qrOnly && (payload.profile.peerId == profile.peerId || payload.profile.peerId == repository.peerId.value)) {
            _message.value = "That is this device's own code. Scan the other device's code instead."
            return null
        }
        _joining.value = true
        _message.value = null
        try {
            val host = probe(payload)
            if (qrOnly && host == null) {
                _message.value =
                    "That QR code only pairs while both devices are on the same Wi-Fi, LAN or hotspot."
                return null
            }
            val playlist = if (host != null) {
                repository.saveMutual(profile, host)
            } else {
                repository.saveFromCode(profile, payload.profile)
            }
            _message.value = if (host != null) {
                "On both devices: you and ${playlist.peerName} have the same Blend."
            } else {
                "Saved. Tap Send my code back so ${playlist.peerName} can finish the Blend."
            }
            return BlendJoinResult(playlist, host != null)
        } finally {
            _joining.value = false
        }
    }

    /** Whether [profile]'s listening is different enough to re-encode the code. */
    fun refresh(profile: BlendProfile) {
        if (server != null) start(profile)
    }

    private fun payload() = BlendCodePayload(
        v = 1,
        ips = localAddresses(),
        port = boundPort,
        token = token,
        profile = localProfile,
    )

    private suspend fun probe(payload: BlendCodePayload): BlendProfile? {
        if (payload.ips.isEmpty() || payload.port <= 0 || payload.token.isBlank()) return null
        return coroutineScope {
            payload.ips
                .distinct()
                .map { ip -> async(Dispatchers.IO) { post(ip, payload) } }
                .awaitAll()
                .firstOrNull { it != null }
        }
    }

    private suspend fun post(ip: String, payload: BlendCodePayload): BlendProfile? =
        withContext(Dispatchers.IO) {
            runCatching {
                val connection = URL("http://$ip:${payload.port}/bitchord/blend/pair")
                    .openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = PROBE_TIMEOUT_MS
                    connection.readTimeout = PROBE_TIMEOUT_MS
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    val request = json.encodeToString(
                        BlendPairRequest.serializer(),
                        BlendPairRequest(payload.token, localProfile),
                    )
                    connection.outputStream.use { it.write(request.encodeToByteArray()) }
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) return@runCatching null
                    val text = connection.inputStream.bufferedReader().use { it.readText() }
                    json.decodeFromString(BlendProfile.serializer(), text)
                } finally {
                    connection.disconnect()
                }
            }.getOrNull()
        }

    private companion object {
        const val TAG = "BlendPairer"
        const val PAIRING_HOST = "0.0.0.0"
        const val PORT_START = 47831
        const val PORT_TRIES = 8
        const val PROBE_TIMEOUT_MS = 1_500
    }
}

/**
 * Every non-loopback IPv4 address this device has, of any interface.
 *
 * Wi-Fi, Ethernet, a USB tether and the mobile-hotspot interface are all just
 * `NetworkInterface`s with an address; filtering by interface name would miss
 * whichever one this phone happens to call its hotspot. Loopback is excluded
 * because nobody on another device can reach it.
 */
fun localAddresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces()
        .toList()
        .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
        .map { it.hostAddress ?: "" }
        .filter { it.isNotBlank() }
        .distinct()
        // The address a hotspot hands out (192.168.43.1 and friends) is what
        // the other device can actually reach, so the private ranges are tried
        // first; a carrier or VPN address stays in the code as a last resort.
        .sortedWith(compareBy<String> { if (it.isPrivateIpv4()) 0 else 1 }.thenBy { it })
}.getOrDefault(emptyList())

/** Whether [address] is in one of the RFC 1918 / hotspot private ranges. */
private fun String.isPrivateIpv4(): Boolean {
    val parts = split('.').mapNotNull { it.toIntOrNull() }
    if (parts.size != 4) return false
    val (first, second) = parts
    return first == 10 ||
        (first == 172 && second in 16..31) ||
        (first == 192 && second == 168)
}
