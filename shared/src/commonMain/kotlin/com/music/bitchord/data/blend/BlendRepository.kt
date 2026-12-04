package com.music.bitchord.data.blend

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/**
 * The one thing this repository needs from a platform: somewhere to keep a string.
 *
 * Android backs it with SharedPreferences, the desktop with a preferences node.
 * Reading and writing are synchronous because the payload is a few kilobytes and
 * every caller is already off the main thread when a Blend is saved.
 */
interface BlendStore {
    fun read(): String?
    fun write(value: String)
}

/** What is on disk: the name, the peer id, and the saved Blends, nothing else. */
@Serializable
private data class BlendVault(
    val displayName: String = "",
    val peerId: String = "",
    val blends: List<BlendPlaylist> = emptyList(),
)

/**
 * Saved Blends, and the identity a new one is paired under.
 *
 * The repository is the only place that writes, so a card, a playlist and the
 * name field all observe the same [blends] and [displayName] and cannot drift.
 * A Blend is keyed by its id; saving another with the same peer id replaces the
 * old one, which is what re-pairing with somebody should do rather than leaving
 * two identical cards behind.
 */
class BlendRepository(
    private val store: BlendStore,
    private val clock: () -> Long = { 0L },
    private val random: Random = Random.Default,
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private data class Saved(
        val displayName: String,
        val peerId: String,
        val blends: List<BlendPlaylist>,
    )

    private val loaded: Saved = read()

    private val _displayName = MutableStateFlow(loaded.displayName)
    val displayName: StateFlow<String> = _displayName.asStateFlow()

    private val _peerId = MutableStateFlow(loaded.peerId)
    val peerId: StateFlow<String> = _peerId.asStateFlow()

    private val _blends = MutableStateFlow(loaded.blends)
    val blends: StateFlow<List<BlendPlaylist>> = _blends.asStateFlow()

    init {
        if (loaded.peerId.isBlank()) {
            _peerId.value = BlendTaste.newPeerId(random)
            persist()
        }
    }

    /** The name shown on other devices; blank input falls back to "You". */
    fun setDisplayName(name: String) {
        val trimmed = name.trim().take(48)
        if (trimmed == _displayName.value) return
        _displayName.value = trimmed
        persist()
    }

    /** This device's own profile from the listening it currently has. */
    fun localProfile(
        genreWeights: List<Pair<String, Long>> = emptyList(),
        artists: List<BlendArtist> = emptyList(),
        songs: List<BlendSong> = emptyList(),
    ): BlendProfile = BlendTaste.profile(
        displayName = _displayName.value.ifBlank { "You" },
        peerId = _peerId.value,
        genreWeights = genreWeights,
        artists = artists,
        songs = songs,
    )

    /**
     * Saves the two-way Blend both devices answer with.
     *
     * Runs [BlendTaste.blend] over the pair in peer-id order, so the host and
     * the joining device arrive at the same songs in the same order. The id is the
     * peer's, because re-pairing with them should replace the old card.
     */
    fun saveMutual(local: BlendProfile, peer: BlendProfile, createdAtMs: Long = clock()): BlendPlaylist {
        val (lower, higher) = BlendTaste.ordered(local, peer)
        val playlist = BlendTaste.blend(
            lower = lower,
            higher = higher,
            localPeerId = local.peerId,
            localName = local.displayName.ifBlank { "You" },
            peerName = peer.displayName.ifBlank { "them" },
            id = peer.peerId,
            isMutualSync = true,
            createdAtMs = createdAtMs,
        )
        upsert(playlist)
        return playlist
    }

    /**
     * Saves the one-way Blend for somebody whose network is unreachable.
     *
     * `isMutualSync = false` is what the card and the detail page read as the
     * pending line; "Send my code back" is what turns it into [saveMutual].
     */
    fun saveFromCode(local: BlendProfile, peer: BlendProfile, createdAtMs: Long = clock()): BlendPlaylist {
        val (lower, higher) = BlendTaste.ordered(local, peer)
        val playlist = BlendTaste.blend(
            lower = lower,
            higher = higher,
            localPeerId = local.peerId,
            localName = local.displayName.ifBlank { "You" },
            peerName = peer.displayName.ifBlank { "them" },
            id = peer.peerId,
            isMutualSync = false,
            createdAtMs = createdAtMs,
        )
        upsert(playlist)
        return playlist
    }

    fun upsert(playlist: BlendPlaylist) {
        val current = _blends.value
        val existing = current.firstOrNull { it.id == playlist.id }
        _blends.value = when {
            existing == null -> (listOf(playlist) + current).sortedWith(
                compareByDescending<BlendPlaylist> { it.createdAtMs }.thenBy { it.id },
            )
            else -> current.map { if (it.id == playlist.id) playlist else it }
        }
        persist()
    }

    fun find(id: String): BlendPlaylist? = _blends.value.firstOrNull { it.id == id }

    /** `Pick a cover`, or null to go back to the generated Blend cover. */
    fun setCover(id: String, uri: String?) {
        val current = find(id) ?: return
        upsert(current.copy(customCoverUri = uri?.takeIf { it.isNotBlank() }))
    }

    /** `Remove this Blend`, with no other saved Blend touched. */
    fun remove(id: String) {
        val current = _blends.value
        if (current.none { it.id == id }) return
        _blends.value = current.filterNot { it.id == id }
        persist()
    }

    private fun read(): Saved {
        val raw = runCatching { store.read() }.getOrNull() ?: return Saved("", "", emptyList())
        val vault = runCatching { json.decodeFromString(BlendVault.serializer(), raw) }.getOrNull()
            ?: return Saved("", "", emptyList())
        return Saved(
            displayName = vault.displayName,
            peerId = vault.peerId,
            blends = vault.blends.filter { it.id.isNotBlank() && it.peerId.isNotBlank() },
        )
    }

    private fun persist() {
        val vault = BlendVault(
            displayName = _displayName.value,
            peerId = _peerId.value,
            blends = _blends.value,
        )
        runCatching {
            store.write(json.encodeToString(BlendVault.serializer(), vault))
        }
    }
}
