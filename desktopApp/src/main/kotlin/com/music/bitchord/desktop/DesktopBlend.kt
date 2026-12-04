package com.music.bitchord.desktop

import com.music.bitchord.data.blend.BlendArtist
import com.music.bitchord.data.blend.BlendNetworkPairer
import com.music.bitchord.data.blend.BlendProfile
import com.music.bitchord.data.blend.BlendRepository
import com.music.bitchord.data.blend.BlendSong
import com.music.bitchord.data.blend.BlendStore
import com.music.bitchord.data.blend.BlendTaste
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.prefs.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The desktop's Blend store, pairing server and taste source.
 *
 * The store is the same preferences node pattern as every other desktop
 * setting. The taste is the desktop Replay's top artists and songs, plus the
 * genres Last.fm knows for those artists when the listener has configured a
 * Last.fm key — the same service and the same opt-in the phone's Replay page
 * uses for its genre chart. Without a key there are simply no genre rows, and a
 * Blend still pairs on artists and songs.
 */
internal object DesktopBlend {

    private val preferences: Preferences =
        Preferences.userRoot().node("com.music.bitchord.desktop.blend")

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    val repository = BlendRepository(
        store = object : BlendStore {
            override fun read(): String? = preferences.get(KEY, null)

            override fun write(value: String) {
                preferences.put(KEY, value)
            }
        },
        clock = { System.currentTimeMillis() },
    )

    val pairer = BlendNetworkPairer(repository)

    /**
     * This computer's profile, from the listening it has recorded.
     *
     * Everything is best-effort: no listening yet still makes a profile with a
     * name and peer id, which is exactly what pairing with somebody who has more
     * history should allow.
     */
    suspend fun profile(): BlendProfile {
        val summary = runCatching { DesktopListeningStats.summary() }.getOrNull()
        var artists = summary?.artists.orEmpty().take(5).map {
            BlendArtist(it.title, it.browseId, it.artworkUrl)
        }
        var songs = summary?.songs.orEmpty().take(5).map { entry ->
            entry.song.toBlendSong()
        }
        // As on the phone: an empty history still has a library, and the local
        // playlists are the listening this computer would otherwise be bland on.
        // Without a fallback the first Blend from a fresh install matched at 0%.
        if (artists.isEmpty() && songs.isEmpty()) {
            val library = runCatching {
                DesktopPersistence().playlists()
                    .flatMap { it.songs }
                    .filter { it.videoId.isNotBlank() }
                    .distinctBy { it.videoId }
            }.getOrDefault(emptyList())
            songs = library.take(5).map { it.toBlendSong() }
            artists = library
                .mapNotNull { it.artist.takeIf(String::isNotBlank) }
                .groupingBy { it.trim() }
                .eachCount()
                .entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
                .take(5)
                .map { BlendArtist(name = it.key) }
        }
        val genreWeights = if (artists.isEmpty()) {
            emptyList()
        } else {
            val ranked = summary?.artists.orEmpty().take(5)
            withContext(Dispatchers.IO) {
                ranked.flatMap { artist ->
                    topTags(artist.title).map { tag -> tag to artist.ms }
                }
            }
        }
        return repository.localProfile(genreWeights, artists, songs)
    }

    private fun com.music.bitchord.data.model.Song.toBlendSong() = BlendSong(
        videoId = videoId,
        title = title,
        artist = artist,
        artworkUrl = thumbnailUrl,
        durationText = durationText,
    )

    /** A profile with the currently typed name, without re-reading the history. */
    fun rename(profile: BlendProfile, name: String): BlendProfile =
        profile.copy(displayName = name.trim().ifEmpty { "You" })

    /**
     * Last.fm's folksonomy for one artist, cached for good.
     *
     * The same reasoning as the phone's [com.music.bitchord.data.stats.ArtistFacts]:
     * tags are not genres, so only the first two tags are kept and only when a
     * key exists at all. A failed lookup is cached as "no tags" for this session
     * so opening the hub offline does not wait on every artist again.
     */
    private fun topTags(artist: String): List<String> {
        val key = artist.trim()
        if (key.isEmpty()) return emptyList()
        val cacheKey = "tags_" + key.lowercase(Locale.ROOT).take(80)
        preferences.get(cacheKey, null)?.let { cached ->
            return cached.split('\u0001').filter(String::isNotBlank)
        }
        val apiKey = runCatching { DesktopScrobbleSettings.lastfmApiKey.value }
            .getOrNull()
            ?.takeIf(String::isNotBlank)
            ?: System.getProperty("bitchord.lastfm.key")
            ?: System.getenv("BITCHORD_LASTFM_API_KEY")
        if (apiKey.isNullOrBlank()) return emptyList()
        val tags = runCatching {
            val query = "method=artist.getTopTags&api_key=${URLEncoder.encode(apiKey, "UTF-8")}" +
                "&artist=${URLEncoder.encode(key, "UTF-8")}&format=json&autocorrect=1"
            val connection = URL("https://ws.audioscrobbler.com/2.0/?$query")
                .openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 1_200
                connection.readTimeout = 1_200
                connection.setRequestProperty("User-Agent", "BitChord")
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return emptyList()
                val text = connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val root = json.parseToJsonElement(text)
                val tagArray = root
                    .let { it as? kotlinx.serialization.json.JsonObject }
                    ?.get("toptags")
                    ?.let { it as? kotlinx.serialization.json.JsonObject }
                    ?.get("tag")
                    ?.let { it as? kotlinx.serialization.json.JsonArray }
                    ?: return emptyList()
                tagArray.mapNotNull { element ->
                    (element as? kotlinx.serialization.json.JsonObject)
                        ?.get("name")
                        ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
                        ?.content
                        ?.takeIf(String::isNotBlank)
                }.take(2)
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(emptyList())
        preferences.put(cacheKey, tags.joinToString("\u0001"))
        return tags
    }

    private const val KEY = "blend_vault"
}
