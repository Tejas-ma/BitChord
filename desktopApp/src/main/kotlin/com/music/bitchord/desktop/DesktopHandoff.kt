/*
 * This file is adapted from Prism Connect (https://github.com/Yigder/Prism),
 * desktop/src/main/kotlin/desktop/connect/DesktopHandoff.kt, licensed under
 * GPL-3.0. Credit to the Prism project.
 */
package com.music.bitchord.desktop

import com.music.bitchord.connect.handoff.AutoContinuePolicy
import com.music.bitchord.connect.handoff.FoundHandoff
import com.music.bitchord.connect.handoff.Handoff
import com.music.bitchord.connect.handoff.HandoffAnnouncer
import com.music.bitchord.connect.handoff.HandoffBrowser
import com.music.bitchord.connect.handoff.HandoffExpect
import com.music.bitchord.connect.handoff.HandoffKeys
import com.music.bitchord.connect.handoff.HandoffLocal
import com.music.bitchord.connect.handoff.HandoffPeer
import com.music.bitchord.connect.handoff.HandoffRequest
import com.music.bitchord.connect.handoff.HandoffResult
import com.music.bitchord.connect.handoff.HandoffSnapshot
import com.music.bitchord.connect.handoff.HLink
import com.music.bitchord.connect.handoff.IncomingPairing
import com.music.bitchord.connect.handoff.Lan
import com.music.bitchord.connect.handoff.LinkGate
import com.music.bitchord.connect.handoff.LinkReach
import com.music.bitchord.connect.handoff.PeerPlaybackStatus
import com.music.bitchord.data.DebugLog as Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

@Serializable
data class DesktopTrustedDevice(
    val id: String,
    val name: String,
    val secret: String,
    val kind: String = "phone",
    val pairedAt: Long = 0L,
)

/** Stage 2: the desktop side of Nearby Devices, using the shared Prism Connect handoff protocol. */
internal object DesktopHandoff : HandoffLocal {
    private const val TAG = "NearbyHandoff"
    private const val KEY_ID = "nearby_device_id"
    private const val KEY_ENABLED = "nearby_enabled"
    private const val KEY_PAIRED = "nearby_paired"
    private const val KEY_NAME = "nearby_device_name"
    private const val KEY_AUTO_CONTINUE = "nearby_auto_continue_playback"
    private const val AUTO_WAIT_MS = 8_000L

    private val persistence = DesktopPersistence()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val peer = HandoffPeer(this)

    /** Player hooks installed by DesktopApp while the app is running. */
    class Hooks(
        val snapshot: suspend () -> HandoffSnapshot?,
        val takeOver: suspend (HandoffSnapshot) -> String?,
        val stepAside: suspend () -> Unit,
    )

    @Volatile private var hooks: Hooks? = null

    override val device: String
        get() = persistence.string(KEY_ID, "").takeIf { it.isNotBlank() }
            ?: "desktop-${UUID.randomUUID()}".also { persistence.saveString(KEY_ID, it) }

    override val name: String
        get() = persistence.string(KEY_NAME, "").takeIf { it.isNotBlank() }
            ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull()?.substringBefore('.')?.takeIf { it.isNotBlank() }
            ?: "Desktop"

    override val kind: String get() = HandoffPeer.KIND_COMPUTER

