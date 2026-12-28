package com.music.bitchord.lansync

import com.music.bitchord.data.DebugLog as Log
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import java.net.Proxy
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/** Where a receiver is in the host's pairing door. */
enum class LanSyncPairingState {
    /** No connection or not asking yet. */
    NONE,

    /** The host wants its short code (first pairing, or a stale token). */
    CODE_REQUIRED,

    /** The code was accepted; waiting for the host to approve this device. */
    PENDING,

    /** The host approved this device, or this is an older same-account host. */
    APPROVED,

    /** The host refused the code or approval; enter a new code to try again. */
    DENIED,
}

/**
 * The side that is listening: finds a BitChord on the LAN, pairs with its short
 * code, and follows what it plays. Pairing works signed out. The host approves
 * this device once and gives it a private token; [tokenStore] keeps that token so
 * later reconnects need no code.
 *
 * [state] carries the host's last session. Its position is aged from
 * [LanSyncReceived.positionAtReceivedMs] using a monotonic clock and the host
 * clock offset estimated from ping/pong ([LanSyncClock]), so devices whose wall
 * clocks differ by seconds still agree on where the track is.
 *
 * A dropped socket reconnects by itself. A wrong code, a denial or a removed
 * token stops the automatic retry and sets [pairing] so the UI can ask again.
 */
