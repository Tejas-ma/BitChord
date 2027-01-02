package com.music.bitchord.data.lyrics

import java.util.Locale

/**
 * Helps the weak-match fallback line up the first sung lyric with the first
 * sustained vocal in the audio.
 *
 * Lyric files routinely open with a credit line, a translation note or a
 * bracketed cue before the first sung line. Those must not decide the shift:
 * only a real sung line may move, and moving it moves the whole timeline by
 * the same amount so the spacing between lines is kept.
 */
object LyricStartAlignment {

    private val CREDIT_PATTERNS = listOf(
        Regex("""^\s*(lyrics?|words?)\s*(by|:).*$""", RegexOption.IGNORE_CASE),
        Regex("""^\s*(written|composed|produced|arranged|mixed|mastered|engineered)\s+by\b.*$""", RegexOption.IGNORE_CASE),
        Regex("""^\s*(composer|lyricist|producer|arranger|mixing|mastering|engineer)\s*:.*$""", RegexOption.IGNORE_CASE),
        Regex("""^\s*(copyright|publisher|published by|administered by)\b.*$""", RegexOption.IGNORE_CASE),
        Regex("""^\s*[©℗].*$"""),
    )

    private val NON_SUNG_WORDS = setOf(
        "music", "instrumental", "interlude", "intro", "outro", "spoken", "speech",
        "applause", "silence", "no lyrics", "credits",
    )

    /** True for a line with real sung words, not a gap, credit or cue. */
    fun isRealLyricLine(line: LyricLine): Boolean {
        if (line.isGap) return false
        val text = line.text.trim()
        if (text.isEmpty()) return false
        if (!text.any { it.isLetterOrDigit() }) return false
        if (CREDIT_PATTERNS.any { it.matches(text) }) return false
        val bracketed = text.startsWith("[") && text.endsWith("]") ||
            text.startsWith("(") && text.endsWith(")")
        if (bracketed) {
            val inner = text.substring(1, text.length - 1)
                .trim()
                .substringBefore(':')
                .trim()
                .lowercase(Locale.ROOT)
            if (inner in NON_SUNG_WORDS || NON_SUNG_WORDS.any { inner.startsWith(it + " ") }) return false
        }
        return true
    }

    /** The first real sung line, skipping gaps, credits and spoken cues. */
    fun firstRealLyricLine(lines: List<LyricLine>): LyricLine? =
        lines.firstOrNull(::isRealLyricLine)

    /**
     * Moves the whole lyric timeline so the first real sung line lands on
     * [vocalStartMs]. Returns [lines] unchanged when there is no real line or
     * the shift is under half a second (a detector jitter, not a miss).
     */
    fun alignFirstLineToVocalStart(lines: List<LyricLine>, vocalStartMs: Long?): List<LyricLine> {
        if (vocalStartMs == null || vocalStartMs < 0L) return lines
        val first = firstRealLyricLine(lines) ?: return lines
        val delta = vocalStartMs - first.timeMs
        if (delta > -500L && delta < 500L) return lines
        return lines.map { line ->
            // Only real sung lines move; credits, cues and gaps stay where
            // they are so they never leak into the aligned lyric timeline.
            if (!isRealLyricLine(line)) return@map line
            line.copy(
                timeMs = (line.timeMs + delta).coerceAtLeast(0L),
                sungUntilMs = line.sungUntilMs?.let { (it + delta).coerceAtLeast(0L) },
                words = line.words.map { word ->
                    word.copy(
                        startMs = (word.startMs + delta).coerceAtLeast(0L),
                        endMs = (word.endMs + delta).coerceAtLeast(0L),
                        syllables = word.syllables.map { syllable ->
                            syllable.copy(
                                startMs = (syllable.startMs + delta).coerceAtLeast(0L),
                                endMs = (syllable.endMs + delta).coerceAtLeast(0L),
                            )
                        },
                    )
                },
            )
        }
    }
}
