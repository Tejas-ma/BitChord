/*
 * This file is adapted from Prism Connect (https://github.com/Yigder/Prism),
 * app/src/main/java/com/prism/music/connect/HandoffProtocol.kt, licensed under
 * GPL-3.0. Credit to the Prism project. The queue uses BitChord's Song wire
 * type instead of Prism's Song model.
 */
package com.music.bitchord.connect.handoff

import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A portable track on the wire. Local files stay on the sender. */
@Serializable
data class HandoffSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    val artistId: String? = null,
    val albumId: String? = null,
    val albumName: String? = null,
    val isVideo: Boolean = false,
    val isExplicit: Boolean? = null,
    val artists: List<HandoffArtist> = emptyList(),
)

@Serializable
data class HandoffArtist(val name: String, val browseId: String? = null)

private val YT_ID = Regex("^[A-Za-z0-9_-]{11}$")

/** Whether this song can be played on the other device. */
fun Song.isHandoffPortable(): Boolean = localUri == null && localPath == null && YT_ID.matches(videoId)

fun Song.toHandoff(): HandoffSong? {
    if (!isHandoffPortable()) return null
    return HandoffSong(
        videoId = videoId,
        title = title.take(MAX_TEXT),
        artist = artist.take(MAX_TEXT),
        thumbnailUrl = thumbnailUrl?.takeIf { it.length <= HandoffSnapshot.MAX_COVER },
        durationText = durationText,
        artistId = artistId,
        albumId = albumId,
        albumName = albumName?.take(MAX_TEXT),
        isVideo = isVideo,
        isExplicit = isExplicit,
        artists = artists.take(8).map { HandoffArtist(it.name.take(MAX_TEXT), it.browseId) },
    )
}

fun HandoffSong.toSong(): Song = Song(
    videoId = videoId,
    title = title,
    artist = artist,
    thumbnailUrl = thumbnailUrl,
    durationText = durationText,
    artistId = artistId,
    artists = artists.map { ArtistRef(it.name, it.browseId) },
    albumId = albumId,
    albumName = albumName,
    isVideo = isVideo,
    isVideoOrigin = isVideo,
    isExplicit = isExplicit,
)

private const val MAX_TEXT = 500

/**
 * What is playing, as it moves from one device to another: the whole queue,
 * the song it is on and where, play order (shuffled or not) and repeat.
 */
@Serializable
data class HandoffSnapshot(
    val songs: List<HandoffSong>,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
    val shuffle: Boolean = false,
    val order: List<Int> = emptyList(),
    val repeat: Int = 0,
    val title: String = "",
    val left: Int = 0,
) {
    /** Made safe to play here, with the index and order moved to match. */
    fun cleaned(): HandoffSnapshot? {
        if (index !in songs.indices) return null
        val keep = songs.mapIndexedNotNull { i, s ->
            if (YT_ID.matches(s.videoId) && s.title.isNotBlank() && s.title.length <= MAX_TEXT) {
                i to s.copy(thumbnailUrl = s.thumbnailUrl?.takeIf { u -> u.length <= MAX_COVER })
            } else null
        }
        if (keep.isEmpty()) return null
        var bounded = keep
        if (bounded.size > MAX_SONGS) {
            val can = bounded.mapTo(HashSet()) { it.first }
            val plays = order.takeIf { shuffle && it.size <= songs.size }
                ?.filter { it in can }?.distinct()?.takeIf { it.size == bounded.size }
                ?: bounded.map { it.first }
            val from = (plays.indexOf(index) - KEEP_BEFORE).coerceIn(0, plays.size - MAX_SONGS)
            val window = plays.subList(from, from + MAX_SONGS).toHashSet()
            bounded = bounded.filter { it.first in window }
        }
        val newIndex = HashMap<Int, Int>()
        bounded.forEachIndexed { n, (old, _) -> newIndex[old] = n }
        val at = newIndex[index] ?: return null
        val playOrder = if (shuffle && order.size <= songs.size) order.mapNotNull { newIndex[it] }.distinct() else emptyList()
        val orderOk = playOrder.size == bounded.size
        return copy(
            songs = bounded.map { it.second },
            index = at,
            positionMs = positionMs.coerceIn(0, MAX_MS),
            shuffle = shuffle && orderOk,
            order = if (shuffle && orderOk) playOrder else emptyList(),
            repeat = repeat.coerceIn(0, 2),
            title = title.take(200),
        )
    }

    fun leftOut(cleaned: HandoffSnapshot): Int = songs.size - cleaned.songs.size + left.coerceIn(0, 100_000)

    companion object {
        const val MAX_SONGS = 2_000
        private const val KEEP_BEFORE = 200
        const val MAX_MS = 7 * 24 * 3_600_000L
        const val MAX_COVER = 600
    }
}