    private val _enabled = MutableStateFlow(persistence.boolean(KEY_ENABLED, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    private val _name = MutableStateFlow(name)
    val nameFlow: StateFlow<String> = _name.asStateFlow()
    private val _nearby = MutableStateFlow<List<FoundHandoff>>(emptyList())
    val nearby: StateFlow<List<FoundHandoff>> = _nearby.asStateFlow()
    private val _paired = MutableStateFlow(loadPaired())
    val paired: StateFlow<List<DesktopTrustedDevice>> = _paired.asStateFlow()
    private val _incoming = MutableStateFlow<IncomingPairing?>(null)
    val incoming: StateFlow<IncomingPairing?> = _incoming.asStateFlow()
    private val _codePrompt = MutableStateFlow<String?>(null)
    val codePrompt: StateFlow<String?> = _codePrompt.asStateFlow()
    private var codeAnswer: CompletableDeferred<String?>? = null
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _autoContinue = MutableStateFlow(persistence.boolean(KEY_AUTO_CONTINUE, false))
    val autoContinue: StateFlow<Boolean> = _autoContinue.asStateFlow()
    private val _continuedFrom = MutableStateFlow<FoundHandoff?>(null)
    val continuedFrom: StateFlow<FoundHandoff?> = _continuedFrom.asStateFlow()
    @Volatile private var autoContinueAttempted = false
    @Volatile private var playingSinceMs: Long? = null

    private var server: ServerSocket? = null
    private var gate: LinkGate? = null
    private var browser: HandoffBrowser? = null
    private var announcer: HandoffAnnouncer? = null

    private fun loadPaired(): List<DesktopTrustedDevice> =
        persistence.string(KEY_PAIRED, "").takeIf { it.isNotBlank() }
            ?.let { runCatching { json.decodeFromString(ListSerializer(DesktopTrustedDevice.serializer()), it) }.getOrNull() }
            .orEmpty()

    private fun savePaired(list: List<DesktopTrustedDevice>) {
        persistence.saveString(KEY_PAIRED, json.encodeToString(ListSerializer(DesktopTrustedDevice.serializer()), list))
        _paired.value = list
    }

    @Synchronized
    fun install(h: Hooks) {
        hooks = h
        _name.value = name
        _paired.value = loadPaired()
        if (_enabled.value) start()
        if (_autoContinue.value && !autoContinueAttempted) {
            autoContinueAttempted = true
            scope.launch {
                runCatching { autoContinueIfNeeded() }
                    .onFailure { Log.d(TAG, "auto continue failed: ${it.message}") }
            }
        }
    }

    fun setAutoContinue(on: Boolean) {
        persistence.saveBoolean(KEY_AUTO_CONTINUE, on)
        _autoContinue.value = on
    }

    fun undoAutoContinue() {
        val device = _continuedFrom.value ?: return
        _continuedFrom.value = null
        playThere(device)
    }

    private fun localIsPlaying(): Boolean = snapshot()?.playing == true

    private suspend fun autoContinueIfNeeded() {
        if (!_autoContinue.value || localIsPlaying()) return
        val deadline = System.currentTimeMillis() + AUTO_WAIT_MS
        var candidates: List<Pair<FoundHandoff, DesktopTrustedDevice>> = emptyList()
        while (System.currentTimeMillis() < deadline) {
            if (!_autoContinue.value) return
            if (localIsPlaying()) return
            val trusted = _paired.value
            candidates = _nearby.value.mapNotNull { d ->
                val match = trusted.firstOrNull { it.id == d.id || it.name == d.name }
                if (match != null) d to match else null
            }
            if (candidates.isNotEmpty()) break
            delay(250)
        }
        if (candidates.isEmpty() || localIsPlaying()) return
        val statuses = ArrayList<PeerPlaybackStatus>()
        for ((device, trusted) in candidates) {
            if (localIsPlaying()) return
            val link = connectTo(device) ?: continue
            val result = link.use {
                peer.request(
                    link,
                    HandoffRequest.Status,
                    HandoffExpect(device = device.id ?: trusted.id, allowPairing = false),
                ) { null }
            }
            if (result is HandoffResult.Status) {
                statuses += PeerPlaybackStatus(
                    deviceId = device.id ?: trusted.id,
                    deviceName = device.name,
                    paired = true,
                    playing = result.playing,
                    since = result.since,
                )
            }
        }
        val chosen = AutoContinuePolicy.chooseMostRecent(statuses) ?: return
        if (localIsPlaying()) return
        val chosenDevice = candidates.firstOrNull { (d, t) -> (d.id ?: t.id) == chosen.deviceId }?.first ?: return
        _busy.value = "Continuing from ${chosenDevice.name}…"
        try {
            val link = connectTo(chosenDevice) ?: return
            val result = link.use {
                peer.request(
                    link,
                    HandoffRequest.Pull,
                    HandoffExpect(device = chosen.deviceId, allowPairing = false),
                ) { null }
            }
            if (result is HandoffResult.Done) {
                _continuedFrom.value = chosenDevice
                _message.value = null
                Log.d(TAG, "continued playback from ${chosenDevice.name}")
            }
        } finally {
            _busy.value = null
        }
    }

    @Synchronized
    fun uninstall() {
        hooks = null
        stop()
    }

    fun setEnabled(on: Boolean) {
        persistence.saveBoolean(KEY_ENABLED, on)
        _enabled.value = on
        if (on) start() else stop()
    }

    fun rename(value: String?) {
        val clean = value?.trim()?.take(60)?.takeIf { it.isNotEmpty() }
        persistence.saveString(KEY_NAME, clean ?: "")
        _name.value = clean ?: name
        if (_enabled.value) {
            stop()
            start()
        }
    }

    fun dismissMessage() { _message.value = null }
    fun submitCode(code: String) { codeAnswer?.complete(code.filter { it.isDigit() }.take(6)) }
    fun cancelCode() { codeAnswer?.complete(null) }

    @Synchronized
    private fun start() {
        if (server != null || hooks == null) return
        try {
            val s = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress("0.0.0.0", 0)) }
            server = s
            val g = LinkGate(max = 6, perAddress = 2) { socket ->
                val link = HLink(socket)
                try {
                    peer.serve(link)
                } catch (t: Throwable) {
                    Log.d(TAG, "incoming link failed: ${t.message}")
                } finally {
                    link.close()
                }
            }
            gate = g
            scope.launch {
                while (!s.isClosed) {
                    val socket = try { s.accept() } catch (t: Throwable) {
                        if (!s.isClosed) Log.d(TAG, "accept failed: ${t.message}")
                        break
                    }
                    if (!g.take(socket)) Log.d(TAG, "refused link from ${socket.inetAddress?.hostAddress}: too many")
                }
            }
            val b = HandoffBrowser(ownId = device)
            if (b.start()) {
                browser = b
                scope.launch { b.peers.collect { _nearby.value = it } }
            } else {
                Log.d(TAG, "discovery failed to start")
            }
            announcer = HandoffAnnouncer(device, _name.value, s.localPort).also {
                if (!it.start()) Log.d(TAG, "announce failed")
            }
            Log.d(TAG, "listening on port ${s.localPort}")
        } catch (t: Throwable) {
            Log.d(TAG, "could not start handoff server: ${t.message}")
            _message.value = "Nearby Devices could not start listening."
        }
    }

