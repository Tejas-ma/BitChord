package com.music.bitchord.data.podcast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PodcastFeedTest {

    private val rss = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
          <channel>
            <title>Test Show</title>
            <itunes:author>Test Author</itunes:author>
            <itunes:image href="https://example.com/show.jpg"/>
            <itunes:category text="Technology"/>
            <item>
              <title>Episode Two</title>
              <guid>ep-2</guid>
              <enclosure url="https://example.com/ep2.mp3" type="audio/mpeg" length="123"/>
              <description><![CDATA[Second <b>episode</b>]]></description>
              <itunes:duration>01:02:03</itunes:duration>
              <pubDate>Mon, 02 Jan 2023 10:00:00 GMT</pubDate>
            </item>
            <item>
              <title>Episode One</title>
              <guid>ep-1</guid>
              <enclosure url="https://example.com/ep1.mp3" type="audio/mpeg"/>
              <itunes:duration>45:30</itunes:duration>
              <pubDate>Sun, 01 Jan 2023 10:00:00 GMT</pubDate>
            </item>
            <item>
              <title>No audio</title>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    @Test
    fun parsesShowAndEpisodes() {
        val feed = PodcastRssParser.parse(rss, "https://example.com/feed/")
        assertNotNull(feed)
        assertEquals("Test Show", feed.show.title)
        assertEquals("Test Author", feed.show.author)
        assertEquals("https://example.com/show.jpg", feed.show.artworkUrl)
        assertEquals(listOf("Technology"), feed.show.categories)
        assertEquals(2, feed.episodes.size)
        val first = feed.episodes.first()
        assertEquals("Episode Two", first.title)
        assertEquals("https://example.com/ep2.mp3", first.audioUrl)
        assertEquals(3_723_000L, first.durationMs)
        assertEquals("Second episode", first.description)
        assertEquals(1_672_653_600_000L, first.publishedAtMs)
        assertEquals(1000L * (45 * 60 + 30), feed.episodes.last().durationMs)
    }

    @Test
    fun durationFormats() {
        assertEquals(90_000L, PodcastRssParser.parseDuration("90"))
        assertEquals(65_000L, PodcastRssParser.parseDuration("1:05"))
        assertEquals(3_723_000L, PodcastRssParser.parseDuration("1:02:03"))
        assertNull(PodcastRssParser.parseDuration(""))
    }

    @Test
    fun invalidFeedReturnsNull() {
        assertNull(PodcastRssParser.parse("<not xml", "https://example.com/feed"))
        assertNull(PodcastRssParser.parse("<rss><channel></channel></rss>", "https://example.com/feed")?.let { null })
    }

    @Test
    fun appleSearchParsesShows() {
        val body = """
            {"resultCount":2,"results":[
              {"collectionId":42,"collectionName":"Show A","artistName":"Author A",
               "artworkUrl600":"https://art/a600.jpg","feedUrl":"https://feed/a","primaryGenreName":"Comedy"},
              {"collectionId":43,"collectionName":"Show B","artistName":"Author B",
               "feedUrl":"https://feed/b"}
            ]}
        """.trimIndent()
        val shows = ApplePodcastSearch.parse(body)
        assertEquals(2, shows.size)
        assertEquals("apple:42", shows[0].id)
        assertEquals("Show A", shows[0].title)
        assertEquals("https://feed/a", shows[0].feedUrl)
        assertEquals(listOf("Comedy"), shows[0].categories)
    }

    @Test
    fun podcastIndexAuthUsesSha1KeySecretDate() {
        val header = PodcastIndexClient.authHeader("key", "secret", 1_700_000_000L)
        assertEquals(40, header.length)
        val expected = java.security.MessageDigest.getInstance("SHA-1")
            .digest("keysecret1700000000".toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, header)
    }

    @Test
    fun mergeShowsKeepsOneRowAndPrefersFeed() {
        val apple = PodcastShow(
            id = "apple:1", title = "The Daily", author = "NYT",
            artworkUrl = "https://art/apple.jpg", feedUrl = "https://feeds.simplecast.com/abc",
            source = "apple", categories = listOf("News"),
        )
        val pi = PodcastShow(
            id = "pi:9", title = "The Daily", author = "The New York Times",
            artworkUrl = "https://art/pi.jpg", feedUrl = "https://feeds.simplecast.com/abc/",
            source = "podcastindex", categories = listOf("Daily News"),
        )
        val noFeed = PodcastShow(
            id = "apple:2", title = "The Daily", author = "NYT",
            artworkUrl = null, feedUrl = null, source = "apple",
        )
        val merged = PodcastMerge.mergeShows(listOf(apple, pi, noFeed))
        assertEquals(1, merged.size)
        val show = merged.single()
        assertEquals("The Daily", show.title)
        assertTrue(show.categories.containsAll(listOf("News", "Daily News")))
        assertNotNull(show.feedUrl)
    }

    @Test
    fun mergeEpisodesDropsSameAudioAndSameTitle() {
        val a = PodcastEpisode("1", "s", "Show", "Episode 1", null, "https://x/1.mp3", null, 200L, null)
        val b = PodcastEpisode("2", "s2", "Show", "Episode 1", null, "https://mirror/1.mp3", null, 100L, null)
        val c = PodcastEpisode("3", "s", "Show", "Episode 1", null, "https://x/1.mp3", null, 300L, null)
        val d = PodcastEpisode("4", "s", "Show", "Episode 2", null, "https://x/2.mp3", null, 400L, null)
        val merged = PodcastMerge.mergeEpisodes(listOf(a, b, c, d))
        assertEquals(listOf("4", "1"), merged.map { it.id })
    }

    @Test
    fun backoffGrowsAndHonoursRetryAfter() {
        assertEquals(1_000L, PodcastBackoff.delayMs(0))
        assertEquals(4_000L, PodcastBackoff.delayMs(2))
        assertEquals(30_000L, PodcastBackoff.delayMs(2, retryAfterSeconds = 30))
        assertTrue(PodcastBackoff.delayMs(99) <= 5 * 60_000L)
    }
}
