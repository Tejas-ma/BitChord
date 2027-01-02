package com.music.bitchord.data.podcast

/** Turns common publisher transcript formats into plain text. */
object PodcastTranscript {
    fun parse(body: String, type: String?): String {
        val raw = body.trim()
        if (raw.isEmpty()) return ""
        val lowerType = type.orEmpty().lowercase()
        return when {
            lowerType.contains("json") || raw.startsWith("{") || raw.startsWith("[") -> parseJson(raw)
            raw.startsWith("WEBVTT") || lowerType.contains("vtt") -> stripCues(raw)
            lowerType.contains("srt") || Regex("\\d{2}:\\d{2}:\\d{2}[,.]\\d{3}\\s*-->").containsMatchIn(raw) -> stripCues(raw)
            else -> clean(raw)
        }
    }

    private fun parseJson(raw: String): String {
        return Regex("\"(?:text|caption|content)\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            .findAll(raw)
            .map { it.groupValues[1].replace("\\n", " ").replace("\\\"", "\"").replace("\\/", "/") }
            .joinToString(" ")
            .let(::clean)
    }

    private fun stripCues(raw: String): String = raw.lineSequence()
        .filterNot { line ->
            line.contains("-->") ||
                line.trim().matches(Regex("\\d+")) ||
                line.startsWith("WEBVTT") ||
                line.startsWith("NOTE ") ||
                line.startsWith("Kind:") ||
                line.startsWith("Language:")
        }
        .joinToString(" ")
        .let(::clean)

    private fun clean(value: String): String = value
        .replace(Regex("<[^>]+>"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}
