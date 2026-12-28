package com.music.bitchord.data

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.innertube.MusicVideoMatch
import com.music.bitchord.data.model.Song
import org.json.JSONObject

/** A listener's chosen music video for one song, and the video they started from. */
data class ChosenMusicVideo(
    val chosenVideoId: String,
    val defaultVideoId: String,
)

/**
 * Remembers which upload plays for a song when the listener chose a different
 * music video. The default stays beside the choice so "Default video" can
 * always return to it.
 */
object ChosenMusicVideoStore {
    private const val PREF_NAME = "bitchord_chosen_music_videos"
    private const val KEY_ENTRIES = "entries_json"

    private lateinit var prefs: SharedPreferences
    private val entries = LinkedHashMap<String, ChosenMusicVideo>()

    fun init(context: Context) {
        if (this::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        load()
    }

    /** A key stable across the audio track and the different video uploads of the same song. */
    fun keyFor(song: Song): String {
        val title = MusicVideoMatch.norm(
            song.title.substringBefore(" | ").substringBefore(" // ")
                .lowercase().replace(VIDEO_LABEL_WORDS, " "),
        )
        val artist = MusicVideoMatch.norm(song.artist)
        return if (title.isBlank() && artist.isBlank()) song.videoId else "$title|$artist"
    }

    fun chosenFor(song: Song): ChosenMusicVideo? = synchronized(this) {
        entries[keyFor(song)]
    }

    fun remember(song: Song, chosenVideoId: String, defaultVideoId: String) {
        if (chosenVideoId.isBlank() || defaultVideoId.isBlank()) return
        synchronized(this) {
            entries[keyFor(song)] = ChosenMusicVideo(chosenVideoId, defaultVideoId)
            persistLocked()
        }
    }

    fun clear(song: Song) {
        synchronized(this) {
            if (entries.remove(keyFor(song)) != null) persistLocked()
        }
    }

    private fun load() {
        val body = prefs.getString(KEY_ENTRIES, null) ?: return
        runCatching {
            val json = JSONObject(body)
            json.keys().forEach { key ->
                val item = json.optJSONObject(key) ?: return@forEach
                val chosen = item.optString("chosen").takeIf { it.isNotBlank() } ?: return@forEach
                val default = item.optString("default").takeIf { it.isNotBlank() } ?: chosen
                entries[key] = ChosenMusicVideo(chosen, default)
            }
        }
    }

    private fun persistLocked() {
        runCatching {
            val json = JSONObject()
            entries.forEach { (key, value) ->
                json.put(
                    key,
                    JSONObject()
                        .put("chosen", value.chosenVideoId)
                        .put("default", value.defaultVideoId),
                )
            }
            prefs.edit().putString(KEY_ENTRIES, json.toString()).apply()
        }
    }

    private val VIDEO_LABEL_WORDS = Regex(
        "(?<![\\p{L}\\p{N}])(official|music|video|videoclip|clip|hd|4k|hq|remastered|remaster|visualizer|mv|m/v)(?![\\p{L}\\p{N}])",
    )
}
