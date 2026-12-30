package com.music.bitchord.connect.handoff

import android.content.ComponentName
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.PlaybackService
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.playSongs
import com.music.bitchord.playback.toSong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/** A device found on this network. */
data class NearbyDevice(
    val serviceName: String,
    val name: String,
    val host: String,
    val port: Int,
    val id: String? = null,
    val kind: String = "phone",
)

/**
 * Nearby Devices on the phone (Stage 1): Prism Connect's handoff protocol
 * over mDNS and a TCP link. Keep-in-sync with desktopApp in Stage 2.
 */
object AndroidHandoff : HandoffLocal {
    private const val TAG = "BitChordNearby"
    private lateinit var app: Context
    private lateinit var store: HandoffStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val peer = HandoffPeer(this)
    private val nsd: NsdManager get() = app.getSystemService(Context.NSD_SERVICE) as NsdManager

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    private val _name = MutableStateFlow("")
    override val name: String get() = _name.value
    val nameFlow: StateFlow<String> = _name.asStateFlow()
    override val device: String get() = store.deviceId
    override val kind: String get() = "phone"

    private val _nearby = MutableStateFlow<List<NearbyDevice>>(emptyList())
    val nearby: StateFlow<List<NearbyDevice>> = _nearby.asStateFlow()
    private val _paired = MutableStateFlow<List<TrustedDevice>>(emptyList())
    val paired: StateFlow<List<TrustedDevice>> = _paired.asStateFlow()
    private val _incoming = MutableStateFlow<IncomingPairing?>(null)
    val incoming: StateFlow<IncomingPairing?> = _incoming.asStateFlow()

    /** Name of the device whose pairing code the user must type. */
    private val _codePrompt = MutableStateFlow<String?>(null)
    val codePrompt: StateFlow<String?> = _codePrompt.asStateFlow()
    private var codeAnswer: CompletableDeferred<String?>? = null
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private var server: ServerSocket? = null
    private var gate: LinkGate? = null
    private var published = false
    private var discovering = false
    private val services = ConcurrentHashMap<String, NsdServiceInfo>()
    private val resolved = ConcurrentHashMap<String, NearbyDevice>()
    private val resolveQueue = ArrayDeque<String>()
    private var resolving = false

