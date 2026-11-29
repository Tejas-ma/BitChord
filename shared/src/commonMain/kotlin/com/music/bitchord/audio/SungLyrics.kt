package com.music.bitchord.audio

/**
 * What a sung transcript is worth as a search.
 *
 * Speech recognisers transcribe a sung line as a mix of the words that were
 * sung and the sounds used to carry the tune — "la la la", "ooh", "mm" — and
 * searching for those finds nothing. This keeps the words that carry meaning
 * and drops the ones that only carried pitch, so the lyric stage searches for
 * something a catalogue can actually match.
 *
 * It is deliberately platform-neutral: Android's in-app recogniser and any
 * desktop backend's transcript go through exactly the same normalisation, so a
 * sung line ranks the same on every OS.
 */
object SungLyrics {

    /** Fewer words than this is a hum with one syllable, not a lyric to search. */
    const val MIN_WORDS: Int = 2

    /** More words than this makes a query no catalogue handles well. */
    const val MAX_WORDS: Int = 12

    /**
     * Non-lexical syllables that recognisers emit for a hummed melody. Kept to
     * sounds with no meaning of their own: words a lyric is actually made of
     * ("hey", "yeah", "I") stay, because dropping them turns a phrase into a
     * worse query than keeping one filler would.
     */
    private val FILLERS = setOf(
        "la", "lah", "na", "nah", "da", "dah", "doo", "dum", "ba", "pa", "ra",
        "oh", "ooh", "oooh", "ah", "aah", "eh", "er", "mm", "mmm", "mhm", "hmm",
        "hm", "uh", "um", "uhh",
    )

    /**
     * [transcript] with its filler syllables and punctuation removed, its
     * spacing normalised, and no change to the words' own case.
     */
    fun normalize(transcript: String): String =
        words(transcript)
            .filterNot(::isFiller)
            .joinToString(" ")

    /**
     * The phrase to search for, or null when the transcript held nothing worth
     * searching.
     *
     * The words are kept in the order they were sung — a lyric search is a
     * phrase search — and only the first [MAX_WORDS] are kept, because the
     * recogniser tends to add a trailing "la la" to whatever it could not hear.
     */
    fun searchPhrase(transcript: String): String? {
        val kept = words(transcript).filterNot(::isFiller)
        if (kept.size < MIN_WORDS) return null
        return kept.take(MAX_WORDS).joinToString(" ")
    }

    /**
     * [text] split into words, keeping letters, digits and the apostrophe that
     * holds a contraction together. Apostrophes are kept because "don't" is a
     * better query than "don t".
     */
    fun words(text: String): List<String> {
        val out = ArrayList<String>()
        val token = StringBuilder()
        for (character in text) {
            val holds = character.isLetterOrDigit() || character == '\'' || character == '\u2019'
            if (holds) {
                token.append(character)
            } else if (token.isNotEmpty()) {
                out.add(token.toString())
                token.clear()
            }
        }
        if (token.isNotEmpty()) out.add(token.toString())
        return out
    }

    /** Whether [word] is one of the sounds a tune is carried on rather than a lyric. */
    fun isFiller(word: String): Boolean {
        val trimmed = word.trim('\'', '\u2019').lowercase()
        if (trimmed.isEmpty()) return true
        if (trimmed in FILLERS) return true
        // A held syllable comes back as "laaa" or "mmmm", so a word drawn out
        // to one repeated letter is a filler — but a single letter is not:
        // "I" is a lyric, and dropping it loses half of "I will always love
        // you". Collapsing the repeats also catches "laaah" for free.
        val drawnOut = trimmed.length >= 2 && trimmed.all { it == trimmed.first() }
        return drawnOut || collapsesToFiller(trimmed)
    }

    /** "laaah" -> "la", "mmmm" -> "mm": a filler whose letters were drawn out. */
    private fun collapsesToFiller(word: String): Boolean {
        val collapsed = StringBuilder()
        for (character in word) {
            if (collapsed.isEmpty() || collapsed.last() != character) collapsed.append(character)
        }
        return collapsed.toString() in FILLERS
    }
}
