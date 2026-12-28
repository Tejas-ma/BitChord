package com.music.bitchord.lansync

import com.music.bitchord.data.DebugLog as Log
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString

/**
 * The side that is playing, publishing what it plays to approved devices on the LAN.
 *
 * Pairing works without an account. The host shows [code]; a new device sends that
 * code and waits in [pending] until [approve] gives it a random private token
 * ([LanSyncDevice]). [removeDevice] revokes a device. No session is sent and no
 * account detail or cookie is shared with an unapproved request.
 *
 * An older protocol 1 peer that presents the same signed-in account hash is still
 * accepted for compatibility. Besides the live WebSocket there are HTTP routes for a
 * one-shot snapshot and for handoff; both accept an approved token or the legacy
 * account hash. [publish] pushes the current queue/track/position to every connected
 * approved device, and repeats it on a beat.
 */
class LanSyncHost(
    private val deviceId: String,
    private val deviceName: String,
    /** Legacy protocol 1 account hash. Null is fine: pairing does not need an account. */
    private val accountHash: String? = null,
    private val port: Int = LAN_SYNC_DEFAULT_PORT,
    initialDevices: List<LanSyncDevice> = emptyList(),
    private val onDevicesChanged: (List<LanSyncDevice>) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    initialCode: String = LanSyncTokens.newPairingCode(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = LanSyncJson

    private val frames = MutableSharedFlow<String>(
        replay = 1,
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private var server: EmbeddedServer<*, *>? = null
    private var announcer: LanSyncAnnouncer? = null
    private var beat: Job? = null

    @Volatile
    private var latest: LanSyncSession? = null

    private val _handoffTarget = MutableStateFlow<String?>(null)
    val handoffTarget: StateFlow<String?> = _handoffTarget.asStateFlow()

    private val _pairingCode = MutableStateFlow(initialCode)
    /** The short code the host shows; a new device types it to ask for approval. */
    val code: StateFlow<String> = _pairingCode.asStateFlow()

    private val _pending = MutableStateFlow<List<LanSyncPending>>(emptyList())
    /** New devices waiting for the host to approve or deny them. */
    val pending: StateFlow<List<LanSyncPending>> = _pending.asStateFlow()

    private val approved = ConcurrentHashMap<String, LanSyncDevice>()
    private val _devices = MutableStateFlow<List<LanSyncDevice>>(emptyList())
    /** Devices that may receive state, until removed. */
    val devices: StateFlow<List<LanSyncDevice>> = _devices.asStateFlow()

    private val waiters = ConcurrentHashMap<String, CompletableDeferred<Pair<Boolean, String?>>>()
    private val connections = ConcurrentHashMap<String, DefaultWebSocketServerSession>()

    private val limiter = LanSyncAttemptLimiter(now)

    @Volatile
    var boundPort: Int = 0
        private set

    val isRunning: Boolean get() = server != null

    init {
        initialDevices.forEach { approved[it.deviceId] = it }
        _devices.value = approved.values.sortedBy { it.name }
    }

    /** Serves on [port] (or the next few above it), then advertises on the LAN. */
    fun start(): Int? {
        if (server != null) return boundPort
        var engine: EmbeddedServer<*, *>? = null
        var chosen = 0
        for (candidate in port..(port + 8)) {
            val started = runCatching {
                embeddedServer(CIO, port = candidate) {
                    install(WebSockets) {
                        pingPeriod = 20.seconds
                        timeout = 30.seconds
                    }
                    routing { syncRoutes() }
                }.start(wait = false)
            }.onFailure { Log.d(TAG, "port $candidate: ${it.message}") }.getOrNull() ?: continue
            engine = started
            chosen = candidate
            break
        }
        if (engine == null) {
            Log.d(TAG, "no port available; LAN sync host not started")
            return null
        }
        server = engine
        boundPort = chosen
        announcer = LanSyncAnnouncer(deviceId, deviceName, chosen, accountHash).also { it.start() }
        beat = scope.launch {
            while (true) {
                delay(LAN_SYNC_BEAT_MS)
                latest?.let(::publish)
            }
        }
        Log.d(TAG, "serving $deviceName on $chosen")
        return chosen
    }

    /** Approves a pending device and returns the private token it must keep. */
    fun approve(deviceKey: String): LanSyncDevice? {
        val waiter = waiters.remove(deviceKey) ?: return null
        val pendingDevice = _pending.value.firstOrNull { it.deviceId == deviceKey } ?: return null
        val device = LanSyncDevice(
            deviceId = pendingDevice.deviceId,
            name = pendingDevice.name,
            token = LanSyncTokens.newToken(),
            approvedAtMs = now(),
        )
        approved[device.deviceId] = device
        publishDevices()
        _pending.value = _pending.value.filterNot { it.deviceId == deviceKey }
        limiter.recordSuccess(pendingDevice.address)
        waiter.complete(true to device.token)
        Log.d(TAG, "approved ${device.name} (${device.deviceId})")
        return device
    }

    /** Refuses a pending device; it receives a rejection and is not retried automatically. */
    fun deny(deviceKey: String) {
        val waiter = waiters.remove(deviceKey) ?: return
        _pending.value = _pending.value.filterNot { it.deviceId == deviceKey }
        waiter.complete(false to null)
        Log.d(TAG, "denied $deviceKey")
    }

    /** Removes an approved device: its token stops working and its socket is closed. */
    fun removeDevice(deviceKey: String) {
        approved.remove(deviceKey)
        publishDevices()
        val session = connections.remove(deviceKey)
        if (session != null) {
            scope.launch {
                runCatching { session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "device removed")) }
            }
        }
        Log.d(TAG, "removed $deviceKey")
    }

    private fun publishDevices() {
        val list = approved.values.sortedBy { it.name }
        _devices.value = list
        runCatching { onDevicesChanged(list) }
    }

    private fun isApprovedToken(token: String?): LanSyncDevice? {
        if (token.isNullOrBlank()) return null
        return approved.values.firstOrNull { LanSyncTokens.matches(token, it.token) }
    }

    private fun isLegacyAuthorized(account: String?): Boolean =
        LanSyncIdentity.matches(account, accountHash)

    private fun Route.syncRoutes() {
        webSocket(LAN_SYNC_WS_PATH) { serveSync() }
        webSocket(LAN_SYNC_PATH) { serveSync() }

        get(LAN_SYNC_STATE_PATH) {
            val token = call.request.headers[LAN_SYNC_TOKEN_HEADER]
            val legacy = call.request.headers[LAN_SYNC_ACCOUNT_HEADER]
            if (isApprovedToken(token) == null && !isLegacyAuthorized(legacy)) {
                call.respondText(
                    text = json.encodeToString(LanSyncState(ok = false, reason = "approval required")),
                    contentType = ContentType.Application.Json,
                    status = HttpStatusCode.Unauthorized,
                )
                return@get
            }
            call.respondText(
                text = json.encodeToString(LanSyncState(ok = true, session = latest)),
                contentType = ContentType.Application.Json,
            )
        }

        post(LAN_SYNC_HANDOFF_PATH) {
            val body = runCatching { json.decodeFromString<LanSyncHandoff>(call.receiveText()) }.getOrNull()
            val headerToken = call.request.headers[LAN_SYNC_TOKEN_HEADER]
            val authorized = (body != null && isApprovedToken(body.token) != null) ||
                isApprovedToken(headerToken) != null ||
                (body != null && isLegacyAuthorized(body.accountHash))
            if (body == null || !authorized) {
                call.respondText(
                    text = json.encodeToString(LanSyncState(ok = false, reason = "approval required")),
                    contentType = ContentType.Application.Json,
                    status = HttpStatusCode.Unauthorized,
                )
                return@post
            }
            _handoffTarget.value = body.deviceId
            latest?.let { publish(it.copy(handoffTo = body.deviceId)) }
            Log.d(TAG, "handoff to ${body.deviceId} (${body.deviceName})")
            call.respondText(
                text = json.encodeToString(LanSyncState(ok = true, session = latest)),
                contentType = ContentType.Application.Json,
            )
        }
    }

    private suspend fun DefaultWebSocketServerSession.serveSync() {
        val address = runCatching { call.request.local.remoteAddress }.getOrNull()
        send(text(LanSyncMessage.Hello(deviceId = deviceId, deviceName = deviceName)))
        val greeting = withTimeoutOrNull(HELLO_TIMEOUT_MS) {
            (incoming.receive() as? Frame.Text)?.readText()
        }
        val hello = greeting
            ?.let { runCatching { json.decodeFromString<LanSyncMessage>(it) }.getOrNull() }
            as? LanSyncMessage.Hello
        if (hello == null) {
            reject("no greeting", "no greeting")
            return
        }

        // 1. An approved device reconnects with its private token.
        val approvedByToken = isApprovedToken(hello.token)
        if (approvedByToken != null) {
            serveApproved(hello, approvedByToken.deviceId)
            return
        }

        // 2. Older app versions: protocol 1, same signed-in account.
        if (hello.protocol == LAN_SYNC_PROTOCOL_LEGACY && isLegacyAuthorized(hello.accountHash)) {
            serveApproved(hello, hello.deviceId)
            return
        }
        if (hello.protocol == LAN_SYNC_PROTOCOL_LEGACY) {
            reject("not the same account", "not the same account")
            return
        }

        // 3. First pairing: the device must send the host's short code.
        val code = hello.pairingCode?.trim()
        if (code.isNullOrEmpty()) {
            send(text(LanSyncMessage.Pairing("code_required")))
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "code required"))
            return
        }
        if (!limiter.allows(address)) {
            reject("too many attempts", "too many attempts")
            return
        }
        if (!LanSyncTokens.matches(code, _pairingCode.value)) {
            val rotate = limiter.recordWrong(address)
            if (rotate) {
                _pairingCode.value = LanSyncTokens.newPairingCode()
                Log.d(TAG, "too many wrong codes; rotated pairing code")
            }
            reject("wrong code", "wrong code")
            return
        }
        limiter.recordSuccess(address)

        val deviceKey = hello.deviceId
        val waiter = CompletableDeferred<Pair<Boolean, String?>>()
        waiters[deviceKey]?.complete(false to null)
        waiters[deviceKey] = waiter
        _pending.value = _pending.value.filterNot { it.deviceId == deviceKey } + LanSyncPending(
            deviceId = deviceKey,
            name = hello.deviceName,
            address = address,
            requestedAtMs = now(),
        )
        send(text(LanSyncMessage.Pairing("pending", hello.deviceName)))
        val result = withTimeoutOrNull(APPROVAL_TIMEOUT_MS) { waiter.await() }
        waiters.remove(deviceKey, waiter)
        _pending.value = _pending.value.filterNot { it.deviceId == deviceKey }
        val token = result?.takeIf { it.first }?.second
        if (token == null) {
            reject("denied", "denied")
            return
        }
        send(text(LanSyncMessage.Paired(token)))
        serveApproved(hello, deviceKey)
    }

    private suspend fun DefaultWebSocketServerSession.serveApproved(hello: LanSyncMessage.Hello, key: String) {
        connections[key] = this
        latest?.let { send(text(LanSyncMessage.Session(it))) }
        val pump = launch {
            frames.collect { frame -> send(Frame.Text(frame)) }
        }
        try {
            receiveWithPings()
        } finally {
            pump.cancel()
            connections.remove(key, this)
        }
    }

    /** Answers ping frames while the receiver talks; other text is ignored. */
    private suspend fun DefaultWebSocketServerSession.receiveWithPings() {
        runCatching {
            for (frame in incoming) {
                val text = (frame as? Frame.Text)?.readText() ?: continue
                val message = runCatching { json.decodeFromString<LanSyncMessage>(text) }.getOrNull()
                if (message is LanSyncMessage.Ping) {
                    val receiveMs = now()
                    send(
                        text(
                            LanSyncMessage.Pong(
                                id = message.id,
                                clientSentMs = message.sentAtMs,
                                hostReceiveMs = receiveMs,
                                hostSendMs = now(),
                            ),
                        ),
                    )
                }
            }
        }
    }

    private suspend fun DefaultWebSocketServerSession.reject(reason: String, closeReason: String) {
        send(text(LanSyncMessage.Reject(reason)))
        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, closeReason))
    }

    /** Publishes a whole session. Cheap: one encode, one emit, no per-client work here. */
    fun publish(session: LanSyncSession) {
        latest = session
        frames.tryEmit(text(LanSyncMessage.Session(session)))
    }

    private fun text(message: LanSyncMessage): String = json.encodeToString(message)

    fun stop() {
        runCatching { frames.tryEmit(text(LanSyncMessage.Bye(deviceId))) }
        beat?.cancel()
        beat = null
        announcer?.stop()
        announcer = null
        waiters.values.forEach { it.complete(false to null) }
        waiters.clear()
        _pending.value = emptyList()
        connections.clear()
        runCatching { server?.stop(gracePeriodMillis = 200, timeoutMillis = 1_000) }
        server = null
        latest = null
        _handoffTarget.value = null
        boundPort = 0
    }

    private companion object {
        const val TAG = "LanSyncHost"
        const val HELLO_TIMEOUT_MS = 5_000L
        const val APPROVAL_TIMEOUT_MS = 60_000L
    }
}
