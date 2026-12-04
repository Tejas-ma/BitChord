package com.music.bitchord.data.blend

import android.content.Context
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.spotify.LocalPlaylistStore
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import com.music.bitchord.download.Downloads

/**
 * The phone's Blend store and pairing server.
 *
 * Both applications need the same thing from a Blend and neither can see the
 * other's files, so this is only the platform half: a preferences file for what
 * is saved and the listener's own Replay as the taste a profile is made from.
 */
object AndroidBlend {

    lateinit var repository: BlendRepository
        private set

    lateinit var pairer: BlendNetworkPairer
        private set

    /** Kept for the library fallback in [profile]. */
    private lateinit var appContext: Context

    /** Called once, from [com.music.bitchord.BitChordApplication]. */
    fun install(context: Context) {
        if (::repository.isInitialized) return
        appContext = context.applicationContext
        val prefs = context.applicationContext
            .getSharedPreferences("blend", Context.MODE_PRIVATE)
        repository = BlendRepository(
            store = object : BlendStore {
                override fun read(): String? = prefs.getString(KEY, null)

                override fun write(value: String) {
                    prefs.edit().putString(KEY, value).apply()
                }
            },
            clock = { System.currentTimeMillis() },
        )
        pairer = BlendNetworkPairer(repository)
    }

    /**
     * This phone's profile from what it has listened to.
     *
     * The genres, artists and songs are the same rows Replay draws, reached
     * through [ListeningStats.summary]; nothing here is a second history, so a
     * Blend cannot claim a taste the page it sits beside would not show.
     */
    suspend fun profile(): BlendProfile {
        if (!::repository.isInitialized) {
            return BlendProfile("You", BlendTaste.newPeerId())
        }
        val summary = runCatching { ListeningStats.summary(ReplayPeriod.ALL_TIME) }.getOrNull()
        val genres = summary?.genres.orEmpty().map { it.title to it.ms }
        var artists = summary?.artists.orEmpty().take(5).map { artist ->
            BlendArtist(
                name = artist.title,
                browseId = artist.browseId,
                artworkUrl = artist.artworkUrl,
            )
        }
        var songs = summary?.songs.orEmpty().take(5).map { ranked ->
            ranked.song.toBlendSong()
        }
        // No play history is not no taste. A device that has just been set up,
        // or one whose listening is too new to have a month bucket yet, still
        // has a library — its saved and downloaded songs are the listening it
        // would have shown. Without this the first Blend with such a phone
        // read as 0% even when both people share most of their top artists.
        if (artists.isEmpty() && songs.isEmpty()) {
            val library = librarySongs()
            songs = library.take(5).map { it.toBlendSong() }
            artists = library
                .mapNotNull { it.artist.takeIf(String::isNotBlank) }
                .groupingBy { it.trim() }
                .eachCount()
                .entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
                .take(5)
                .map { entry ->
                    BlendArtist(
                        name = entry.key,
                        artworkUrl = library.firstNotNullOfOrNull { song ->
                            song.thumbnailUrl?.takeIf { song.artist.equals(entry.key, ignoreCase = true) }
                        },
                    )
                }
        }
        return repository.localProfile(genres, artists, songs)
    }

    /**
     * The songs already on this device: local/importer playlists first, then the
     * download folder. Best-effort — a store that is not initialised or a device
     * without storage permission simply contributes nothing.
     */
    private suspend fun librarySongs(): List<Song> {
        val fromPlaylists = runCatching {
            LocalPlaylistStore.playlists.value.flatMap { it.songs }
        }.getOrDefault(emptyList())
        val fromDownloads = runCatching {
            if (this::appContext.isInitialized) Downloads.getDownloadedSongs(appContext) else emptyList()
        }.getOrDefault(emptyList())
        return (fromPlaylists + fromDownloads)
            .filter { it.videoId.isNotBlank() }
            .distinctBy { it.videoId }
    }

    private fun Song.toBlendSong() = BlendSong(
        videoId = videoId,
        title = title,
        artist = artist,
        artworkUrl = thumbnailUrl,
        durationText = durationText,
    )

    private const val KEY = "blend_vault"
}