    @Synchronized
    private fun stop() {
        runCatching { announcer?.stop() }
        announcer = null
        runCatching { browser?.stop() }
        browser = null
        runCatching { server?.close() }
        server = null
        gate = null
        _nearby.value = emptyList()
    }

    // ---- HandoffLocal ----

    override fun secretFor(device: String): String? = _paired.value.firstOrNull { it.id == device }?.secret
    override fun savePairing(device: String, name: String, secret: String) {
        savePaired(listOf(DesktopTrustedDevice(device, name, secret, "phone", System.currentTimeMillis())) + _paired.value.filterNot { it.id == device })
        log("paired with $name")
    }
    override fun forget(device: String) {
        savePaired(_paired.value.filterNot { it.id == device })
    }
    override fun log(message: String) { Log.d(TAG, message) }

    override fun showCode(code: String?, from: String) { _incoming.value = code?.let { IncomingPairing(from, it) } }
    override fun pairingCode(from: String): String? {
        if (!takesPairing()) return null
        val c = HandoffKeys.newCode()
        _incoming.value = IncomingPairing(from, c)
        return c
    }
    override fun codeDone(code: String, from: String) { _incoming.value = null }
    override fun pairingEnded(code: String, matched: Boolean): Boolean = matched
    override fun takesPairing(): Boolean = _enabled.value && server != null

