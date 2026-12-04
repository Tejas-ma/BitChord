package com.music.bitchord.data

/**
 * An optional way of showing the app's text, chosen from the language picker.
 *
 * [NORMAL] is everything the app normally does. [MORSE] and [BINARY] are
 * display modes, not locales: they have no Android resource qualifier and no
 * catalogue, so they are resolved from the English/base text at the point a
 * string is read. Keeping them out of the locale machinery is what stops
 * `values-b+morse` from ever tripping AAPT2.
 */
enum class DisplayMode(val tag: String) {
    NORMAL(""),
    MORSE("morse"),
    BINARY("binary"),
    ;

    companion object {
        fun of(tag: String?): DisplayMode {
            val wanted = tag?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.tag.isNotEmpty() && it.tag == wanted } ?: NORMAL
        }
    }
}

/**
 * Turns resolved UI text into International Morse Code or 8-bit binary.
 *
 * Two rules keep the result usable in a small control rather than a wall of
 * glyphs:
 *
 *  - Format specifiers (`%s`, `%1$s`, `%2$d`) and digits are passed through
 *    untouched, so a formatted sentence or a timer still reads.
 *  - Output is capped at [MAX_LENGTH]; a longer description is truncated on a
 *    word boundary with an ellipsis, which is what keeps a helper paragraph
 *    from exploding a settings row.
 *
 * Word gaps in Morse are a single `/`; letters are separated by one space. In
 * binary each letter is one 8-bit group, spaced so bytes stay distinguishable.
 */
object DisplayEncoding {

    /** Longest encoded string handed to a control before it is trimmed. */
    const val MAX_LENGTH = 64

    private val SPEC = Regex("""%(?:\d+\$)?[sd]""")

    fun encode(text: String, mode: DisplayMode): String = when (mode) {
        DisplayMode.NORMAL -> text
        DisplayMode.MORSE -> morse(text)
        DisplayMode.BINARY -> binary(text)
    }

    /** Encode everything except format specifiers and digits. */
    private fun encodePreserving(text: String, transform: (String) -> String): String {
        val out = StringBuilder()
        var last = 0
        for (match in SPEC.findAll(text)) {
            out.append(transform(text.substring(last, match.range.first)))
            out.append(match.value)
            last = match.range.last + 1
        }
        out.append(transform(text.substring(last)))
        return compact(out.toString())
    }

    fun morse(text: String): String = encodePreserving(text) { segment ->
        segment.split('\n').joinToString("\n") { line ->
            line.trim().split(Regex("\\s+")).joinToString(" / ") { word ->
                word.map { morseGlyph(it) }.joinToString(" ")
            }
        }
    }

    fun binary(text: String): String = encodePreserving(text) { segment ->
        segment.split('\n').joinToString("\n") { line ->
            line.trim().split(Regex("\\s+")).joinToString(" / ") { word ->
                word.map { binaryGlyph(it) }.joinToString(" ")
            }
        }
    }

    private fun morseGlyph(ch: Char): String {
        if (ch.isLetter()) {
            return MORSE[ch.lowercaseChar()] ?: ch.toString()
        }
        // Digits and punctuation already read; leave them alone so a timer or
        // a version number does not turn into a smear of dots.
        return ch.toString()
    }

    private fun binaryGlyph(ch: Char): String {
        if (ch.isLetter()) {
            return ch.code.toString(2).padStart(8, '0')
        }
        return ch.toString()
    }

    private fun compact(text: String): String {
        if (text.length <= MAX_LENGTH) return text
        val window = text.substring(0, MAX_LENGTH)
        val cut = window.lastIndexOfAny(charArrayOf(' ', '/'))
        val end = if (cut > 8) cut else MAX_LENGTH
        return text.substring(0, end).trimEnd() + " …"
    }

    private val MORSE: Map<Char, String> = mapOf(
        'a' to "·-", 'b' to "-···", 'c' to "-·-·", 'd' to "-··", 'e' to "·",
        'f' to "··-·", 'g' to "--·", 'h' to "····", 'i' to "··", 'j' to "·---",
        'k' to "-·-", 'l' to "·-··", 'm' to "--", 'n' to "-·", 'o' to "---",
        'p' to "·--·", 'q' to "--·-", 'r' to "·-·", 's' to "···", 't' to "-",
        'u' to "··-", 'v' to "···-", 'w' to "·--", 'x' to "-··-", 'y' to "-·--",
        'z' to "--··",
    )
}
