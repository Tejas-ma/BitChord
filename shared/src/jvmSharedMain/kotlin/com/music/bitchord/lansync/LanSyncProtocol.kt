package com.music.bitchord.lansync

import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The wire format between a BitChord that is playing and one that is listening in.
 *
 * The playing side is the host: it publishes what it is playing — the queue, the
 * track, where in that track it is — over a WebSocket, and announces itself on the
 * LAN so another device can find it. Devices need no account and no sign-in: the
 * host shows a short code, the listener types it, and the host approves the device
 * and gives it a random private token. Later connections present that token.
 *
 * Protocol 1 (same signed-in account hash) is still accepted by the host when a
 * device on the same account presents it, so an older app version keeps working
 * beside this one. Protocol 2 is the pairing-code and token handshake.
 */
const val LAN_SYNC_PROTOCOL = 2

/** Older apps that paired with the same-account hash. */
const val LAN_SYNC_PROTOCOL_LEGACY = 1

/** The DNS-SD type the host registers and a receiver browses for. */
const val LAN_SYNC_SERVICE_TYPE = "_bitchord._tcp.local."

/** Where the live WebSocket is served, on whatever port the host took. */
const val LAN_SYNC_WS_PATH = "/sync/ws"

/** The route the first cut of this shipped on, kept for older peers. */
const val LAN_SYNC_PATH = "/sync"

/** One-shot snapshot over plain HTTP: the current track, position, state and queue. */
const val LAN_SYNC_STATE_PATH = "/sync/state"

/** Asks the host to hand playback over to the caller ("pick this up on the other device"). */
const val LAN_SYNC_HANDOFF_PATH = "/sync/handoff"

/** The private token an approved device presents on HTTP and in its [LanSyncMessage.Hello]. */
const val LAN_SYNC_TOKEN_HEADER = "X-BitChord-Token"

/** Legacy (protocol 1) account-hash header, accepted only for same-account peers. */
const val LAN_SYNC_ACCOUNT_HEADER = "X-BitChord-Account"

/** The port the host asks for first; a receiver discovers the real one. */
const val LAN_SYNC_DEFAULT_PORT = 47600

/** How often the host repeats its state as a beat. */
const val LAN_SYNC_BEAT_MS = 4_000L

/** DNS-SD TXT keys: identity, display name, protocol and (legacy) short account key. */
const val LAN_SYNC_TXT_ID = "id"
const val LAN_SYNC_TXT_NAME = "n"
const val LAN_SYNC_TXT_ACCOUNT = "h"
const val LAN_SYNC_TXT_PROTOCOL = "p"

/** A track, as the receiving app needs it: enough to draw the row and nothing more. */
@Serializable
data class LanSyncSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val durationMs: Long = 0L,
)

/**
 * What the host is playing right now.
 *
 * [positionMs] is true as of [positionAtEpochMs] on the host's own clock. The
 * receiver estimates the host/receiver clock offset with ping/pong
 * ([LanSyncClock]) and ages the position on a monotonic clock — see
 * [LanSyncReceived.positionNow].
 */
@Serializable
data class LanSyncSession(
    val deviceId: String,
    val deviceName: String,
    val songs: List<LanSyncSong> = emptyList(),
    val index: Int = 0,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val positionAtEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeat: String = "OFF",
    /** The device id that last asked to pick this playback up, or null. */
    val handoffTo: String? = null,
    /** Playback speed, 1.0 at normal speed. */
    val speed: Float = 1f,
) {
    val current: LanSyncSong? get() = songs.getOrNull(index)

    /**
     * Where the track has got to by [nowEpochMs], aged from the moment the position
     * was read — never past the read plus the track's own length.
     */
    fun positionAt(nowEpochMs: Long): Long {
        val elapsed = if (isPlaying) {
            ((nowEpochMs - positionAtEpochMs).coerceAtLeast(0L) * speed).toLong()
        } else {
            0L
        }
        val duration = current?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE
        return (positionMs + elapsed).coerceIn(0L, duration)
    }
}

/** Everything one side says to the other. */
@Serializable
sealed interface LanSyncMessage {

    /**
     * The first word from either side. The client presents its private [token],
     * or the host's [pairingCode] on a first pairing. [accountHash] is only for
     * protocol 1 peers.
     */
    @Serializable
    @SerialName("hello")
    data class Hello(
        val protocol: Int = LAN_SYNC_PROTOCOL,
        val deviceId: String,
        val deviceName: String,
        /** Legacy (protocol 1): the same-account hash. Null on the host's greeting. */
        val accountHash: String? = null,
        /** Private token given after the host approved this device. */
        val token: String? = null,
        /** The host's short code, sent on a first pairing. */
        val pairingCode: String? = null,
    ) : LanSyncMessage

    /** The state, complete every time: a receiver never has to keep a delta. */
    @Serializable
    @SerialName("session")
    data class Session(val session: LanSyncSession) : LanSyncMessage

    /** Pairing progress: "code_required" or "pending". */
    @Serializable
    @SerialName("pairing")
    data class Pairing(val state: String, val message: String? = null) : LanSyncMessage

    /** The host approved this device and gave it this private token. */
    @Serializable
    @SerialName("paired")
    data class Paired(val token: String) : LanSyncMessage