    override fun snapshot(): HandoffSnapshot? {
        val s = hooks?.let { runCatching { runBlocking { it.snapshot() } }.getOrNull() } ?: return null
        if (s.playing) {
            if (playingSinceMs == null) playingSinceMs = System.currentTimeMillis()
        } else {
            playingSinceMs = null
        }
        return s
    }
    override fun playingSince(): Long? {
        val s = snapshot() ?: return null
        return if (s.playing) playingSinceMs ?: System.currentTimeMillis().also { playingSinceMs = it } else null
    }
    override fun takeOver(s: HandoffSnapshot, from: String): String? =
        hooks?.let {
            val err = runCatching { runBlocking { it.takeOver(s) } }.getOrElse { "Couldn't start playback" }
            if (err == null && s.playing) playingSinceMs = System.currentTimeMillis()
            err
        } ?: "This desktop is not ready"
    override fun stepAside() {
        val h = hooks ?: return
        playingSinceMs = null
        scope.launch { runCatching { h.stepAside() } }
    }

    // ---- Play there / Bring here ----

    fun playThere(d: FoundHandoff) = transfer(d, HandoffRequest.Move)
    fun bringHere(d: FoundHandoff) = transfer(d, HandoffRequest.Pull)

    private fun transfer(d: FoundHandoff, request: HandoffRequest) {
        if (_busy.value != null) return
        scope.launch {
            _busy.value = "Connecting to ${d.name}…"
            _message.value = null
            try {
                var result: HandoffResult = HandoffResult.Failed("It didn't answer")
                for (attempt in 0..1) {
                    val link = connectTo(d)
                    if (link == null) {
                        result = HandoffResult.Failed("Couldn't reach ${d.name}. Is Nearby Devices on there, on the same Wi-Fi?")
                        break
                    }
                    result = link.use {
                        peer.request(link, request, HandoffExpect(device = d.id, repair = attempt == 1)) { who ->
                            _codePrompt.value = who
                            val answer = CompletableDeferred<String?>()
                            codeAnswer = answer
                            try {
                                runBlocking { withTimeoutOrNull(HandoffPeer.PAIR_WAIT_MS + 5000L) { answer.await() } }
                            } finally {
                                codeAnswer = null
                                _codePrompt.value = null
                            }
                        }
                    }
                    if (result !is HandoffResult.Unpaired) break
                    Log.d(TAG, "peer no longer paired; retrying with pairing")
                }
                when (result) {
                    is HandoffResult.Done -> {
                        Log.d(TAG, if (request == HandoffRequest.Move) "moved to ${d.name}" else "pulled from ${d.name}")
                        _message.value = if (request == HandoffRequest.Move) {
                            "Playing on ${d.name}" + (result.note?.let { " · $it" } ?: "")
                        } else {
                            "Playing here" + (result.note?.let { " · $it" } ?: "")
                        }
                    }
                    is HandoffResult.Failed -> {
                        Log.d(TAG, "handoff with ${d.name} failed: ${result.reason}")
                        _message.value = result.reason
                    }
                    HandoffResult.Unpaired -> {
                        Log.d(TAG, "handoff with ${d.name} failed: not paired")
                        _message.value = "${d.name} no longer trusts this device."
                    }
                    HandoffResult.Cancelled -> {
                        Log.d(TAG, "pairing cancelled")
                        _message.value = "Pairing cancelled"
                    }
                    is HandoffResult.Status -> Unit
                }
            } catch (t: Throwable) {
                Log.d(TAG, "handoff with ${d.name} failed: ${t.message}")
                _message.value = "Couldn't reach ${d.name}"
            } finally {
                _busy.value = null
            }
        }
    }

    private fun connectTo(d: FoundHandoff): HLink? {
        val failures = ArrayList<LinkReach.Failure>()
        for (host in d.hosts.take(LinkReach.MOST)) {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, d.port), LinkReach.CONNECT_MS)
                Log.d(TAG, "connected to ${d.name} at $host:${d.port}")
                return HLink(socket)
            } catch (t: Throwable) {
                runCatching { socket.close() }
                failures += LinkReach.failure(t)
                Log.d(TAG, "connect to ${d.name} at $host:${d.port} failed: ${t.message}")
            }
        }
        Log.d(TAG, "all addresses failed for ${d.name}: ${LinkReach.why(d.name, failures)}")
        return null
    }
}
