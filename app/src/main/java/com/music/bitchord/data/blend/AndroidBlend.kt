package com.music.bitchord.data.blend

import android.content.Context
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod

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

    /** Called once, from [com.music.bitchord.BitChordApplication]. */
    fun install(context: Context) {
        if (::repository.isInitialized) return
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
        val artists = summary?.artists.orEmpty().take(5).map { artist ->
            BlendArtist(
                name = artist.title,
                browseId = artist.browseId,
                artworkUrl = artist.artworkUrl,
            )
        }
        val songs = summary?.songs.orEmpty().take(5).map { ranked ->
            val song = ranked.song
            BlendSong(
                videoId = song.videoId,
                title = song.title,
                artist = song.artist,
                artworkUrl = song.thumbnailUrl,
                durationText = song.durationText,
            )
        }
        return repository.localProfile(genres, artists, songs)
    }

    private const val KEY = "blend_vault"
}
