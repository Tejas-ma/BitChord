package com.music.bitchord.data.blend

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/**
 * A genre and how much of somebody's listening it accounts for.
 *
 * [percent] is a share of the genres that could be named, 0..100, and the list it
 * rides on is sorted and sums to about 100. Deliberately not a play count: the
 * other device has no way to compare counts and does not need one — all a Blend
 * shows is what two people have in common, and a share of what each listens to is
 * the only number that can be compared on both sides.
 */
@Serializable
data class BlendGenre(
    val title: String,
    val percent: Int,
)

/** One of somebody's top five artists, as their own profile says it. */
@Serializable
data class BlendArtist(
    val name: String,
    val browseId: String? = null,
    val artworkUrl: String? = null,
)

/** One of somebody's top five songs. */
@Serializable
data class BlendSong(
    val videoId: String,
    val title: String,
    val artist: String = "",
    val artworkUrl: String? = null,
    val durationText: String? = null,
)

/**
 * What a Blend asks another device for, and all it ever shares.
 *
 * The field list is the privacy contract: a display name, a genre breakdown, the
 * top five artists and songs, and a random peer id. There is no listening
 * history, no timestamps, no account id, no e-mail address and no device id —
 * not hidden in a nested object, simply not here. [BlendCodec] round-trips
 * exactly this shape, so anything else could not be sent by accident.
 */
@Serializable
data class BlendProfile(
    val displayName: String,
    val peerId: String,
    val genres: List<BlendGenre> = emptyList(),
    val artists: List<BlendArtist> = emptyList(),
    val songs: List<BlendSong> = emptyList(),
)

/** Who contributed a track to a Blend, from the point of view of this device. */
@Serializable
enum class BlendContributor {
    SELF,
    PEER,
    BOTH,
}

/**
 * One row of a blended playlist.
 *
 * [contributor] is relative to whichever device the playlist was built on. Two
 * devices therefore share the same tracks in the same order, and each is told
 * whether a song is theirs, the other's, or both's.
 */
@Serializable
data class BlendTrack(
    val videoId: String,
    val title: String,
    val artist: String = "",
    val artworkUrl: String? = null,
    val durationText: String? = null,
    val contributor: BlendContributor = BlendContributor.BOTH,
)

/**
 * A saved Blend.
 *
 * [localName] and [peerName] are snapshots, so a Blend still reads correctly
 * after somebody renames themselves. [peerProfile] is kept for exactly one
 * reason: "Send my code back" has to be able to produce a code after this page
 * has been reopened, when the pairing server that originally answered is gone.
 */
@Serializable
data class BlendPlaylist(
    val id: String,
    val localName: String,
    val peerName: String,
    val peerId: String,
    val localPeerId: String = "",
    val tasteMatchPercent: Int,
    val sharedGenres: List<BlendGenre> = emptyList(),
    val tracks: List<BlendTrack> = emptyList(),
    val customCoverUri: String? = null,
    val isMutualSync: Boolean = false,
    val peerProfile: BlendProfile? = null,
    val createdAtMs: Long = 0L,
) {
    /** `<you> + <peer>`, the way every card, title and share card names it. */
    fun name(): String = "$localName + $peerName"

    /** `On both devices: you and <peer> have the same Blend`, or the pending line. */
    fun syncLabel(): String = if (isMutualSync) {
        "On both devices: you and $peerName have the same Blend"
    } else {
        "Waiting for $peerName to send their code back"
    }
}

/**
 * The short payload a QR square carries.
 *
 * Only where to find the host and how to prove the pairing — no profile. The
 * profile a full `BITBLEND1:` code carries (five artists, five songs, their
 * artwork URLs and the genre breakdown) can push that code past the largest QR
 * version at error-correction M, which is what left the Blend sheet showing an
 * empty white square. The joining device fetches the profile over the pairing
 * server instead, and the full code is still what copy/paste and sharing use.
 */
@Serializable
data class BlendQrPayload(
    val v: Int = 1,
    val ips: List<String> = emptyList(),
    val port: Int = 0,
    val token: String = "",
)