    /** A device was refused: wrong code, denied, rate-limited or legacy account mismatch. */
    @Serializable
    @SerialName("reject")
    data class Reject(val reason: String) : LanSyncMessage

    /** Clock syncing: receiver sends its wall clock time; host stamps arrival and reply. */
    @Serializable
    @SerialName("ping")
    data class Ping(val id: Long, val sentAtMs: Long) : LanSyncMessage

    /** Host's answer to [Ping], carrying the four NTP timestamps. */
    @Serializable
    @SerialName("pong")
    data class Pong(
        val id: Long,
        val clientSentMs: Long,
        val hostReceiveMs: Long,
        val hostSendMs: Long,
    ) : LanSyncMessage

    /** The host has stopped. The receiver keeps what it has, marked as no longer live. */
    @Serializable
    @SerialName("bye")
    data class Bye(val deviceId: String) : LanSyncMessage
}

/** The body of [LAN_SYNC_STATE_PATH] and [LAN_SYNC_HANDOFF_PATH]. */
@Serializable
data class LanSyncState(
    val ok: Boolean,
    val session: LanSyncSession? = null,
    /** Why not, when [ok] is false. Safe to show. */
    val reason: String? = null,
)

/** What a device sends to ask for playback to move to it. */
@Serializable
data class LanSyncHandoff(
    val accountHash: String? = null,
    val deviceId: String,
    val deviceName: String = "",
    val token: String? = null,
)

/** A device the host approved, with its private token. */
@Serializable
data class LanSyncDevice(
    val deviceId: String,
    val name: String,
    val token: String,
    val approvedAtMs: Long = 0L,
)

/** A new device waiting for the host to approve or deny it. */
data class LanSyncPending(
    val deviceId: String,
    val name: String,
    val address: String? = null,
    val requestedAtMs: Long = 0L,
)

/**
 * Where a receiver keeps the private token the host gave it. The Android and
 * desktop apps back this with their own preferences; tests use the memory one.
 */
interface LanSyncTokenStore {
    fun tokenFor(hostId: String): String?
    fun saveToken(hostId: String, token: String)
    fun clearToken(hostId: String)
}

class LanSyncMemoryTokenStore : LanSyncTokenStore {
    private val tokens = mutableMapOf<String, String>()
    @Synchronized override fun tokenFor(hostId: String): String? = tokens[hostId]
    @Synchronized override fun saveToken(hostId: String, token: String) { tokens[hostId] = token }
    @Synchronized override fun clearToken(hostId: String) { tokens.remove(hostId) }
}

/** Random secrets for pairing: the short host code and the private device token. */
object LanSyncTokens {
    private val random = SecureRandom()

    fun newPairingCode(): String = "%06d".format(random.nextInt(1_000_000))

    fun newToken(): String = ByteArray(32)
        .also { random.nextBytes(it) }
        .joinToString(separator = "") { "%02x".format(it) }

    /** Constant-time comparison for tokens and codes. */
    fun matches(candidate: String?, expected: String?): Boolean {
        if (candidate.isNullOrBlank() || expected.isNullOrBlank()) return false
        return MessageDigest.isEqual(
            candidate.trim().toByteArray(Charsets.UTF_8),
            expected.trim().toByteArray(Charsets.UTF_8),
        )
    }
}

/** The encoder both ends use: unknown fields are tolerated so versions can differ. */
val LanSyncJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "type"
}

/** A host found on the LAN, or added by hand with its IP and port, ready to connect to. */
data class LanSyncPeer(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    /** Legacy protocol 1 advertisement only. Not used for pairing. */
    val accountKey: String? = null,
) {
    val url: String get() = "ws://$host:$port$LAN_SYNC_WS_PATH"
    val stateUrl: String get() = "ws://$host:$port$LAN_SYNC_STATE_PATH".replaceFirst("ws://", "http://")
    val handoffUrl: String get() = "ws://$host:$port$LAN_SYNC_HANDOFF_PATH".replaceFirst("ws://", "http://")
}

/**
 * A session as received, with the local reading it arrived at. Position is
 * aged from [positionAtReceivedMs] using a monotonic clock so host/receiver
 * wall-clock differences and wall-clock jumps do not move playback.
 */
data class LanSyncReceived(
    val session: LanSyncSession,
    /** When this device received it, on its own wall clock. */
    val receivedAtEpochMs: Long,
    /** Where the track was at [receivedAtEpochMs], in host position terms. */
    val positionAtReceivedMs: Long,
    /** True once the host has said goodbye or the socket dropped. */
    val live: Boolean = true,
    /** Local monotonic reading at receipt, for drift-free aging. */
    val receivedAtNanos: Long = 0L,
) {
    /** Where the host's track is at local monotonic time [nowNanos]. */
    fun positionNow(nowNanos: Long = System.nanoTime()): Long {
        if (!live || !session.isPlaying) return positionAtReceivedMs
        val elapsedMs = if (receivedAtNanos > 0L && nowNanos > receivedAtNanos) {
            ((nowNanos - receivedAtNanos) / 1_000_000.0 * session.speed).toLong()
        } else {
            ((System.currentTimeMillis() - receivedAtEpochMs).coerceAtLeast(0L).toDouble() * session.speed).toLong()
        }
        val duration = session.current?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE
        return (positionAtReceivedMs + elapsedMs).coerceIn(0L, duration)
    }
}
