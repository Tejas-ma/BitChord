package com.music.bitchord.download

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Metadata for a file found in Music/BitChord while reconciling downloads. */
internal data class DetectedDownloadFile(
    val uri: String,
    val videoId: String?,
    val title: String,
    val artist: String,
    val durationText: String?,
    val albumName: String? = null,
    val dateAddedSeconds: Long? = null,
)

internal data class DownloadCandidate(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long?,
)

/**
 * Matches a file found on disk to a known download record.
 *
 * The embedded video id is authoritative when present. Otherwise the title,
 * artist and duration must all agree, with duration within three seconds.
 * Remixes and live versions keep their extra words in the normalised title,
 * so they do not collapse into the studio recording.
 */
internal object DownloadMatcher {

    private val COMBINING = Regex("\\p{M}+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

    fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD)
        .replace(COMBINING, "")
        .lowercase(Locale.ROOT)
        .replace(NON_WORD, " ")
        .trim()

    /** Parses `m:ss`, `h:mm:ss`, or a plain number of milliseconds. */
    fun parseDurationMs(text: String?): Long? {
        val value = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!value.contains(':')) return value.toLongOrNull()?.takeIf { it > 0L }
        val parts = value.split(':')
        if (parts.size !in 2..3) return null
        val numbers = parts.map { it.trim().toLongOrNull() ?: return null }
        if (numbers.any { it < 0L }) return null
        val seconds = when (numbers.size) {
            2 -> numbers[0] * 60L + numbers[1]
            else -> numbers[0] * 3600L + numbers[1] * 60L + numbers[2]
        }
        return seconds.takeIf { it > 0L }?.times(1_000L)
    }

    fun sameRecording(fileTitle: String, fileArtist: String, fileDurationMs: Long?, candidate: DownloadCandidate): Boolean {
        val title = normalize(fileTitle)
        val artist = normalize(fileArtist)
        if (title.isEmpty() || artist.isEmpty()) return false
        if (title != normalize(candidate.title) || artist != normalize(candidate.artist)) return false
        val fileDuration = fileDurationMs?.takeIf { it > 0L } ?: return false
        val candidateDuration = candidate.durationMs?.takeIf { it > 0L } ?: return false
        if (abs(fileDuration - candidateDuration) > 3_000L) return false
        // A version marker in either title must agree with the other title.
        // Normalising keeps the words, so this check only guards against a
        // future normaliser that starts dropping brackets.
        val fileVersion = versionTokens(title)
        val candidateVersion = versionTokens(normalize(candidate.title))
        return fileVersion == candidateVersion
    }

    private val VERSION_WORDS = setOf(
        "live", "remix", "remixed", "mix", "acoustic", "instrumental", "karaoke",
        "demo", "cover", "edit", "extended", "version", "slowed", "reverb", "sped",
    )

    private fun versionTokens(normalized: String): Set<String> =
        normalized.split(' ').filterTo(HashSet()) { it in VERSION_WORDS }

    fun match(file: DetectedDownloadFile, candidates: List<DownloadCandidate>): DownloadCandidate? {
        val embedded = file.videoId?.trim()?.takeIf { it.isNotEmpty() }
        if (embedded != null) return candidates.firstOrNull { it.videoId == embedded }
        val duration = parseDurationMs(file.durationText)
        return candidates.firstOrNull { sameRecording(file.title, file.artist, duration, it) }
    }
}