    @Synchronized
    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        val s = HandoffStore.open(app)
        if (s == null) {
            Log.w(TAG, "no secure storage for pairing keys; Nearby Devices stays off")
            return
        }
        store = s
        _name.value = s.customName ?: HandoffStore.systemName(app)
        _paired.value = s.paired()
        if (s.enabled) start()
    }

    override fun secretFor(device: String): String? = runCatching { store.secretFor(device) }.getOrNull()
    override fun savePairing(device: String, name: String, secret: String) {
        if (!store.remember(TrustedDevice(device, name, secret, "phone", System.currentTimeMillis()))) {
            Log.w(TAG, "failed to save pairing key")
        }
        _paired.value = store.paired()
        log("paired with $name")
    }
    override fun forget(device: String) {
        store.forget(device)
        _paired.value = store.paired()
    }
    override fun log(message: String) { Log.i(TAG, message) }

    override fun showCode(code: String?, from: String) {
        _incoming.value = code?.let { IncomingPairing(from, it) }
    }

    override fun takesPairing(): Boolean = _enabled.value

    // ---- Settings ----

    fun setEnabled(on: Boolean) {
        if (!::store.isInitialized) return
        store.enabled = on
        if (on) start() else stop()
    }

    fun rename(value: String?) {
        if (!::store.isInitialized) return
        store.customName = value
        _name.value = value ?: HandoffStore.systemName(app)
        if (_enabled.value) {
            unpublish()
            publish()
        }
    }

    fun dismissMessage() { _message.value = null }

    fun submitCode(code: String) {
        codeAnswer?.complete(code.filter { it.isDigit() }.take(6))
    }

    fun cancelCode() {
        codeAnswer?.complete(null)
    }

    // ---- Server and discovery ----

    @Synchronized
    private fun start() {
        if (_enabled.value) return
        _enabled.value = true
        startServer()
        startDiscovery()
        publish()
    }

    @Synchronized
    private fun stop() {
        _enabled.value = false
        unpublish()
        stopDiscovery()
        runCatching { server?.close() }
        server = null
        gate = null
        _nearby.value = emptyList()
    }

    private fun startServer() {
        if (server != null) return
        try {
            val s = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", 0))
            }
            server = s
            val g = LinkGate(max = 6, perAddress = 2) { socket ->
                val link = HLink(socket)
                try {
                    peer.serve(link)
                } catch (t: Throwable) {
                    Log.w(TAG, "incoming link failed: ${t.message}", t)
                } finally {
                    link.close()
                }
            }
            gate = g
            scope.launch {
                while (!s.isClosed) {
                    val socket = try { s.accept() } catch (t: Throwable) {
                        if (!s.isClosed) Log.w(TAG, "server accept failed: ${t.message}")
                        break
                    }
                    if (!g.take(socket)) Log.w(TAG, "refused link from ${socket.inetAddress?.hostAddress}: too many")
                }
            }
            Log.i(TAG, "listening on port ${s.localPort}")
        } catch (t: Throwable) {
            Log.w(TAG, "could not start handoff server: ${t.message}", t)
            _message.value = "Nearby Devices could not start listening."
        }
    }

    private fun startDiscovery() {
        if (discovering) return
        discovering = true
        try {
            nsd.discoverServices(Handoff.SERVICE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            Log.i(TAG, "discovery started for ${Handoff.SERVICE}")
        } catch (t: Throwable) {
            discovering = false
            Log.w(TAG, "discovery failed to start: ${t.message}", t)
        }
    }

    private fun stopDiscovery() {
        if (!discovering) return
        discovering = false
        runCatching { nsd.stopServiceDiscovery(discoveryListener) }
        synchronized(resolveQueue) { resolveQueue.clear(); resolving = false }
        services.clear()
        resolved.clear()
    }

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(regType: String) { Log.i(TAG, "discovery started") }
        override fun onServiceFound(service: NsdServiceInfo) {
            Log.i(TAG, "found ${service.serviceName}")
            services[service.serviceName] = service
            synchronized(resolveQueue) { resolveQueue.addLast(service.serviceName) }
            pumpResolve()
        }
        override fun onServiceLost(service: NsdServiceInfo) {
            services.remove(service.serviceName)
            resolved.remove(service.serviceName)
            publishNearby()
        }
        override fun onDiscoveryStopped(serviceType: String) { Log.i(TAG, "discovery stopped") }
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            discovering = false
            Log.w(TAG, "discovery start failed: code $errorCode")
        }
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "discovery stop failed: code $errorCode")
        }
    }

    private fun pumpResolve() {
        val next = synchronized(resolveQueue) {
            if (resolving || resolveQueue.isEmpty()) return
            resolving = true
            resolveQueue.removeFirst()
        }
        try {
            nsd.resolveService(services[next] ?: run { finishResolve(); return }, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "resolve failed for ${serviceInfo.serviceName}: code $errorCode")
                    finishResolve()
                }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress
                        ?: if (Build.VERSION.SDK_INT >= 34) serviceInfo.hostAddresses?.firstOrNull()?.hostAddress else null
                    if (host == null) {
                        Log.w(TAG, "resolved ${serviceInfo.serviceName} without a host")
                    } else {
                        val attrs = runCatching { serviceInfo.attributes }.getOrNull().orEmpty()
                        fun attr(k: String) = attrs[k]?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
                        val id = attr("id")
                        if (id != null && id == device) {
                            finishResolve(); return
                        }
                        val label = serviceInfo.serviceName.removePrefix(Handoff.NAME_PREFIX).ifBlank { serviceInfo.serviceName }
                        val kind = attr("k") ?: "phone"
                        resolved[serviceInfo.serviceName] = NearbyDevice(serviceInfo.serviceName, label, host, serviceInfo.port, id, kind)
                        publishNearby()
                    }
                    finishResolve()
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "resolve failed to start: ${t.message}", t)
            finishResolve()
        }
    }

    private fun finishResolve() {
        synchronized(resolveQueue) { resolving = false }
        pumpResolve()
    }

    private fun publishNearby() {
        _nearby.value = resolved.values.sortedBy { it.name.lowercase() }
    }

    private fun publish() {
        val s = server ?: return
        if (published) return
        val info = NsdServiceInfo().apply {
            serviceName = Handoff.NAME_PREFIX + _name.value.take(40)
            serviceType = Handoff.SERVICE
            port = s.localPort
            runCatching {
                setAttribute("id", device)
                setAttribute("v", Handoff.VERSION.toString())
                setAttribute("k", kind)
                setAttribute("a", Lan.ownAddresses().joinToString(","))
            }
        }
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, publishListener)
            published = true
        } catch (t: Throwable) {
            Log.w(TAG, "publish failed: ${t.message}", t)
        }
    }

    private fun unpublish() {
        if (!published) return
        published = false
        runCatching { nsd.unregisterService(publishListener) }
    }

    private val publishListener = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) {
            Log.i(TAG, "published as ${info.serviceName}")
        }
        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            Log.w(TAG, "publish failed: code $errorCode")
            published = false
        }
        override fun onServiceUnregistered(info: NsdServiceInfo) {}
        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            Log.w(TAG, "unpublish failed: code $errorCode")
        }
    }

    // ---- Play there / Bring here ----

    fun playThere(device: NearbyDevice) = transfer(device, HandoffCommand.MOVE)
    fun bringHere(device: NearbyDevice) = transfer(device, HandoffCommand.PULL)

    private fun transfer(device: NearbyDevice, command: HandoffCommand) {
        if (_busy.value != null) return
        scope.launch {
            _busy.value = if (command == HandoffCommand.MOVE) "Connecting to ${device.name}…" else "Connecting to ${device.name}…"
            _message.value = null
            try {
                var result: HandoffResult = HandoffResult.Failed("It didn't answer")
                for (attempt in 0..1) {
                    val link = connectTo(device)
                    if (link == null) {
                        result = HandoffResult.Failed("Couldn't reach ${device.name}. Is Nearby Devices on there, on the same Wi-Fi?")
                        break
                    }
                    result = link.use {
                        peer.request(link, if (command == HandoffCommand.MOVE) HandoffRequest.Move else HandoffRequest.Pull,
                            expect = HandoffExpect(device = device.id, repair = attempt == 1)) { who ->
                            _codePrompt.value = who
                            val d = CompletableDeferred<String?>()
                            codeAnswer = d
                            try {
                                runBlocking { withTimeoutOrNull(HandoffPeer.PAIR_WAIT_MS + 5000L) { d.await() } }
                            } finally {
                                codeAnswer = null
                                _codePrompt.value = null
                            }
                        }
                    }
                    if (result !is HandoffResult.Unpaired) break
                    Log.i(TAG, "peer no longer paired; retrying with pairing")
                }
                when (result) {
                    is HandoffResult.Done -> {
                        Log.i(TAG, if (command == HandoffCommand.MOVE) "moved to ${device.name}" else "pulled from ${device.name}")
                        _message.value = when (command) {
                            HandoffCommand.MOVE -> "Playing on ${device.name}" + (result.note?.let { " · $it" } ?: "")
                            HandoffCommand.PULL -> "Playing here" + (result.note?.let { " · $it" } ?: "")
                        }
                    }
                    is HandoffResult.Failed -> {
                        Log.w(TAG, "handoff to ${device.name} failed: ${result.reason}")
                        _message.value = result.reason
                    }
                    HandoffResult.Unpaired -> {
                        Log.w(TAG, "handoff to ${device.name} failed: not paired")
                        _message.value = "${device.name} no longer trusts this device."
                    }
                    HandoffResult.Cancelled -> {
                        Log.i(TAG, "pairing cancelled")
                        _message.value = "Pairing cancelled"
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "handoff to ${device.name} failed: ${t.message}", t)
                _message.value = "Couldn't reach ${device.name}"
            } finally {
                _busy.value = null
            }
        }
    }

    private fun connectTo(device: NearbyDevice): HLink? {
        val addresses = runCatching {
            if (LinkReach.literal(device.host) != null) listOf(device.host)
            else InetAddress.getAllByName(device.host).mapNotNull { it.hostAddress }.toList()
        }.getOrDefault(listOf(device.host))
        val own = Lan.ownNetworks()
        val ordered = addresses.sortedBy { a ->
            val n = LinkReach.literal(a)
            if (n != null && Lan.sameNetwork(n, own)) 0 else 1
        }
        val failures = ArrayList<LinkReach.Failure>()
        for (host in ordered) {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, device.port), LinkReach.CONNECT_MS)
                Log.i(TAG, "connected to ${device.name} at $host:${device.port}")
                return HLink(socket)
            } catch (t: Throwable) {
                runCatching { socket.close() }
                val f = LinkReach.failure(t)
                failures += f
                Log.w(TAG, "connect to ${device.name} at $host:${device.port} failed: ${t.message}")
            }
        }
        Log.w(TAG, "all addresses failed for ${device.name}: ${LinkReach.why(device.name, failures)}")
        return null
    }

    // ---- HandoffLocal ----

    private var controller: MediaController? = null

    private suspend fun controllerOrNull(): MediaController? {
        controller?.takeIf { it.isConnected }?.let { return it }
        return withContext(Dispatchers.Main) {
            runCatching {
                MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
                    .setApplicationLooper(Looper.getMainLooper())
                    .buildAsync()
                    .await()
            }.onFailure { Log.w(TAG, "player controller failed: ${it.message}", it) }.getOrNull()?.also { controller = it }
        }
    }

    override fun snapshot(): HandoffSnapshot? = runBlocking {
        val c = controllerOrNull() ?: return@runBlocking null
        withContext(Dispatchers.Main) {
            try {
                val n = c.mediaItemCount
                val cur = c.currentMediaItemIndex
                if (n <= 0 || cur !in 0 until n) return@withContext null
                val songs = ArrayList<HandoffSong>(n)
                var newIndex = -1
                for (i in 0 until n) {
                    val hs = c.getMediaItemAt(i).toSong().toHandoff()
                    if (hs == null) {
                        if (i == cur) return@withContext null
                        continue
                    }
                    if (i == cur) newIndex = songs.size
                    songs.add(hs)
                }
                if (newIndex < 0 || songs.isEmpty()) return@withContext null
                val shuffle = QueueShuffle.enabled.value
                HandoffSnapshot(
                    songs = songs,
                    index = newIndex,
                    positionMs = c.currentPosition.coerceAtLeast(0L),
                    playing = c.isPlaying,
                    shuffle = shuffle,
                    order = if (shuffle) songs.indices.toList() else emptyList(),
                    repeat = c.repeatMode,
                    title = c.currentMediaItem?.mediaMetadata?.title?.toString().orEmpty(),
                )
            } catch (t: Throwable) {
                Log.w(TAG, "snapshot failed: ${t.message}", t)
                null
            }
        }
    }

    override fun takeOver(s: HandoffSnapshot, from: String): String? = runBlocking {
        val c = controllerOrNull() ?: return@runBlocking "Couldn't start playback"
        withContext(Dispatchers.Main) {
            try {
                val n = s.songs.size
                if (n == 0) return@withContext "Nothing to play"
                val order = if (s.shuffle && s.order.size == n) s.order else s.songs.indices.toList()
                if (order.size != n || order.any { it !in 0 until n }) return@withContext "The queue from $from is damaged"
                val songs = order.map { s.songs[it].toSong() }
                val start = order.indexOf(s.index).takeIf { it >= 0 } ?: s.index.coerceIn(0, n - 1)
                val oldShuffle = QueueShuffle.enabled.value
                QueueShuffle.setEnabled(false)
                try {
                    c.playSongs(songs, start)
                    c.repeatMode = s.repeat.coerceIn(0, 2)
                    c.seekTo(start, s.positionMs.coerceAtLeast(0L))
                    if (!s.playing) c.pause()
                    QueueShuffle.setEnabled(s.shuffle)
                    AppSettings.setShuffleEnabled(s.shuffle)
                } catch (t: Throwable) {
                    QueueShuffle.setEnabled(oldShuffle)
                    Log.w(TAG, "takeOver failed: ${t.message}", t)
                    return@withContext "Couldn't start playback on ${name}"
                }
                if (s.playing) {
                    val deadline = SystemClock.uptimeMillis() + PLAY_START_WAIT_MS
                    while (!c.isPlaying && SystemClock.uptimeMillis() < deadline) delay(100)
                    if (!c.isPlaying) {
                        Log.w(TAG, "playback did not start within ${PLAY_START_WAIT_MS}ms")
                        return@withContext "Playback did not start on ${name}"
                    }
                }
                Log.i(TAG, "took over ${s.title} from $from at ${s.positionMs}ms")
                null
            } catch (t: Throwable) {
                Log.w(TAG, "takeOver failed: ${t.message}", t)
                "Couldn't start playback on ${name}"
            }
        }
    }

    override fun stepAside() {
        scope.launch(Dispatchers.Main) {
            val c = controller?.takeIf { it.isConnected } ?: return@launch
            val start = c.volume
            repeat(6) { i ->
                c.volume = start * (1f - (i + 1) / 6f)
                delay(100)
            }
            c.pause()
            c.volume = start
            Log.i(TAG, "stepped aside: faded out and paused")
        }
    }

    private const val PLAY_START_WAIT_MS = 5_000L
}