/**
 * The `.bitblend`-style text code a camera or a paste box accepts.
 *
 * `BITBLEND1:` then base64url of a compact JSON payload. Base64url without
 * padding because the code is also typed and pasted: `+`, `/` and `=` are the
 * three characters people reliably drop, and none of them appear in the alphabet.
 * A QR square may instead carry [QR_PREFIX] and [BlendQrPayload]; [decode]
 * accepts both.
 */
@Serializable
data class BlendCodePayload(
    val v: Int = 1,
    val ips: List<String> = emptyList(),
    val port: Int = 0,
    val token: String = "",
    val profile: BlendProfile,
)

object BlendCodec {

    const val PREFIX = "BITBLEND1:"

    /** The compact QR-only prefix, deliberately separate from the pasted code. */
    const val QR_PREFIX = "BITBLEND_QR1|"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** The code for [payload], or a fragment-free payload if none is given. */
    fun encode(payload: BlendCodePayload): String =
        PREFIX + Base64Url.encode(json.encodeToString(BlendCodePayload.serializer(), payload).encodeToByteArray())

    /**
     * The short QR code for [payload]: addresses, port and token, nothing else.
     *
     * Always small enough for a low QR version — a handful of dots at the width a
     * laptop screen is read from — where the full code may not be encodable at all.
     */
    fun encodeQr(payload: BlendCodePayload): String = QR_PREFIX + Base64Url.encode(
        json.encodeToString(
            BlendQrPayload.serializer(),
            BlendQrPayload(ips = payload.ips, port = payload.port, token = payload.token),
        ).encodeToByteArray(),
    )

    /**
     * Decodes a scanned, pasted or pasted-back code.
     *
     * Tolerant of the two things a scanner adds: surrounding whitespace and a
     * lowercased scheme. Everything else has to be one of ours — a URL, a party
     * invite or a bare token is refused rather than handed to a pairing attempt.
     */
    fun decode(code: String?): BlendCodePayload? {
        val text = code?.let(::normalize) ?: return null
        if (text.startsWith(QR_PREFIX, ignoreCase = true)) {
            val bytes = Base64Url.decode(text.substring(QR_PREFIX.length)) ?: return null
            val compact = runCatching {
                json.decodeFromString(BlendQrPayload.serializer(), bytes.decodeToString())
            }.getOrNull() ?: return null
            if (compact.v != 1 || compact.token.isBlank() || compact.ips.isEmpty() || compact.port <= 0) {
                return null
            }
            // An empty peer id marks this as a QR code: the profile comes from the
            // host's HTTP reply rather than from the code itself.
            return BlendCodePayload(
                v = compact.v,
                ips = compact.ips,
                port = compact.port,
                token = compact.token,
                profile = BlendProfile(displayName = "Peer", peerId = ""),
            )
        }
        if (text.length <= PREFIX.length) return null
        if (!text.startsWith(PREFIX, ignoreCase = true)) return null
        val body = text.substring(PREFIX.length)
        val bytes = Base64Url.decode(body) ?: return null
        return runCatching {
            json.decodeFromString(BlendCodePayload.serializer(), bytes.decodeToString())
        }.getOrNull()?.takeIf { it.v == 1 && it.profile.peerId.isNotBlank() }
    }

    /**
     * A pasted code, stripped of everything a paste box or a chat app adds.
     *
     * Surrounding quotes and backticks, and every whitespace character — a code
     * copied from a message that wrapped it hex-edits itself into several lines,
     * and the base64url alphabet never contains whitespace, so removing all of
     * it can only repair a code rather than change one.
     */
    private fun normalize(code: String): String =
        code.trim().trim('"', '\'', '`').filterNot(Char::isWhitespace)
}

/**
 * Who a Blend is, what it contains, and in what order — deterministically.
 *
 * Both devices run this over the same two profiles and must arrive at the same
 * playlist. Nothing here reads a clock, a locale, a hash iteration order or the
 * network: the ordering is by lowercased title and then video id, the shared
 * genre list is sorted by combined share, and the interleave is the same
 * round-robin from the lower peer id upward. That is what makes a mutual Blend
 * something both sides can save without a second round trip.
 */
object BlendTaste {