/** One message per line between two devices. Version 2: X25519 + AES-GCM. */
@Serializable
sealed class HMsg {
    @Serializable @SerialName("hello")
    data class Hello(
        val name: String,
        val device: String,
        val version: Int = Handoff.VERSION,
        val key: String = "",
        val nonce: String = "",
        val tv: Boolean = false,
        val kind: String = "",
    ) : HMsg()

    @Serializable @SerialName("challenge")
    data class Challenge(
        val name: String,
        val device: String,
        val nonce: String,
        val key: String = "",
        val tv: Boolean = false,
        val kind: String = "",
    ) : HMsg()

    @Serializable @SerialName("auth")
    data class Auth(val mac: String) : HMsg()

    @Serializable @SerialName("auth_ok")
    data class AuthOk(val mac: String) : HMsg()

    @Serializable @SerialName("pair_request")
    data object PairRequest : HMsg()

    @Serializable @SerialName("enter_code")
    data object EnterCode : HMsg()

    @Serializable @SerialName("commit")
    data class Commit(val c: String) : HMsg()

    @Serializable @SerialName("reveal")
    data class Reveal(val n: String) : HMsg()

    @Serializable @SerialName("paired")
    data object Paired : HMsg()

    @Serializable @SerialName("ok")
    data object Ok : HMsg()

    @Serializable @SerialName("denied")
    data class Denied(val reason: String, val unpaired: Boolean = false) : HMsg()

    /** Play this here (the caller stops once it is going). */
    @Serializable @SerialName("move")
    data class Move(val snapshot: HandoffSnapshot) : HMsg()

    /** Send me what you are playing (and stop once I have it). */
    @Serializable @SerialName("pull")
    data object Pull : HMsg()

    /** Ask whether this device is playing and since when, without changing anything. */
    @Serializable @SerialName("status")
    data object Status : HMsg()

    @Serializable @SerialName("status_info")
    data class StatusInfo(val playing: Boolean, val since: Long) : HMsg()

    @Serializable @SerialName("snapshot")
    data class Snap(val snapshot: HandoffSnapshot) : HMsg()

    /** It is playing on this side now: the other side can stop. */
    @Serializable @SerialName("moved")
    data object Moved : HMsg()
}

object HWire {
    val json = Json { classDiscriminator = "t"; ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(m: HMsg): String = json.encodeToString(HMsg.serializer(), m)
    fun decode(line: String): HMsg? = runCatching { json.decodeFromString(HMsg.serializer(), line) }.getOrNull()
}

/** Reads one UTF-8 line at a time with a length bound. */
private class LineReader(private val input: InputStream, var max: Int) {
    private val buf = ByteArrayOutputStream()

    fun readLine(): String? {
        buf.reset()
        while (true) {
            val c = input.read()
            if (c < 0) return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8.name())
            if (c == '\n'.code) return buf.toString(Charsets.UTF_8.name())
            buf.write(c)
            if (buf.size() > max) throw java.io.IOException("line too long")
        }
    }
}

/**
 * A connection between two devices: [send] and [read] one message per line.
 * Once [channel] is set every line is sealed ("e:" and Base64).
 */
