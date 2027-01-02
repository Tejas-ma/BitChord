package com.music.bitchord.data.podcast

import kotlinx.serialization.Serializable

/** Where a summary's words came from, in the order the app prefers them. */
@Serializable
enum class PodcastSummarySource(val label: String) {
    Saved("Saved summary"),
    PublisherTranscript("Publisher transcript"),
    AudioTranscription("Audio transcription"),
    ShowNotes("Show notes"),
}

@Serializable
data class PodcastSummarySection(
    val heading: String,
    val text: String,
    /** Position in the episode, when the source gave one. Never translated. */
    val timestampMs: Long? = null,
    /** True when this section was added ahead of playback. */
    val ready: Boolean = true,
)

@Serializable
data class PodcastSummary(
    val overview: String,
    val keyPoints: List<String>,
    val sections: List<PodcastSummarySection> = emptyList(),
    val source: PodcastSummarySource,
    val language: String = "en",
    val partial: Boolean = false,
)

data class PodcastSummaryExport(
    val title: String,
    val show: String,
    val date: String?,
    val artworkUrl: String?,
    val summary: PodcastSummary,
    val source: PodcastSummarySource,
    val episodeLink: String,
    val language: String,
    val partial: Boolean,
)

/** Picks the first available source in the required order. */
object PodcastSummarySources {
    fun select(
        saved: PodcastSummary?,
        publisherTranscript: String?,
        audioTranscript: String?,
        showNotes: String?,
        deviceSlow: Boolean,
    ): PodcastSummarySource? = when {
        saved != null -> PodcastSummarySource.Saved
        !publisherTranscript.isNullOrBlank() -> PodcastSummarySource.PublisherTranscript
        !audioTranscript.isNullOrBlank() -> PodcastSummarySource.AudioTranscription
        deviceSlow && !showNotes.isNullOrBlank() -> PodcastSummarySource.ShowNotes
        else -> null
    }

    /** Source used once all work is done and the device could not transcribe. */
    fun selectFallback(showNotes: String?): PodcastSummarySource? =
        showNotes?.takeIf { it.isNotBlank() }?.let { PodcastSummarySource.ShowNotes }
}

/** Deterministic local sentence picker used when no summarisation model is available. */
object SentencePickerSummarizer {
    private val sentenceEnd = Regex("(?<=[.!?。！？])\\s+|\\n+")

    fun sentences(text: String): List<String> =
        text.replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .split(sentenceEnd)
            .map { it.trim() }
            .filter { it.length >= 20 }

    fun summarize(
        text: String,
        source: PodcastSummarySource,
        maxPoints: Int = 5,
        partial: Boolean = false,
    ): PodcastSummary? {
        val all = sentences(text)
        if (all.isEmpty()) return null
        val overview = all.first().take(240)
        val points = selectPoints(all)
        return PodcastSummary(
            overview = overview,
            keyPoints = points,
            sections = listOf(
                PodcastSummarySection(
                    heading = "Overview",
                    text = overview,
                ),
                PodcastSummarySection(
                    heading = "Key points",
                    text = points.joinToString("\n"),
                ),
            ),
            source = source,
            language = "en",
            partial = partial,
        )
    }

    /** Picks informative sentences across the episode, without repeating one. */
    fun selectPoints(sentences: List<String>, maxPoints: Int = 5): List<String> {
        if (sentences.isEmpty()) return emptyList()
        if (sentences.size <= maxPoints) return sentences.distinct()
        val picked = mutableListOf<String>()
        for (i in 0 until maxPoints) {
            val index = ((i + 0.5) * sentences.size / maxPoints).toInt().coerceIn(0, sentences.lastIndex)
            var chosen = sentences[index]
            var step = 0
            while (chosen in picked && step < sentences.size) {
                step++
                chosen = sentences[(index + step) % sentences.size]
            }
            if (chosen !in picked) picked += chosen
        }
        return picked
    }