    /**
     * The taste-match percentage, 0..100, from genres, artists and songs.
     *
     * Only the parts both profiles actually have are counted, and their weights
     * are renormalised over exactly those parts. A profile with no genre rows
     * (a device with no Last.fm key, or no listening yet) must not cap the match
     * at the genre share: two people who share their whole top five should read
     * as a high match even when neither device could name a genre. Conversely a
     * pair with nothing in common in every measurable part is 0.
     *
     * Names are normalised before comparing — case, punctuation and a leading
     * "the" are not a taste difference — so "The Weeknd" and "weeknd" count as
     * the same artist.
     */
    fun match(a: BlendProfile, b: BlendProfile): Int {
        val parts = ArrayList<Pair<Double, Int>>(3)
        if (a.genres.isNotEmpty() && b.genres.isNotEmpty()) {
            parts += genreSimilarity(a.genres, b.genres) to GENRE_WEIGHT
        }
        if (a.artists.isNotEmpty() && b.artists.isNotEmpty()) {
            parts += similarity(a.artists.map { it.name }, b.artists.map { it.name }) to ARTIST_WEIGHT
        }
        if (a.songs.isNotEmpty() && b.songs.isNotEmpty()) {
            parts += similarity(a.songs.map(::songKey), b.songs.map(::songKey)) to SONG_WEIGHT
        }
        if (parts.isEmpty()) return 0
        val weight = parts.sumOf { it.second }.coerceAtLeast(1)
        val score = parts.sumOf { (value, part) -> value * part } / weight
        return kotlin.math.round(score * 100).toInt().coerceIn(0, 100)
    }

    /** The genres both profiles share, largest combined share first, as one list. */
    fun sharedGenres(a: BlendProfile, b: BlendProfile, limit: Int = 5): List<BlendGenre> {
        // Keyed by the normalised name so "R&B" and "r & b" are one genre, but
        // displayed with the first spelling either profile used.
        val merged = LinkedHashMap<String, Triple<String, Int, Int>>()
        fun add(genres: List<BlendGenre>) {
            genres.forEach { genre ->
                val key = normalizeName(genre.title)
                if (key.isEmpty()) return@forEach
                val current = merged[key] ?: Triple(genre.title.trim(), 0, 0)
                merged[key] = Triple(current.first, current.second + genre.percent, current.third + 1)
            }
        }
        add(a.genres)
        add(b.genres)
        val shared = merged.filterValues { it.third > 1 }
        if (shared.isEmpty()) return emptyList()
        val total = shared.values.sumOf { it.second }.coerceAtLeast(1)
        return shared.entries
            .sortedWith(compareByDescending<Map.Entry<String, Triple<String, Int, Int>>> { it.value.second }.thenBy { it.key })
            .take(limit)
            .map { (_, value) ->
                BlendGenre(title = value.first, percent = (value.second * 100 / total).coerceIn(0, 100))
            }
    }

    /**
     * The mutual playlist both devices save.
     *
     * [lower] and [higher] are the two profiles ordered by peer id; the tracks
     * are ordered for that pair, and [localPeerId] only decides whether a row
     * reads as yours, theirs or both. Passing the same pair in the same order
     * from either device therefore produces the same songs in the same order.
     */
    fun blend(
        lower: BlendProfile,
        higher: BlendProfile,
        localPeerId: String,
        localName: String,
        peerName: String,
        id: String,
        isMutualSync: Boolean,
        createdAtMs: Long = 0L,
    ): BlendPlaylist {
        val shared = sharedSongs(lower, higher)
        val lowerOnly = lower.onlySongs() - shared.keys
        val higherOnly = higher.onlySongs() - shared.keys
        val order = interleave(shared.keys.toList(), lowerOnly.keys.toList(), higherOnly.keys.toList())
        val rows = order.map { key ->
            val song = shared[key] ?: lowerOnly[key] ?: higherOnly[key]!!
            val contributor = when {
                key in shared -> BlendContributor.BOTH
                key in lowerOnly -> if (localPeerId == lower.peerId) BlendContributor.SELF else BlendContributor.PEER
                else -> if (localPeerId == lower.peerId) BlendContributor.PEER else BlendContributor.SELF
            }
            BlendTrack(
                videoId = song.videoId,
                title = song.title,
                artist = song.artist,
                artworkUrl = song.artworkUrl,
                durationText = song.durationText,
                contributor = contributor,
            )
        }
        val peerProfile = if (localPeerId == lower.peerId) higher else lower
        return BlendPlaylist(
            id = id,
            localName = localName,
            peerName = peerName,
            peerId = peerProfile.peerId,
            localPeerId = localPeerId,
            tasteMatchPercent = match(lower, higher),
            sharedGenres = sharedGenres(lower, higher),
            tracks = rows,
            isMutualSync = isMutualSync,
            peerProfile = peerProfile,
            createdAtMs = createdAtMs,
        )
    }

