package com.music.bitchord.data.innertube

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.TrackMatcher
import kotlin.math.abs

/*
 * Adapted from Prism's MusicVideoMatch.kt (https://github.com/Yigder/Prism,
 * GPL-3.0). Kept here so "Choose another video" ranks official uploads first
 * with the same rules.
 */

/**
 * Picks a song's music video from a video search, when YouTube doesn't link one itself.
 *
 * - Posted by the artist (their channel, or its VEVO / "Official" one), the same length give or take [LOOSE_S], and not
 *   another take on the song (a cover, a live set, a lyric video…) unless the song itself is one: the usual case.
 * - Posted by someone else, it has to be the very recording: within [TIGHT_S] of the song's length, naming the artist
 *   in its title, and from the same source as the song when the song names one in brackets.
 * - Lyric videos, karaoke, reactions, lessons, remixes, slowed/sped-up edits and fan uploads never count.
 */
object MusicVideoMatch {
    fun pick(song: Song, videos: List<Song>): String? {
        val title = norm(song.title)
        val artistNames = artistsOf(song).map(::norm).filter { it.isNotBlank() }
        if (title.isBlank() || artistNames.isEmpty()) return null
        val songWords = song.title.lowercase()
        // The source the song names in its brackets ("SiriusXM Session" → "siriusxm"), without the generic words.
        val source = Regex("\\((.*?)\\)|\\[(.*?)]").findAll(songWords)
            .flatMap { m -> m.value.split(Regex("[^\\p{L}\\p{N}]+")) }
            .filter { it.length > 2 && it !in GENERIC }.toSet()

        fun lengthWithin(v: Song, s: Int) = durationSec(song) == 0 || durationSec(v) == 0 ||
            abs(durationSec(v) - durationSec(song)) <= s
        fun has(words: List<Regex>, text: String) = words.any { it.containsMatchIn(text) && !it.containsMatchIn(songWords) }

        // The channel counts too ("Rebassed by Justin" posts nothing but bass-boosted copies), unless it's the artist's
        // own (The Piano Guys).
        fun ownChannel(v: Song) = artistsOf(v).any { a ->
            officialChannel(norm(a)).let { ch -> ch.isNotBlank() && ch in artistNames }
        }
        // The video is of this song: once the artists' names, the channel's and tags like "(Official Video)" are taken
        // out, what's left of its title is exactly the song's ("House of Memories" isn't "Memories").
        val candidates = videos.filter { v ->
            sameTitle(song, v) && !has(NEVER, v.title.lowercase()) &&
                (ownChannel(v) || !has(NEVER, artistsOf(v).joinToString(" ") { it.lowercase() }))
        }
        // The artist's own upload first: their channel (by id, else by name, VEVO and "Official" ones too), or their
        // record label's.
        val artistIds = idsOf(song)
        candidates.firstOrNull { v ->
            val byArtist = idsOf(v).any { it in artistIds } || ownChannel(v) || byLabel(v, artistNames)
            byArtist && lengthWithin(v, LOOSE_S) && !has(OTHER_TAKE, v.title.lowercase())
        }?.let { return it.videoId }
        // A studio song takes nobody else's upload: re-uploads, translations and fan lyric videos look just like the
        // song. Better no video than someone else's.
        if (source.isEmpty()) return null
        // A song from a named session or show ("Linger (SiriusXM Session)"): that very recording, posted by whoever made it.
        return candidates.firstOrNull { v ->
            val words = v.title.lowercase()
            val where = words + " " + artistsOf(v).joinToString(" ") { it.lowercase() }
            val namesArtist = artistNames.any { norm(words).contains(it) }
            lengthWithin(v, TIGHT_S) && durationSec(song) > 0 && durationSec(v) > 0 && namesArtist &&
                source.any { where.contains(it) }
        }?.videoId
    }

    /** True when a single candidate is the official upload for [song] by [pick]'s rules. */
    fun isOfficial(song: Song, video: Song): Boolean =
        sameTitle(song, video) && !otherTake(video.title) && pick(song, listOf(video)) == video.videoId

