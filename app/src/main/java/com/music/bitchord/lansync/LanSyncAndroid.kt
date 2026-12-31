package com.music.bitchord.lansync

import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.music.bitchord.auth.AuthStore
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.PlaybackService
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/**
 * The phone's side of LAN sync. It is usually the device that is playing, so it is
 * the host: it serves the queue, track and position over [LanSyncHost], shows a
 * short pairing code, and approves each new device. It works signed out — the
 * account is no longer required. The signed-in account hash is passed only as a
 * legacy hint for older protocol 1 receivers.
 *
 * Approved devices and their private tokens are stored in shared preferences, so a
 * restart keeps previously approved devices. The host is started when the LAN sync
 * setting is on, with no account check; a network change restarts the NSD
 * advertisement so a new Wi-Fi or phone hotspot is discoverable again.
 */
class LanSyncAndroid private constructor(context: Context) {

    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val auth by lazy { AuthStore(context) }

    private var loop: Job? = null
    private var publishing: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private var host: LanSyncHost? = null
    private var hostHash: String? = null
    private var starting = false

    private var nsdManager: NsdManager? = null
    private var registration: NsdManager.RegistrationListener? = null

    private var controller: MediaController? = null
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    private fun install() {
        if (loop != null) return
        loop = scope.launch {
            launch { AppSettings.lanSyncEnabled.collect { apply() } }
            watchNetwork()
            while (isActive) {
                apply()
                delay(ACCOUNT_RECHECK_MS)
            }
        }
    }

    /** Starts or stops the host to match the setting. Sign-in is not required. */
    private fun apply() {
        val enabled = AppSettings.lanSyncEnabled.value
        val hash = LanSyncIdentity.accountHash(auth.activeAccountId)
        when {
            !enabled -> stopHost()
            host == null && !starting -> startHost(hash)
            host != null && hostHash != hash -> restart(hash)
        }
    }

    private fun startHost(hash: String?) {
        if (starting || host != null) return
        starting = true
        hostHash = hash
        scope.launch {
            val savedDevices = runCatching {
                LanSyncJson.decodeFromString<List<LanSyncDevice>>(
                    prefs().getString(KEY_DEVICES, "[]") ?: "[]",
                )
            }.getOrDefault(emptyList())
            val created = LanSyncHost(
                deviceId = deviceId(),
                deviceName = deviceName(),
                accountHash = hash,
                initialDevices = savedDevices,
                onDevicesChanged = { devices -> saveDevices(devices) },
                initialCode = prefs().getString(KEY_CODE, null)?.takeIf { it.length == 6 }
                    ?: LanSyncTokens.newPairingCode().also { prefs().edit().putString(KEY_CODE, it).apply() },
            )
            val port = withContext(Dispatchers.IO) { created.start() }
            starting = false
            if (port == null) {
                hostHash = null
                return@launch
            }
            if (!AppSettings.lanSyncEnabled.value) {
                created.stop()
                hostHash = null
                return@launch
            }
            host = created
            hostFlow.value = created
            register(port, hash)
            bindController()
            publishLoop(created)
        }
    }

    private fun restart(hash: String?) {
        stopHost()
        startHost(hash)
    }

    /** Network changes (Wi-Fi to hotspot, hotspot to Wi-Fi) need a new NSD registration. */
    private fun watchNetwork() {
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch {
                        delay(400)
                        if (host != null) {
                            unregister()
                            host?.let { register(it.boundPort, hostHash) }
                        }
                    }
                }