    /** The two profiles in a fixed order, whichever device is asking. */
    fun ordered(a: BlendProfile, b: BlendProfile): Pair<BlendProfile, BlendProfile> =
        if (a.peerId <= b.peerId) a to b else b to a

    /**
     * A profile from whatever this device knows about its own listening.
     *
     * [genreWeights] are relative weights, commonly milliseconds, and are turned
     * into the shares [BlendGenre.percent] promises. A profile with nothing in
     * it is still a valid profile: a new listener can pair, they just have less
     * in common with whoever they pair with.
     */
    fun profile(
        displayName: String,
        peerId: String,
        genreWeights: List<Pair<String, Long>> = emptyList(),
        artists: List<BlendArtist> = emptyList(),
        songs: List<BlendSong> = emptyList(),
    ): BlendProfile {
        val named = genreWeights
            .map { (title, weight) -> title.trim() to weight.coerceAtLeast(0L) }
            .filter { it.first.isNotEmpty() && it.second > 0L }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, weights) -> weights.sum() }
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key.lowercase() })
            .take(8)
        val total = named.sumOf { it.value }.coerceAtLeast(1L)
        val genres = named.map { (title, weight) ->
            BlendGenre(title, (weight * 100 / total).toInt().coerceIn(1, 100))
        }
        return BlendProfile(
            displayName = displayName.trim().ifEmpty { "You" },
            peerId = peerId,
            genres = genres,
            artists = artists.take(5),
            songs = songs.take(5),
        )
    }

    /** A random peer id, kept across restarts by the repository. */
    fun newPeerId(random: Random = Random.Default): String =
        (0 until 12).joinToString("") { random.nextInt(16).toString(16) }

    private fun genreSimilarity(a: List<BlendGenre>, b: List<BlendGenre>): Double {
        val left = HashMap<String, Int>()
        a.forEach { genre ->
            val key = normalizeName(genre.title)
            if (key.isNotEmpty()) left[key] = (left[key] ?: 0) + genre.percent.coerceAtLeast(0)
        }
        val right = HashMap<String, Int>()
        b.forEach { genre ->
            val key = normalizeName(genre.title)
            if (key.isNotEmpty()) right[key] = (right[key] ?: 0) + genre.percent.coerceAtLeast(0)
        }
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val overlap = left.keys.intersect(right.keys).sumOf { minOf(left.getValue(it), right.getValue(it)) }
        val union = left.keys.union(right.keys).sumOf { maxOf(left[it] ?: 0, right[it] ?: 0) }
        return if (union <= 0) 0.0 else (overlap.toDouble() / union).coerceIn(0.0, 1.0)
    }

    private fun similarity(a: List<String>, b: List<String>): Double {
        val left = a.mapNotNull { it.normalizedKey() }.toSet()
        val right = b.mapNotNull { it.normalizedKey() }.toSet()
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val shared = left.intersect(right).size.toDouble()
        // A name one side knows and the other only partly repeats — "Kendrick
        // Lamar" against "Kendrick Lamar feat. SZA" — still counts, at half
        // weight, but only where neither side has an exact row for it.
        val near = if (shared > 0.0) 0.0 else {
            left.count { one -> right.any { other -> one.contains(other) || other.contains(one) } }
                .toDouble() * 0.5
        }
        return (shared + near) / left.union(right).size.coerceIn(1, Int.MAX_VALUE)
    }

    /** A song is the same song by id, or by its normalised title and artist. */
    private fun songKey(song: BlendSong): String =
        song.videoId.trim().ifEmpty {
            "${normalizeName(song.title)}|${normalizeName(song.artist)}"
        }

    private fun String.normalizedKey(): String? = normalizeName(this).takeIf(String::isNotEmpty)

    private const val GENRE_WEIGHT = 55
    private const val ARTIST_WEIGHT = 25
    private const val SONG_WEIGHT = 20

    private fun BlendProfile.onlySongs(): LinkedHashMap<String, BlendSong> {
        val map = LinkedHashMap<String, BlendSong>()
        songs.sortedWith(compareBy({ it.title.lowercase() }, { it.videoId })).forEach { song ->
            // `putIfAbsent` is a JVM-only map member; `getOrPut` is the common one. First row
            // for a video id still wins, which is what the sort above is for.
            if (song.videoId.isNotBlank()) map.getOrPut(song.videoId) { song }
        }
        return map
    }

    private fun sharedSongs(a: BlendProfile, b: BlendProfile): LinkedHashMap<String, BlendSong> {
        val right = b.songs.associateBy { it.videoId }
        val shared = LinkedHashMap<String, BlendSong>()
        a.songs.sortedWith(compareBy({ it.title.lowercase() }, { it.videoId })).forEach { song ->
            val other = right[song.videoId] ?: return@forEach
            shared.getOrPut(song.videoId) {
                song.copy(
                    title = song.title.ifBlank { other.title },
                    artist = song.artist.ifBlank { other.artist },
                    artworkUrl = song.artworkUrl ?: other.artworkUrl,
                    durationText = song.durationText ?: other.durationText,
                )
            }
        }
        return shared
    }

    private fun interleave(
        shared: List<String>,
        lowerOnly: List<String>,
        higherOnly: List<String>,
    ): List<String> {
        val order = ArrayList<String>(shared.size + lowerOnly.size + higherOnly.size)
        shared.forEach { order += it }
        var index = 0
        while (index < lowerOnly.size || index < higherOnly.size) {
            lowerOnly.getOrNull(index)?.let(order::add)
            higherOnly.getOrNull(index)?.let(order::add)
            index++
        }
        return order
    }
}