    /**
     * Posted by the artist's record label, naming the artist: a label we know, or a channel that calls itself one
     * ("… Records", "… Recordings", "… Music Group") whose title also says it's official.
     */
    private fun byLabel(v: Song, artists: List<String>): Boolean {
        if (artists.none { norm(v.title).contains(it) }) return false
        return artistsOf(v).any { a ->
            val n = norm(a)
            n in LABELS || (LABEL_WORDS.containsMatchIn(a.lowercase()) &&
                Regex("(?<![\\p{L}])official(?![\\p{L}])").containsMatchIn(v.title.lowercase()))
        }
    }

    private val LABEL_WORDS = Regex("(?<![\\p{L}])(records|recordings|music group|entertainment|label)(?![\\p{L}])")

    /**
     * Whether video [v]'s title is [song]'s title: brackets, "| …" tails, "ft./feat." credits, the words of a video
     * label ("Official Music Video") and the names of the song's artists and the video's channel all taken out.
     */
    fun sameTitle(song: Song, v: Song): Boolean {
        val wants = titleForms(song.title).map { core(it, emptyList()) }.filter { it.isNotBlank() }.toSet()
        if (wants.isEmpty()) return false
        val names = (artistNames(song) + artistNames(v)).map(::norm).filter { it.length >= 2 }
            .flatMap { listOf(it, officialChannel(it)) }.distinct().sortedByDescending { it.length }
        // A Japanese video often names its song in 【】 ("【ゲシュタルト後悔】MV CARAMEL CANDiD"), which the
        // brackets' rule took away whole: that title is also read with those brackets' words kept.
        val gots = listOf(v.title, v.title.replace('【', ' ').replace('】', ' ')).distinct().map { core(it, names) }
        return gots.any { it.isNotBlank() && it in wants }
    }

    /**
     * The ways [title] may be written on a video. YouTube Music gives a song in another script with its Latin
     * reading after a dash ("ハジメノウタ - Hajimeno Uta"), where its music video is titled in one of the two: each
     * half counts, besides the whole. Only when the first half has a letter outside Latin and the second half has
     * none, so "Bohemian Rhapsody - Remastered 2011" stays as it is.
     */
    private fun titleForms(title: String): List<String> {
        val dash = title.indexOf(" - ")
        if (dash <= 0) return listOf(title)
        val native = title.substring(0, dash).trim()
        val reading = title.substring(dash + 3).trim()
        fun latin(c: Char) = !c.isLetter() || Character.UnicodeScript.of(c.code) == Character.UnicodeScript.LATIN
        if (native.all(::latin) || !reading.all(::latin) || reading.none { it.isLetter() }) return listOf(title)
        // A version after the dash ("夏霞 - Live", "曲 - Instrumental") is no reading: another upload titled just that
        // word would match.
        if ((OTHER_TAKE + NEVER).any { it.containsMatchIn(reading.lowercase()) }) return listOf(title)
        return listOf(title, native, reading)
    }

    private fun core(title: String, names: List<String>): String {
        var t = title.lowercase()
            .replace(Regex("\\(.*?\\)|\\[.*?]|【.*?】"), " ")
            .substringBefore(" | ").substringBefore(" // ")
            .replace(Regex("\\s(ft\\.?|feat\\.?|featuring)\\s.*$"), " ")
            .replace(
                Regex("(?<![\\p{L}])(official|music|video|videoclip|clip|hd|4k|hq|remastered|remaster|visualizer|mv|m/v)(?![\\p{L}])"),
                " ",
            )
        t = norm(t)
        // The artist's name wherever it is ("Queen - Bohemian Rhapsody", "Bohemian Rhapsody - Queen"), longest first.
        for (n in names) if (t != n) t = t.replace(n, "")
        return t
    }

    fun norm(s: String) = s.lowercase().replace(Regex("\\(.*?\\)|\\[.*?]"), "").replace(Regex("[^\\p{L}\\p{N}]"), "")