class HLink(private val socket: Socket) : Closeable {
    private val reader = LineReader(socket.getInputStream().buffered(), PLAIN_MAX_LINE)
    private val writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)

    @Volatile
    var channel: SealedChannel? = null
        set(value) {
            field = value
            reader.max = if (value != null) SEALED_MAX_LINE else PLAIN_MAX_LINE
        }

    val remote: String get() = socket.inetAddress?.hostAddress ?: "?"

    fun timeout(ms: Int) { runCatching { socket.soTimeout = ms } }

    @Volatile private var closer: ScheduledFuture<*>? = null

    fun deadline(ms: Long) {
        closer?.cancel(false)
        closer = if (ms > 0) DEADLINES.schedule({ close() }, ms, TimeUnit.MILLISECONDS) else null
    }

    fun send(m: HMsg): Boolean = synchronized(writer) {
        val text = HWire.encode(m)
        val line = channel?.let { "e:" + Base64.getEncoder().encodeToString(it.seal(text.toByteArray())) } ?: text
        runCatching { writer.write(line); writer.write("\n"); writer.flush() }.isSuccess
    }

    fun read(): HMsg? {
        while (true) {
            val line = runCatching { reader.readLine() }.getOrNull() ?: return null
            if (line.isBlank()) continue
            val ch = channel ?: return HWire.decode(line)
            if (!line.startsWith("e:")) return null
            val plain = runCatching { Base64.getDecoder().decode(line.substring(2)) }.getOrNull()?.let(ch::open) ?: return null
            return HWire.decode(plain.decodeToString())
        }
    }

    override fun close() {
        closer?.cancel(false)
        runCatching { socket.close() }
    }

    companion object {
        const val PLAIN_MAX_LINE = 16 * 1024
        const val SEALED_MAX_LINE = 4 * 1024 * 1024
        private val DEADLINES = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "handoff-deadlines").apply { isDaemon = true }
        }
    }
}

/** The code shown here while another device pairs with this one. */
data class IncomingPairing(val from: String, val code: String)

object HandoffKeys {
    private val random = SecureRandom()
    fun newCode(): String = (100_000 + random.nextInt(900_000)).toString()
}

/** A pairing code shown on the receiving device while it pairs. */
class PairingCode(private val newCode: () -> String = HandoffKeys::newCode) {
    private val _value = MutableStateFlow<String?>(null)
    val value: StateFlow<String?> = _value

    @Synchronized fun open(): String = newCode().also { _value.value = it }
    @Synchronized fun close() { _value.value = null }

    @Synchronized fun ended(code: String, matched: Boolean): Boolean {
        val inForce = _value.value == code
        if (inForce) _value.value = if (matched) null else newCode()
        return matched && inForce
    }
}

/** Serves accepted connections on bounded threads. */
class LinkGate(private val max: Int, private val perAddress: Int, private val serve: (Socket) -> Unit) {
    private val threads = ThreadPoolExecutor(
        0, max, 30, TimeUnit.SECONDS, java.util.concurrent.SynchronousQueue(),
    ) { r -> Thread(r, "handoff-link").apply { isDaemon = true } }
    private val from = HashMap<String, Int>()

    fun take(s: Socket): Boolean {
        val who = s.inetAddress?.hostAddress ?: "?"
        val ok = synchronized(from) {
            val n = from[who] ?: 0
            (n < perAddress).also { if (it) from[who] = n + 1 }
        }
        if (!ok) { runCatching { s.close() }; return false }
        val done = { synchronized(from) { val n = (from[who] ?: 1) - 1; if (n <= 0) from.remove(who) else from[who] = n } }
        return try {
            threads.execute { try { serve(s) } finally { runCatching { s.close() }; done() } }
            true
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            runCatching { s.close() }
            done()
            false
        }
    }
}

/** Shared constants. Kept equal on phone and desktop. */
object Handoff {
    const val VERSION = 2
    const val PORT = 47321
    const val SERVICE_LABEL = "_prismconnect"
    const val SERVICE = "$SERVICE_LABEL._tcp"
    const val NAME_PREFIX = "BitChord · "
}