    /** Adds ready sections one by one as chunks finish transcription. */
    fun appendSections(
        current: PodcastSummary,
        chunk: String,
        heading: String,
        timestampMs: Long?,
    ): PodcastSummary {
        val fresh = sentences(chunk)
        if (fresh.isEmpty()) return current
        val points = selectPoints(fresh, 3)
        return current.copy(
            keyPoints = (current.keyPoints + points).distinct().take(8),
            sections = current.sections + PodcastSummarySection(
                heading = heading,
                text = points.joinToString("\n"),
                timestampMs = timestampMs,
            ),
        )
    }
}

/** In-memory cache of numbered summaries in each translated language. */
class PodcastSummaryCache {
    private val cache = mutableMapOf<Pair<String, String>, PodcastSummary>()

    fun put(summary: PodcastSummary, language: String) {
        cache[summary.source.name to language] = summary.copy(language = language)
    }

    fun get(source: PodcastSummarySource, language: String): PodcastSummary? =
        cache[source.name to language]

    fun clear() = cache.clear()
}

sealed interface PodcastSummaryTranslationResult {
    data class Available(val summary: PodcastSummary, val onlineProvider: Boolean) : PodcastSummaryTranslationResult
    data class Failed(val original: PodcastSummary, val onlineProvider: Boolean) : PodcastSummaryTranslationResult
}

/** Translation with cache, fallback to English, and provider-privacy flag. */
object PodcastSummaryTranslation {
    suspend fun translate(
        original: PodcastSummary,
        targetLanguage: String,
        cache: PodcastSummaryCache,
        online: Boolean,
        providerOnline: Boolean,
        translateText: suspend (String, String) -> Result<String>,
    ): PodcastSummaryTranslationResult {
        if (targetLanguage.startsWith("en", ignoreCase = true)) {
            return PodcastSummaryTranslationResult.Available(original.copy(language = "en"), providerOnline)
        }
        cache.get(original.source, targetLanguage)?.let {
            return PodcastSummaryTranslationResult.Available(it, providerOnline)
        }
        if (!online) {
            return PodcastSummaryTranslationResult.Failed(original.copy(language = "en"), providerOnline)
        }
        val overview = translateText(original.overview, targetLanguage).getOrNull()
            ?: return PodcastSummaryTranslationResult.Failed(original.copy(language = "en"), providerOnline)
        val points = original.keyPoints.map { point ->
            translateText(point, targetLanguage).getOrNull()
                ?: return PodcastSummaryTranslationResult.Failed(original.copy(language = "en"), providerOnline)
        }
        val sections = original.sections.map { section ->
            val text = translateText(section.text, targetLanguage).getOrNull()
                ?: return PodcastSummaryTranslationResult.Failed(original.copy(language = "en"), providerOnline)
            // Heading is translated; the timestamp stays exactly as it was.
            val heading = translateText(section.heading, targetLanguage).getOrDefault(section.heading)
            section.copy(heading = heading, text = text)
        }
        val translated = original.copy(
            overview = overview,
            keyPoints = points,
            sections = sections,
            language = targetLanguage,
        )
        cache.put(translated, targetLanguage)
        return PodcastSummaryTranslationResult.Available(translated, providerOnline)
    }
}

object PodcastSummaryDocuments {
    /** File name with language so each shown language exports separately. */
    fun fileName(episodeTitle: String, language: String): String {
        val safe = episodeTitle.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').take(60).ifBlank { "podcast" }
        return "${safe}_${language.replace('-', '_')}.pdf"
    }

    fun export(
        episode: PodcastEpisode,
        summary: PodcastSummary,
        shownLanguage: String,
        source: PodcastSummarySource,
        complete: Boolean,
    ): PodcastSummaryExport = PodcastSummaryExport(
        title = episode.title,
        show = episode.showTitle,
        date = episode.publishedAtMs?.toString(),
        artworkUrl = episode.artworkUrl,
        summary = summary,
        source = source,
        episodeLink = episode.audioUrl,
        language = shownLanguage,
        partial = !complete || summary.partial,
    )
}