                override fun onLost(network: Network) = Unit
            }
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        }.onFailure { Log.d(TAG, "network watch failed: ${it.message}") }
    }

    private fun register(port: Int, hash: String?) {
        val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "BitChord-${deviceId().takeLast(8)}"
            serviceType = LAN_SYNC_SERVICE_TYPE.removeSuffix(".local.")
            setPort(port)
            setAttribute(LAN_SYNC_TXT_ID, deviceId())
            setAttribute(LAN_SYNC_TXT_NAME, deviceName())
            setAttribute(LAN_SYNC_TXT_PROTOCOL, LAN_SYNC_PROTOCOL.toString())
            LanSyncIdentity.advertisementKey(hash)?.let { setAttribute(LAN_SYNC_TXT_ACCOUNT, it) }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                Log.d(TAG, "advertising ${info.serviceName} on ${info.port}")
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.d(TAG, "registration failed: $errorCode")
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.d(TAG, "unregistration failed: $errorCode")
            }
        }
        nsdManager = manager
        registration = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { Log.d(TAG, "could not register: ${it.message}") }
    }

    private fun unregister() {
        registration?.let { listener -> runCatching { nsdManager?.unregisterService(listener) } }
        registration = null
        nsdManager = null
    }

    private fun bindController() {
        if (controller != null || controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                val bound = runCatching { future.get() }.getOrNull() ?: return@addListener
                if (host == null) {
                    MediaController.releaseFuture(future)
                    controllerFuture = null
                    return@addListener
                }
                controller = bound
                bound.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) = publishOnce()
                })
                publishOnce()
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun publishLoop(host: LanSyncHost) {
        publishing?.cancel()
        publishing = scope.launch {
            while (isActive && this@LanSyncAndroid.host === host) {
                publishOnce()
                delay(PUBLISH_MS)
            }
        }
    }

    private fun publishOnce() {
        val host = host ?: return
        val controller = controller ?: return
        val now = System.currentTimeMillis()
        val count = controller.mediaItemCount
        val index = if (count > 0) controller.currentMediaItemIndex.coerceIn(0, count - 1) else 0
        val songs = (0 until minOf(count, MAX_QUEUE)).map { position ->
            val item = controller.getMediaItemAt(position)
            val metadata = item.mediaMetadata
            LanSyncSong(
                videoId = item.mediaId.takeIf { it.isNotBlank() } ?: "item-$position",
                title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "Unknown track",
                artist = metadata.artist?.toString()?.takeIf { it.isNotBlank() }
                    ?: metadata.albumArtist?.toString()?.takeIf { it.isNotBlank() }
                    ?: metadata.albumTitle?.toString().orEmpty(),
                thumbnailUrl = metadata.artworkUri?.toString(),
                durationMs = if (position == index) {
                    controller.duration.takeIf { it > 0 } ?: (metadata.durationMs ?: 0L)
                } else {
                    metadata.durationMs ?: 0L
                },
            )
        }
        host.publish(
            LanSyncSession(
                deviceId = deviceId(),
                deviceName = deviceName(),
                songs = songs,
                index = index,
                positionMs = controller.currentPosition.coerceAtLeast(0L),
                isPlaying = controller.isPlaying,
                positionAtEpochMs = now,
                updatedAtEpochMs = now,
                shuffle = controller.shuffleModeEnabled,
                repeat = when (controller.repeatMode) {
                    Player.REPEAT_MODE_ONE -> "ONE"
                    Player.REPEAT_MODE_ALL -> "ALL"
                    else -> "OFF"
                },
                speed = controller.playbackParameters.speed.takeIf { it > 0f } ?: 1f,
            ),
        )
    }

    private fun stopHost() {
        publishing?.cancel()
        publishing = null
        starting = false
        host?.stop()
        host = null
        hostHash = null
        hostFlow.value = null
        unregister()
        controllerFuture?.let { future -> runCatching { MediaController.releaseFuture(future) } }
        controllerFuture = null
        controller = null
    }

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun saveDevices(devices: List<LanSyncDevice>) {
        runCatching {
            prefs().edit().putString(KEY_DEVICES, LanSyncJson.encodeToString(devices)).apply()
        }
    }

    private fun deviceId(): String {
        val p = prefs()
        p.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val created = "phone-${UUID.randomUUID()}"
        p.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    private fun deviceName(): String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Phone"

    companion object {
        private const val TAG = "LanSyncAndroid"
        private const val PREFS = "bitchord_lan_sync"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICES = "approved_devices"
        private const val KEY_CODE = "pairing_code"
        private const val PUBLISH_MS = 1_000L
        private const val ACCOUNT_RECHECK_MS = 30_000L
        private const val MAX_QUEUE = 200

        private val hostFlow = MutableStateFlow<LanSyncHost?>(null)

        /** The running host, so Settings can show its code, approve devices and remove them. */
        val hostState: StateFlow<LanSyncHost?> = hostFlow.asStateFlow()

        @Volatile
        private var instance: LanSyncAndroid? = null

        fun install(context: Context) {
            // LAN sync UI is gone and the feature is retired. Never start the
            // host merely because an old build or preference enabled it.
            Log.d(TAG, "LAN sync is disabled; host not started")
        }
    }
}