class LanSyncReceiver(
    /** Legacy protocol 1 account hash. Null is fine: pairing does not need an account. */
    private val accountHash: String? = null,
    private val deviceId: String = "bitchord-receiver",
    private val deviceName: String = "BitChord",
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val tokenStore: LanSyncTokenStore = LanSyncMemoryTokenStore(),
    private val now: () -> Long = System::currentTimeMillis,
    private val monoNanos: () -> Long = System::nanoTime,
) {

    private val json = LanSyncJson
    private val browser = LanSyncBrowser(accountHash)

    /** Hosts currently advertised around this machine, or added by IP and port. */
    val peers: StateFlow<List<LanSyncPeer>> = browser.peers

    private val _state = MutableStateFlow<LanSyncReceived?>(null)
    val state: StateFlow<LanSyncReceived?> = _state.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _unauthorized = MutableStateFlow(false)

    /** True when an older same-account host refused this device and no fallback is possible. */
    val unauthorized: StateFlow<Boolean> = _unauthorized.asStateFlow()

    private val _pairing = MutableStateFlow(LanSyncPairingState.NONE)
    val pairing: StateFlow<LanSyncPairingState> = _pairing.asStateFlow()

    private val _pairingError = MutableStateFlow<String?>(null)
    val pairingError: StateFlow<String?> = _pairingError.asStateFlow()

    private val clock = LanSyncClock()
    private val nextPingId = AtomicLong(1L)

    private var follow: Job? = null

    @Volatile
    var followed: LanSyncPeer? = null
        private set

    @Volatile
    private var pendingCode: String? = null

    private val client by lazy {
        HttpClient(OkHttp) {
            install(WebSockets)
            engine {
                config {
                    // Local LAN traffic must not go through the system proxy or VPN proxy.
                    proxy(Proxy.NO_PROXY)
                }
            }
        }
    }

    /** Starts watching the LAN. Nothing connects until [connect] or [pair]. */
    fun start() {
        _unauthorized.value = false
        browser.start()
    }

    /** Adds a host by IP and port when multicast discovery is not available. */
    fun addManualPeer(host: String, port: Int, name: String = "BitChord"): LanSyncPeer? =
        browser.addManual(host, port, name)

    /** Follows [peer] using its stored token, reconnecting as the socket drops. */
    fun connect(peer: LanSyncPeer) {
        startFollowing(peer, code = null)
    }

    /** Tries again with the host's short [code]; the host must approve this device. */
    fun pair(peer: LanSyncPeer, code: String) {
        startFollowing(peer, code = code.trim())
    }

    private fun startFollowing(peer: LanSyncPeer, code: String?) {
        follow?.cancel()
        followed = peer
        pendingCode = code
        _pairingError.value = null
        _pairing.value = LanSyncPairingState.NONE
        _unauthorized.value = false
        clock.reset()
        follow = scope.launch {
            var legacyFallback = false
            while (isActive) {
                var stop = false
                var retryNow = false
                try {
                    withContext(Dispatchers.IO) {
                        client.webSocket(peer.url) {
                            val token = tokenStore.tokenFor(peer.id)
                            val hello = LanSyncMessage.Hello(
                                protocol = if (legacyFallback) LAN_SYNC_PROTOCOL_LEGACY else LAN_SYNC_PROTOCOL,
                                deviceId = deviceId,
                                deviceName = deviceName,
                                accountHash = accountHash,
                                token = token,
                                pairingCode = if (token.isNullOrBlank()) pendingCode else null,
                            )
                            pendingCode = null
                            send(Frame.Text(json.encodeToString<LanSyncMessage>(hello)))
                            _connected.value = true
                            val pinger = launch {
                                // Several quick samples first, then a slower beat. Each
                                // reconnect starts again so the offset refreshes.
                                repeat(6) {
                                    ping()
                                    delay(80)
                                }
                                while (isActive) {
                                    ping()
                                    delay(PING_EVERY_MS)
                                }
                            }
                            try {
                                for (frame in incoming) {
                                    val text = (frame as? Frame.Text)?.readText() ?: continue
                                    when (val message = runCatching { json.decodeFromString<LanSyncMessage>(text) }.getOrNull()) {
                                        is LanSyncMessage.Session -> {
                                            _pairing.value = LanSyncPairingState.APPROVED
                                            accept(message.session)
                                        }
                                        is LanSyncMessage.Paired -> {
                                            tokenStore.saveToken(peer.id, message.token)
                                            _pairing.value = LanSyncPairingState.APPROVED
                                            _pairingError.value = null
                                        }
                                        is LanSyncMessage.Pairing -> when (message.state) {
                                            "code_required" -> {
                                                tokenStore.clearToken(peer.id)
                                                _pairing.value = LanSyncPairingState.CODE_REQUIRED
                                                stop = true
                                            }
                                            "pending" -> {
                                                _pairing.value = LanSyncPairingState.PENDING
                                            }
                                        }
                                        is LanSyncMessage.Reject -> when (message.reason) {
                                            "wrong code" -> {
                                                _pairing.value = LanSyncPairingState.DENIED
                                                _pairingError.value = "wrong code"
                                                stop = true
                                            }
                                            "denied" -> {
                                                _pairing.value = LanSyncPairingState.DENIED
                                                _pairingError.value = "denied"
                                                stop = true
                                            }
                                            "too many attempts" -> {
                                                _pairing.value = LanSyncPairingState.DENIED
                                                _pairingError.value = "too many attempts"
                                                stop = true
                                            }
                                            "not the same account" -> {
                                                if (!legacyFallback && !accountHash.isNullOrBlank()) {
                                                    // Older host: retry once with protocol 1 + account hash.
                                                    legacyFallback = true
                                                    retryNow = true
                                                    stop = true
                                                } else {
                                                    _unauthorized.value = true
                                                    stop = true
                                                }
                                            }
                                            else -> {
                                                Log.d(TAG, "host refused this device: ${message.reason}")
                                                stop = true
                                            }
                                        }
                                        is LanSyncMessage.Pong -> {
                                            clock.addSample(
                                                clientSentMs = message.clientSentMs,
                                                hostReceiveMs = message.hostReceiveMs,
                                                hostSendMs = message.hostSendMs,
                                                clientRecvMs = now(),
                                                atNanos = monoNanos(),
                                            )
                                        }
                                        is LanSyncMessage.Bye -> {
                                            _state.value = _state.value?.copy(live = false)
                                        }
                                        is LanSyncMessage.Hello, is LanSyncMessage.Ping -> Unit
                                        null -> Unit
                                    }
                                    if (stop) break
                                }
                            } finally {
                                pinger.cancel()
                            }
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.d(TAG, "socket to ${peer.name} dropped: ${failure.message}")
                } finally {
                    _connected.value = false
                    _state.value = _state.value?.copy(live = false)
                }
                if (stop && !retryNow) break
                if (_unauthorized.value) break
                if (_pairing.value == LanSyncPairingState.CODE_REQUIRED || _pairing.value == LanSyncPairingState.DENIED) break
                if (!retryNow) delay(RECONNECT_MS)
            }
            _connected.value = false
        }
    }

    private suspend fun io.ktor.client.plugins.websocket.DefaultClientWebSocketSession.ping() {
        val id = nextPingId.getAndIncrement()
        send(Frame.Text(json.encodeToString<LanSyncMessage>(LanSyncMessage.Ping(id = id, sentAtMs = now()))))
    }

    private fun accept(session: LanSyncSession) {
        val localWall = now()
        val localMono = monoNanos()
        // Offset is host wall clock minus local wall clock, estimated from ping/pong.
        val offset = clock.estimateMs() ?: 0.0
        val hostWallNow = localWall + offset.roundToLong()
        _state.value = LanSyncReceived(
            session = session,
            receivedAtEpochMs = localWall,
            positionAtReceivedMs = session.positionAt(hostWallNow),
            live = true,
            receivedAtNanos = localMono,
        )
    }

    /** The same session as [state], fetched once instead of streamed. */
    suspend fun snapshot(peer: LanSyncPeer? = followed): LanSyncState? = withContext(Dispatchers.IO) {
        val target = peer ?: return@withContext null
        val token = tokenStore.tokenFor(target.id)
        runCatching {
            val response = client.get(target.stateUrl) {
                if (!token.isNullOrBlank()) header(LAN_SYNC_TOKEN_HEADER, token)
                if (!accountHash.isNullOrBlank()) header(LAN_SYNC_ACCOUNT_HEADER, accountHash!!)
            }
            if (response.status != HttpStatusCode.OK) {
                Log.d(TAG, "state ${target.name}: ${response.status}")
                null
            } else {
                json.decodeFromString<LanSyncState>(response.bodyAsText()).also { state ->
                    state.session?.let(::accept)
                }
            }
        }.onFailure { Log.d(TAG, "state ${target.name}: ${it.message}") }.getOrNull()
    }

    /** Asks the host to hand playback over to this device. */
    suspend fun requestHandoff(peer: LanSyncPeer? = followed): LanSyncState? = withContext(Dispatchers.IO) {
        val target = peer ?: return@withContext null
        val token = tokenStore.tokenFor(target.id)
        runCatching {
            val response = client.post(target.handoffUrl) {
                contentType(ContentType.Application.Json)
                if (!token.isNullOrBlank()) header(LAN_SYNC_TOKEN_HEADER, token)
                setBody(
                    json.encodeToString(
                        LanSyncHandoff(
                            accountHash = accountHash,
                            deviceId = deviceId,
                            deviceName = deviceName,
                            token = token,
                        ),
                    ),
                )
            }
            if (response.status != HttpStatusCode.OK) {
                Log.d(TAG, "handoff ${target.name}: ${response.status}")
                null
            } else {
                json.decodeFromString<LanSyncState>(response.bodyAsText())
            }
        }.onFailure { Log.d(TAG, "handoff ${target.name}: ${it.message}") }.getOrNull()
    }

    /** Where the followed host's track is now, on this device's monotonic clock. */
    fun positionNow(): Long = _state.value?.positionNow(monoNanos()) ?: 0L

    /** Current offset estimate: host wall clock minus this device's wall clock. */
    fun estimatedClockOffsetMs(): Double? = clock.estimateMs()

    /** True once enough ping/pong samples exist for the clock offset to be trusted. */
    fun clockReady(): Boolean = clock.isReady()

    fun disconnect() {
        follow?.cancel()
        follow = null
        followed = null
        pendingCode = null
        _connected.value = false
        _state.value = null
        _pairing.value = LanSyncPairingState.NONE
        _pairingError.value = null
    }

    fun stop() {
        disconnect()
        browser.stop()
        runCatching { client.close() }
    }

    private companion object {
        const val TAG = "LanSyncReceiver"
        const val RECONNECT_MS = 2_000L
        const val PING_EVERY_MS = 1_000L
    }
}