    /** "NirvanaVEVO", "Charly García Oficial", "Official Billie Eilish" → the artist's own name, normalized. */
    fun officialChannel(name: String): String {
        var n = name
        for (s in listOf("vevo", "official", "oficial", "officiel", "offiziell", "ufficiale", "music", "tv", "channel")) {
            n = n.removeSuffix(s)
        }
        return n.removePrefix("official").ifBlank { name }
    }

    private fun words(vararg w: String) = w.map {
        Regex("(?<![\\p{L}\\p{N}])${Regex.escape(it)}(?![\\p{L}\\p{N}])")
    }

    /** Never the song's video, whoever posted it. */
    private val NEVER = words(
        "lyric", "lyrics", "letra", "letras", "paroles", "testo", "traducida", "traducción", "sub español", "subtitulad",
        "перевод", "текст", "karaoke", "instrumental", "reaction", "tutorial", "lesson", "guitar", "piano", "drum", "bass",
        "slowed", "sped up", "nightcore", "8d", "fan made", "fanmade", "remix", "highlights", "edit audio", "official audio",
        "audio oficial", "audio only", "rebassed", "bass boosted", "bassboosted", "boosted", "reverb", "daycore", "speed up",
        "1 hour", "10 hours", "loop", "mashup", "parody", "ai cover",
    ) + listOf(
        // A frequency in the title ("(25-70Hz)", "432hz") marks a re-tuned or bass-boosted copy.
        Regex("(?<![\\p{L}])\\d+\\s?hz(?![\\p{L}])"),
    )

    /** Whether [title] says it's another take (live, acoustic, a cover, a session) rather than the record. */
    fun otherTake(title: String): Boolean = title.lowercase().let { t -> OTHER_TAKE.any { it.containsMatchIn(t) } }

    /** Another take on the song: fine when the song is that take itself. */
    private val OTHER_TAKE = words("cover", "acoustic", "acústic", "unplugged", "live", "en vivo", "ao vivo", "concert", "session")

    /** Bracket words that don't name a source. */
    private val GENERIC = setOf(
        "feat", "with", "from", "the", "and", "version", "session", "sessions", "live", "remaster", "remastered", "edit",
        "radio", "mix", "original", "deluxe", "explicit", "clean", "cover", "acoustic", "mono", "stereo", "single",
    )

    /** Record labels that post their artists' official videos (normalized channel names). */
    private val LABELS = setOf(
        "fueledbyramen", "atlanticrecords", "warnerrecords", "warnermusic", "elektrarecords", "roadrunnerrecords", "interscope",
        "interscoperecords", "republicrecords", "islandrecords", "defjam", "defjamrecordings", "capitolrecords", "columbiarecords",
        "epicrecords", "rcarecords", "sonymusic", "sonymusicentertainment", "universalmusicgroup", "emimusic", "parlophone",
        "parlophonerecords", "epitaphrecords", "hopelessrecords", "riserecords", "sumerianrecords", "nuclearblastrecords",
        "spinninrecords", "monstercat", "ultramusic", "armadamusic", "xlrecordings", "subpop", "dominorecordco", "4ad",
        "matadorrecords", "bigmachinerecords", "rhinorecords", "motownrecords", "topdawgent", "xorecords", "glassnoterecords",
    )

    private const val LOOSE_S = 150
    private const val TIGHT_S = 4

    private fun durationSec(song: Song): Int = TrackMatcher.secondsOf(song.durationText) ?: 0

    private fun artistNames(song: Song): List<String> =
        song.artists.map { it.name }.ifEmpty { listOf(song.artist) }.filter { it.isNotBlank() }

    private fun artistsOf(song: Song): List<String> = artistNames(song)

    private fun idsOf(song: Song): Set<String> =
        (listOfNotNull(song.artistId) + song.artists.mapNotNull { it.browseId }).filter { it.isNotBlank() }.toSet()
}
