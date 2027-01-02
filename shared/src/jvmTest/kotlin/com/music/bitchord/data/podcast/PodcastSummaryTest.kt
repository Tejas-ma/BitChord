package com.music.bitchord.data.podcast

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastSummaryTest {

    @Test
    fun `source order prefers saved then publisher then audio then show notes on slow devices`() {
        val saved = PodcastSummary("saved overview", emptyList(), source = PodcastSummarySource.Saved)
        assertEquals(
            PodcastSummarySource.Saved,
            PodcastSummarySources.select(saved, "publisher", "audio", "notes", true),
        )
        assertEquals(
            PodcastSummarySource.PublisherTranscript,
            PodcastSummarySources.select(null, "publisher", "audio", "notes", true),
        )
        assertEquals(
            PodcastSummarySource.AudioTranscription,
            PodcastSummarySources.select(null, null, "audio", "notes", true),
        )
        assertEquals(
            PodcastSummarySource.ShowNotes,
            PodcastSummarySources.select(null, null, null, "notes", true),
        )
        // A fast device waits for transcription instead of settling for notes.
        assertEquals(null, PodcastSummarySources.select(null, null, null, "notes", false))
    }

    @Test
    fun `sentence picker makes overview and key points`() {
        val text = "This episode explains how the new battery works. " +
            "Engineers tested it for two years. " +
            "It lasts twice as long as older cells. " +
            "The host asks about the cost. " +
            "Production starts next spring."
        val summary = SentencePickerSummarizer.summarize(text, PodcastSummarySource.PublisherTranscript)
        assertTrue(summary != null)
        assertEquals(PodcastSummarySource.PublisherTranscript, summary!!.source)
        assertTrue(summary.overview.contains("battery"))
        assertTrue(summary.keyPoints.isNotEmpty())
    }

    @Test
    fun `translation caches each language and clears on regenerate`() = runBlocking {
        val original = PodcastSummary(
            overview = "Hello world",
            keyPoints = listOf("Point one"),
            sections = listOf(PodcastSummarySection("Intro", "Start here", timestampMs = 12000)),
            source = PodcastSummarySource.ShowNotes,
        )
        val cache = PodcastSummaryCache()
        var calls = 0
        val translate: suspend (String, String) -> Result<String> = { text, lang ->
            calls++
            Result.success("[$lang] $text")
        }
        val first = PodcastSummaryTranslation.translate(original, "hi", cache, true, true, translate)
        assertTrue(first is PodcastSummaryTranslationResult.Available)
        first as PodcastSummaryTranslationResult.Available
        assertEquals("hi", first.summary.language)
        assertEquals("[hi] Start here", first.summary.sections.first().text)
        // Timestamp is kept unchanged by translation.
        assertEquals(12000L, first.summary.sections.first().timestampMs)
        val callsAfterFirst = calls
        val second = PodcastSummaryTranslation.translate(original, "hi", cache, true, true, translate)
        assertTrue(second is PodcastSummaryTranslationResult.Available)
        assertEquals(callsAfterFirst, calls)
        cache.clear()
        assertEquals(null, cache.get(original.source, "hi"))
    }

    @Test
    fun `translation falls back to English when offline or failed and reports online provider`() = runBlocking {
        val original = PodcastSummary("Hello world", listOf("Point one"), source = PodcastSummarySource.ShowNotes)
        val cache = PodcastSummaryCache()
        val offline = PodcastSummaryTranslation.translate(
            original, "hi", cache, online = false, providerOnline = false,
        ) { _, _ -> Result.failure(IllegalStateException("offline")) }
        assertTrue(offline is PodcastSummaryTranslationResult.Failed)
        offline as PodcastSummaryTranslationResult.Failed
        assertEquals("en", offline.original.language)
        assertFalse(offline.onlineProvider)

        val online = PodcastSummaryTranslation.translate(
            original, "hi", cache, online = true, providerOnline = true,
        ) { _, _ -> Result.failure(IllegalStateException("bad request")) }
        assertTrue(online is PodcastSummaryTranslationResult.Failed)
        online as PodcastSummaryTranslationResult.Failed
        assertEquals("en", online.original.language)
        assertTrue(online.onlineProvider)
    }

    @Test
    fun `export marks unfinished summaries partial and names the file by language`() {
        val episode = PodcastEpisode(
            id = "e1", showId = "s1", showTitle = "Show", title = "Episode",
            description = null, audioUrl = "https://example.test/ep.mp3",
            durationMs = 1000, publishedAtMs = 100, artworkUrl = null,
        )
        val summary = PodcastSummary("overview", listOf("point"), source = PodcastSummarySource.ShowNotes)
        val export = PodcastSummaryDocuments.export(
            episode, summary, "hi", PodcastSummarySource.ShowNotes, complete = false,
        )
        assertTrue(export.partial)
        assertEquals("hi", export.language)
        assertEquals("https://example.test/ep.mp3", export.episodeLink)
        assertEquals("Episode_hi.pdf", PodcastSummaryDocuments.fileName("Episode", "hi"))
    }

}
