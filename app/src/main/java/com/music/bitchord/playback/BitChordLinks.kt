package com.music.bitchord.playback

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/**
 * Public BitChord song links.
 *
 * A link is `https://tejas-ma.github.io/t/?song=<slug>&v=<videoId>`, where
 * `song` is the readable slug of the title and `v` is the YouTube video id.
 * The custom-scheme form `bitchord://track/<videoId>` is accepted as well.
 */
object BitChordLinks {

    const val HOST = "tejas-ma.github.io"
    const val PATH_PREFIX = "/t/"

    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** Builds a shareable link from a song's video id and title. */
    fun build(videoId: String, title: String): String {
        val slug = slug(title)
        val base = "https://$HOST/t/?v=$videoId"
        return if (slug.isEmpty()) base else "https://$HOST/t/?song=$slug&v=$videoId"
    }

    /**
     * Turns a title into a URL-safe slug: lowercase, spaces to hyphens,
     * punctuation removed, letters and vowel marks (Hindi and other scripts)
     * kept, at most 60 characters, then URL-encoded.
     */
    fun slug(title: String): String {
        val lower = title.trim().lowercase(Locale.ROOT)
        val out = StringBuilder()
        var hyphen = false
        for (ch in lower) {
            when {
                ch.isWhitespace() || ch == '-' -> {
                    if (out.isNotEmpty() && !hyphen) {
                        out.append('-')
                        hyphen = true
                    }
                }
                ch.isLetterOrDigit() || isMark(ch) -> {
                    out.append(ch)
                    hyphen = false
                }
                // Punctuation and symbols are dropped.
            }
        }
        val trimmed = out.toString().trim('-').take(60).trimEnd('-')
        if (trimmed.isEmpty()) return ""
        return URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
    }

    /**
     * Reads the video id out of a BitChord link, or null when the link is not
     * valid or has an invalid id.
     */
    fun parse(link: String): String? {
        val uri = try {
            URI(link.trim())
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val videoId = when {
            scheme == "bitchord" && host == "track" -> {
                val path = uri.path.orEmpty().trim('/')
                if (path.isEmpty() || path.contains('/')) return null
                path
            }
            scheme == "https" && host == HOST -> {
                val path = uri.path.orEmpty()
                if (path != "/t" && !path.startsWith(PATH_PREFIX)) return null
                queryParameter(uri.rawQuery, "v")
            }
            else -> return null
        }
        return videoId?.takeIf { VIDEO_ID.matches(it) }
    }

    private fun queryParameter(rawQuery: String?, name: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        for (part in rawQuery.split('&')) {
            val key = part.substringBefore('=')
            if (decode(key) == name) return decode(part.substringAfter('=', ""))
        }
        return null
    }

    private fun decode(value: String): String =
        try {
            URLDecoder.decode(value, "UTF-8")
        } catch (_: Exception) {
            value
        }

    private fun isMark(ch: Char): Boolean =
        when (Character.getType(ch)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            -> true
            else -> false
        }
}
