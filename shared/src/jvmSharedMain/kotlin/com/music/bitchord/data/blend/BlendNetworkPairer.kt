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
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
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

/** What one address answered. */
private sealed interface PairAnswer {

    data class Paired(val profile: BlendProfile) : PairAnswer

    /** The host answered and refused the token: a stale or wrong code. */
    data object WrongCode : PairAnswer

    /** Nothing accepted the connection in time. */
    data object Unreachable : PairAnswer

    /** Something else went wrong; the exception's class is the interesting part. */
    data class Failed(val detail: String) : PairAnswer
}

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
                        post(PAIR_PATH) {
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
            val answer = probe(payload)
            val host = (answer as? PairAnswer.Paired)?.profile
            if (qrOnly && host == null) {
                _message.value = if (answer is PairAnswer.WrongCode) {
                    "That code is for a different Blend, or it has expired. Ask for a fresh one."
                } else {
                    "That QR code only pairs while both devices are on the same Wi-Fi, LAN or hotspot."
                }
                return null
            }
            val playlist = if (host != null) {
                repository.saveMutual(profile, host)
            } else {
                repository.saveFromCode(profile, payload.profile)
            }
            _message.value = when {
                host != null -> "On both devices: you and ${playlist.peerName} have the same Blend."
                answer is PairAnswer.WrongCode -> "Saved here. The other device refused the code: " +
                    "it is wrong or has expired — ask for a new one."
                answer is PairAnswer.Unreachable -> "Saved here. The other device did not answer — " +
                    "same Wi-Fi? guest networks and AP isolation block this. " +
                    "Tap Send my code back to finish it."
                answer is PairAnswer.Failed -> "Saved here. Pairing failed: ${answer.detail}. " +
                    "Tap Send my code back to finish it."
                else -> "Saved. Tap Send my code back so ${playlist.peerName} can finish the Blend."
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

    /**
     * The first address that answers with a profile, and the rest cancelled.
     *
     * Not `awaitAll`: the addresses are one phone seen from several interfaces,
     * so the moment one of them pairs, the others have nothing left to say —
     * waiting for them only delays the answer by the slowest timeout. The most
     * informative failure is kept for the case where none of them pair.
     */
    private suspend fun probe(payload: BlendCodePayload): PairAnswer {
        if (payload.ips.isEmpty() || payload.port <= 0 || payload.token.isBlank()) {
            return PairAnswer.Unreachable
        }
        return coroutineScope {
            val pending = payload.ips
                .distinct()
                .map { ip -> async(Dispatchers.IO) { post(ip, payload) } }
                .toMutableList()
            var failure: PairAnswer = PairAnswer.Unreachable
            try {
                while (pending.isNotEmpty()) {
                    val answer = select<PairAnswer> { pending.forEach { it.onAwait { a -> a } } }
                    if (answer is PairAnswer.Paired) {
                        pending.forEach { it.cancel() }
                        return@coroutineScope answer
                    }
                    if (answer !is PairAnswer.Unreachable) failure = answer
                    // A settled address must not be selected a second time.
                    pending.removeAll { it.isCompleted }
                }
                failure
            } finally {
                pending.forEach { it.cancel() }
            }
        }
    }

    /**
     * The pair request, over a bare socket.
     *
     * Deliberately not `HttpURLConnection`. The manifest sets
     * `usesCleartextTraffic="false"` and declares no network security config,
     * so Android's HTTP stacks refuse plain HTTP to a LAN address outright:
     * that throw is a policy decision, not a network failure, and it was being
     * swallowed, which is why a phone on the right Wi-Fi was told it could not
     * reach the other device. The policy lives in the HTTP stacks, not in TCP,
     * so the one thing this needs — a few hundred bytes of JSON posted to a
     * local address — is written directly. Same route, same body, same reply.
     */
    private suspend fun post(ip: String, payload: BlendCodePayload): PairAnswer =
        withContext(Dispatchers.IO) {
            try {
                val body = json.encodeToString(
                    BlendPairRequest.serializer(),
                    BlendPairRequest(payload.token, localProfile),
                ).encodeToByteArray()
                val head = buildString {
                    append("POST $PAIR_PATH HTTP/1.1\r\n")
                    append("Host: $ip:${payload.port}\r\n")
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${body.size}\r\n")
                    append("Connection: close\r\n")
                    append("\r\n")
                }
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(ip, payload.port), PROBE_TIMEOUT_MS)
                    socket.soTimeout = PROBE_TIMEOUT_MS
                    socket.getOutputStream().apply {
                        write(head.encodeToByteArray())
                        write(body)
                        flush()
                    }
                    val raw = socket.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
                    val status = raw.substringBefore("\r\n")
                        .split(' ')
                        .getOrNull(1)
                        ?.toIntOrNull()
                        ?: 0
                    when {
                        status == 403 -> {
                            Log.d(TAG, "pair $ip:${payload.port} refused the code (403)")
                            PairAnswer.WrongCode
                        }
                        status != 200 -> {
                            Log.d(TAG, "pair $ip:${payload.port} answered HTTP $status")
                            PairAnswer.Failed("HTTP $status")
                        }
                        else -> {
                            val text = raw.substringAfter("\r\n\r\n", "").trim()
                            val profile = runCatching {
                                json.decodeFromString(BlendProfile.serializer(), text)
                            }.onFailure {
                                Log.d(TAG, "pair $ip: unreadable reply: ${it::class.simpleName}: ${it.message}")
                            }.getOrNull()
                            if (profile != null) PairAnswer.Paired(profile) else PairAnswer.Failed("unreadable reply")
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (timeout: SocketTimeoutException) {
                Log.d(TAG, "pair $ip:${payload.port} timed out after $PROBE_TIMEOUT_MS ms")
                PairAnswer.Unreachable
            } catch (failure: IOException) {
                // The class and message are logged on purpose: an HTTP stack
                // still in this path would show up here as "CLEARTEXT … not
                // permitted", and this is the line that proves which it was.
                Log.d(TAG, "pair $ip:${payload.port} failed: ${failure::class.simpleName}: ${failure.message}")
                PairAnswer.Failed(failure::class.simpleName ?: "IO error")
            } catch (failure: Exception) {
                Log.d(TAG, "pair $ip:${payload.port} failed: ${failure::class.simpleName}: ${failure.message}")
                PairAnswer.Failed(failure::class.simpleName ?: "error")
            }
        }

    private companion object {
        const val TAG = "BlendPairer"
        const val PAIRING_HOST = "0.0.0.0"
        const val PORT_START = 47831
        const val PORT_TRIES = 8
        const val PROBE_TIMEOUT_MS = 1_500

        /** Served by the host and posted to by the joiner: one path, one name. */
        const val PAIR_PATH = "/bitchord/blend/pair"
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