/**
 * A name with the differences that are not taste differences removed.
 *
 * Lowercase, punctuation flattened to single spaces, and a leading "the"
 * dropped: two devices must agree that "The Beatles" and "beatles" name the
 * same artist, or every artist overlap reads as zero.
 */
internal fun normalizeName(value: String): String {
    val flattened = value.lowercase()
        .map { character -> if (character.isLetterOrDigit()) character else ' ' }
        .joinToString("")
        .split(' ')
        .filter(String::isNotEmpty)
        .joinToString(" ")
    return flattened.removePrefix("the ").trim()
}

/**
 * Base64url without padding, small enough to live in `commonMain`.
 *
 * `kotlin.io.encoding.Base64` would do, but it is opt-in and this project does
 * not opt in per source set. The alphabet is the URL-safe one for the reason in
 * [BlendCodec]'s comment; the decoder is strict about every other character,
 * because a code is only ever produced by [encode].
 */
internal object Base64Url {

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size * 4 + 2) / 3)
        var index = 0
        while (index < bytes.size) {
            val b0 = bytes[index].toInt() and 0xFF
            val b1 = bytes.getOrNull(index + 1)?.toInt()?.and(0xFF)
            val b2 = bytes.getOrNull(index + 2)?.toInt()?.and(0xFF)
            out.append(ALPHABET[b0 shr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or ((b1 ?: 0) shr 4)])
            if (b1 == null) break
            out.append(ALPHABET[((b1 and 0x0F) shl 2) or ((b2 ?: 0) shr 6)])
            if (b2 == null) break
            out.append(ALPHABET[b2 and 0x3F])
            index += 3
        }
        return out.toString()
    }

    fun decode(value: String): ByteArray? {
        val clean = value.trim().trimEnd('=')
        if (clean.isEmpty() || clean.length % 4 == 1) return null
        val out = ByteArray(clean.length * 3 / 4)
        var length = 0
        var buffer = 0
        var bits = 0
        for (character in clean) {
            val digit = ALPHABET.indexOf(character)
            if (digit < 0) return null
            // Masked after every byte: an IntShifted unbounded would lose the
            // leading bits of a code longer than five or six characters.
            buffer = (buffer shl 6) or digit
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[length++] = ((buffer shr bits) and 0xFF).toByte()
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        if (length == out.size) return out
        return out.copyOf(length)
    }
}
