package com.music.bitchord.playback.engine

import android.content.Context
import com.music.bitchord.playback.autoeq.AutoEqIndexEntry
import com.music.bitchord.playback.autoeq.AutoEqMatcher
import com.music.bitchord.playback.autoeq.AutoEqMatchResult
import com.music.bitchord.playback.autoeq.AutoEqParser
import com.music.bitchord.playback.autoeq.AutoEqProfile
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.Reader
import java.util.zip.GZIPInputStream

/** A short profile row for listDeviceProfiles(). */
data class AutoEqProfileSummary(
    val id: String,
    val name: String,
    val source: String,
    val bandCount: Int,
)

/**
 * Loaded AutoEQ catalog: index entries for fuzzy matching and parsed profiles
 * keyed by id. Loading and parsing are blocking and must run on Dispatchers.IO.
 */
class AutoEqCatalog(
    val entries: List<AutoEqIndexEntry>,
    private val profiles: Map<String, AutoEqProfile>,
) {
    fun match(deviceName: String, maxAlternatives: Int = 5): AutoEqMatchResult =
        AutoEqMatcher.match(deviceName, entries, maxAlternatives)

    fun profile(id: String): AutoEqProfile? = profiles[id]

    fun summaries(): List<AutoEqProfileSummary> = entries.mapNotNull { entry ->
        val profile = profiles[entry.id] ?: return@mapNotNull null
        AutoEqProfileSummary(entry.id, entry.name, entry.source, profile.filters.size)
    }

    companion object {
        const val ASSET_PATH = "autoeq/autoeq_profiles.txt.gz"
        const val MAX_ASSET_BYTES = 6 * 1024 * 1024

        fun load(context: Context): AutoEqCatalog {
            val stream = GZIPInputStream(context.assets.open(ASSET_PATH))
            stream.use { input ->
                return InputStreamReader(input, Charsets.UTF_8).use { reader ->
                    parseBundle(reader)
                }
            }
        }

        /**
         * Reads the bundled text format:
         * `#!PROFILE<TAB>id<TAB>name<TAB>source` starts a profile; the
         * following lines up to the next header are its Equalizer APO text.
         */
        fun parseBundle(reader: Reader): AutoEqCatalog {
            val entries = ArrayList<AutoEqIndexEntry>()
            val profiles = LinkedHashMap<String, AutoEqProfile>()
            val buffered = if (reader is BufferedReader) reader else BufferedReader(reader)
            var id: String? = null
            var name = ""
            var source = ""
            val text = StringBuilder()
            var line: String? = buffered.readLine()
            while (line != null) {
                if (line.startsWith(HEADER)) {
                    flushProfile(id, name, source, text, entries, profiles)
                    val parts = line.split('\t')
                    id = parts.getOrElse(1) { "" }
                    name = parts.getOrElse(2) { "" }
                    source = parts.getOrElse(3) { "" }
                    text.setLength(0)
                } else if (id != null) {
                    text.append(line).append('\n')
                }
                line = buffered.readLine()
            }
            flushProfile(id, name, source, text, entries, profiles)
            return AutoEqCatalog(entries, profiles)
        }

        private fun flushProfile(
            id: String?,
            name: String,
            source: String,
            text: StringBuilder,
            entries: MutableList<AutoEqIndexEntry>,
            profiles: MutableMap<String, AutoEqProfile>,
        ) {
            if (id.isNullOrEmpty()) return
            val profile = AutoEqParser.parseProfile(id, name, source, text.toString())
            entries.add(AutoEqIndexEntry(id, name, source))
            profiles[id] = profile
        }

        private const val HEADER = "#!PROFILE\t"
    }
}
