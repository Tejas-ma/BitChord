package com.music.bitchord.data.podcast

import com.music.bitchord.data.Http
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import java.io.StringReader

/** One podcast show, whichever directory it was discovered through. */
@Serializable
data class PodcastShow(
    /** Stable id. `rss:<feed url>`, `apple:<collection id>` or `pi:<podcast index id>`. */
    val id: String,
    val title: String,
    val author: String,
    val artworkUrl: String?,
    val feedUrl: String?,
    /** `apple`, `podcastindex`, `youtube` or `rss`. */
    val source: String,
    val categories: List<String> = emptyList(),
)

/** One playable episode. Its [audioUrl] can be handed to the player as a local URI. */
@Serializable
data class PodcastEpisode(
    val id: String,
    val showId: String,
    val showTitle: String,
    val title: String,
    val description: String?,
    val audioUrl: String,
    val durationMs: Long?,
    val publishedAtMs: Long?,
    val artworkUrl: String?,
    /** Publisher transcript file, when the feed links one. */
    val transcriptUrl: String? = null,
    val transcriptType: String? = null,
    val chapters: List<PodcastChapter> = emptyList(),
)

@Serializable
data class PodcastChapter(val startMs: Long, val title: String)

@Serializable
data class PodcastFeedData(val show: PodcastShow, val episodes: List<PodcastEpisode>)

/**
 * Reads an RSS 2.0 or Atom podcast feed.
 *
 * Written here rather than pulled from a library: all that is needed is the
 * channel header and each item's title, enclosure and date. Parsing uses the
 * platform XML parser with external entities switched off, so a hostile feed
 * cannot read local files.
 */
object PodcastRssParser {

    fun parse(xml: String, feedUrl: String): PodcastFeedData? {
        val document = runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                isXIncludeAware = false
                isExpandEntityReferences = false
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml.trimStart('\uFEFF'))))
        }.getOrNull() ?: return null
        val root = document.documentElement ?: return null
        val channel = root.child("channel") ?: root
        val atom = root.tagName.equals("feed", ignoreCase = true)

        val title = channel.text("title").orEmpty().ifBlank { "Podcast" }
        val author = channel.text("itunes:author")
            ?: channel.text("managingEditor")
            ?: channel.text("author")
            ?: ""
        val artwork = channel.attr("itunes:image", "href")
            ?: channel.child("image")?.text("url")
            ?: channel.text("image")
        val categories = channel.children("category").mapNotNull { element ->
            element.attr("text") ?: element.textContent?.trim()?.takeIf { it.isNotBlank() }
        }.distinct()
        val canonicalFeed = feedUrl.trim()
        val show = PodcastShow(
            id = "rss:${PodcastMerge.feedKey(canonicalFeed)}",
            title = title.trim(),
            author = clean(author),
            artworkUrl = artwork?.trim()?.takeIf { it.isNotBlank() },
            feedUrl = canonicalFeed,
            source = "rss",
            categories = categories,
        )
        val itemTag = if (atom) "entry" else "item"
        val items = channel.children(itemTag)
        val episodes = items.mapNotNull { item ->
            val audio = item.child("enclosure")?.attr("url")
                ?: item.child("link")?.attr("href")
                ?: item.children("link").firstOrNull { it.attr("rel") == "enclosure" }?.attr("href")
                ?: item.text("link")?.takeIf { it.startsWith("http") }
                ?: return@mapNotNull null
            val episodeTitle = clean(item.text("title") ?: item.text("itunes:title") ?: return@mapNotNull null)
            if (episodeTitle.isBlank()) return@mapNotNull null
            val published = parseDate(
                item.text("pubDate")
                    ?: item.text("published")
                    ?: item.text("updated"),
            )
            val duration = parseDuration(
                item.text("itunes:duration") ?: item.text("duration"),
            )
            val episodeArt = item.attr("itunes:image", "href") ?: show.artworkUrl
            val transcript = item.child("podcast:transcript")
            val guid = item.text("guid")?.trim()?.takeIf { it.isNotBlank() } ?: audio
            PodcastEpisode(
                id = "rss:${itemKey(guid)}",
                showId = show.id,
                showTitle = show.title,
                title = episodeTitle,
                description = clean(
                    item.text("description")
                        ?: item.text("itunes:summary")
                        ?: item.text("summary")
                        ?: item.text("content:encoded")
                        ?: "",
                ).takeIf { it.isNotBlank() },
                audioUrl = audio.trim(),
                durationMs = duration,
                publishedAtMs = published,
                artworkUrl = episodeArt,
                transcriptUrl = transcript?.attr("url"),
                transcriptType = transcript?.attr("type"),
                chapters = item.children("psc:chapter").mapNotNull { chapter ->
                    val start = parseDuration(chapter.attr("start") ?: chapter.text("start")) ?: return@mapNotNull null
                    val title = clean(chapter.attr("title") ?: chapter.text("title") ?: "").ifBlank { "Chapter" }
                    PodcastChapter(start, title)
                },
            )
        }
        return PodcastFeedData(show, episodes)
    }

    /** `HH:MM:SS`, `MM:SS` or plain seconds, to milliseconds. */
    fun parseDuration(text: String?): Long? {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.all { it.isDigit() }) return raw.toLongOrNull()?.times(1000L)
        val parts = raw.split(':').mapNotNull { it.trim().toLongOrNull() }
        if (parts.isEmpty() || parts.size > 3) return null
        var seconds = 0L
        parts.forEach { seconds = seconds * 60L + it }
        return seconds * 1000L
    }

    /** RFC 822 and ISO 8601 dates, to epoch milliseconds. */
    fun parseDate(text: String?): Long? {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val rfc822 = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm zzz",
            "dd MMM yyyy HH:mm:ss zzz",
            "EEE, d MMM yyyy HH:mm:ss zzz",
        )
        for (pattern in rfc822) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                    isLenient = true
                }.parse(raw)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return runCatching { java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    private fun clean(value: String): String =
        value.replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun itemKey(value: String): String = hex(value.trim())

    private fun hex(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(24)

    private fun Element.child(name: String): Element? = children(name).firstOrNull()

    private fun Element.children(name: String): List<Element> {
        val out = mutableListOf<Element>()
        val list = childNodes
        var i = 0
        while (i < list.length) {
            val node = list.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val element = node as Element
                if (element.tagName.equals(name, ignoreCase = true) ||
                    element.localName?.equals(name, ignoreCase = true) == true ||
                    element.nodeName.endsWith(":$name", ignoreCase = true)
                ) {
                    out += element
                }
            }
            i++
        }
        return out
    }

    private fun Element.text(name: String): String? {
        val element = child(name) ?: return null
        return element.textContent?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun Element.attr(localName: String, attr: String): String? {
        val element = child(localName) ?: return null
        return element.attr(attr)
    }

    private fun Element.attr(name: String): String? =
        getAttribute(name).trim().takeIf { it.isNotBlank() }
}

/** Apple's free podcast search. Used for discovery when Podcast Index has no key. */
object ApplePodcastSearch {
    private const val USER_AGENT = "BitChord/1.0"
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): List<PodcastShow> = runCatching {
        val rows = json.parseToJsonElement(body).jsonObject["results"]?.jsonArray ?: return emptyList()
        rows.mapNotNull { row ->
            val o = row.jsonObject
            val name = o["collectionName"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val id = o["collectionId"]?.jsonPrimitive?.content?.trim().orEmpty()
            val feed = o["feedUrl"]?.jsonPrimitive?.content?.trim()?.takeIf { it.startsWith("http") }
            PodcastShow(
                id = if (id.isNotEmpty()) "apple:$id" else "apple:${feed.orEmpty()}",
                title = name,
                author = o["artistName"]?.jsonPrimitive?.content?.trim().orEmpty(),
                artworkUrl = (o["artworkUrl600"]?.jsonPrimitive?.content
                    ?: o["artworkUrl100"]?.jsonPrimitive?.content)?.trim()?.takeIf { it.isNotBlank() },
                feedUrl = feed,
                source = "apple",
                categories = listOfNotNull(o["primaryGenreName"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }),
            )
        }
    }.getOrDefault(emptyList())

    fun search(term: String, limit: Int = 25): List<PodcastShow> {
        val query = java.net.URLEncoder.encode(term, "UTF-8")
        val request = Request.Builder()
            .url("https://itunes.apple.com/search?media=podcast&entity=podcast&term=$query&limit=${limit.coerceIn(1, 200)}")
            .header("User-Agent", USER_AGENT)
            .build()
        val body = runCatching {
            Http.transportClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull() ?: return emptyList()
        return parse(body)
    }
}

/**
 * Podcast Index API client (https://podcastindex.org). Free with a key and
 * secret from https://api.podcastindex.org/developer_documentation. The key and
 * secret come from the caller so they stay out of the source tree.
 */
object PodcastIndexClient {
    private const val BASE = "https://api.podcastindex.org/api/1.0"
    private val json = Json { ignoreUnknownKeys = true }

    /** Authorization header: SHA-1 of key + secret + unix time. */
    fun authHeader(apiKey: String, apiSecret: String, unixSeconds: Long): String {
        val raw = apiKey + apiSecret + unixSeconds
        return MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun parseShows(body: String): List<PodcastShow> = runCatching {
        val rows = json.parseToJsonElement(body).jsonObject["feeds"]?.jsonArray ?: return emptyList()
        rows.mapNotNull(::showFrom)
    }.getOrDefault(emptyList())

    fun parseEpisodes(body: String, showTitles: Map<String, String> = emptyMap()): List<PodcastEpisode> = runCatching {
        val rows = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray ?: return emptyList()
        rows.mapNotNull { row ->
            val o = row.jsonObject
            val title = o["title"]?.jsonPrimitive?.content?.trim().orEmpty()
            val audio = o["enclosureUrl"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (title.isEmpty() || audio.isEmpty()) return@mapNotNull null
            val feedId = o["feedId"]?.jsonPrimitive?.content?.trim().orEmpty()
            val published = o["datePublished"]?.jsonPrimitive?.content?.toLongOrNull()?.times(1000L)
            PodcastEpisode(
                id = "pi:" + (o["id"]?.jsonPrimitive?.content ?: audio),
                showId = "pi:$feedId",
                showTitle = showTitles[feedId] ?: o["feedTitle"]?.jsonPrimitive?.content?.trim().orEmpty(),
                title = title,
                description = o["description"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() },
                audioUrl = audio,
                durationMs = o["duration"]?.jsonPrimitive?.content?.toLongOrNull()?.times(1000L),
                publishedAtMs = published,
                artworkUrl = (o["image"]?.jsonPrimitive?.content
                    ?: o["feedImage"]?.jsonPrimitive?.content)?.trim()?.takeIf { it.isNotBlank() },
            )
        }
    }.getOrDefault(emptyList())

    private fun showFrom(row: kotlinx.serialization.json.JsonElement): PodcastShow? {
        val o = row.jsonObject
        val title = o["title"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (title.isEmpty()) return null
        val id = o["id"]?.jsonPrimitive?.content?.trim().orEmpty()
        val feed = o["url"]?.jsonPrimitive?.content?.trim()?.takeIf { it.startsWith("http") }
        val categories = runCatching {
            o["categories"]?.jsonObject?.values?.mapNotNull { it.jsonPrimitive.content?.trim()?.takeIf(String::isNotBlank) }
                .orEmpty()
        }.getOrDefault(emptyList())
        return PodcastShow(
            id = if (id.isNotEmpty()) "pi:$id" else "pi:${feed.orEmpty()}",
            title = title,
            author = o["author"]?.jsonPrimitive?.content?.trim().orEmpty(),
            artworkUrl = (o["artwork"]?.jsonPrimitive?.content
                ?: o["image"]?.jsonPrimitive?.content)?.trim()?.takeIf { it.isNotBlank() },
            feedUrl = feed,
            source = "podcastindex",
            categories = categories,
        )
    }

    fun search(term: String, apiKey: String, apiSecret: String, max: Int = 25): List<PodcastShow> {
        val query = java.net.URLEncoder.encode(term, "UTF-8")
        return get("$BASE/search/byterm?q=$query&max=${max.coerceIn(1, 100)}", apiKey, apiSecret)
            ?.let(::parseShows).orEmpty()
    }

    fun trending(apiKey: String, apiSecret: String, max: Int = 25): List<PodcastShow> =
        get("$BASE/podcasts/trending?max=${max.coerceIn(1, 100)}", apiKey, apiSecret)
            ?.let(::parseShows).orEmpty()

    fun episodesByFeed(feedId: String, apiKey: String, apiSecret: String, max: Int = 30): List<PodcastEpisode> =
        get("$BASE/episodes/byfeedid?id=$feedId&max=${max.coerceIn(1, 100)}", apiKey, apiSecret)
            ?.let { parseEpisodes(it) }.orEmpty()

    private fun get(url: String, apiKey: String, apiSecret: String): String? {
        if (apiKey.isBlank() || apiSecret.isBlank()) return null
        val now = System.currentTimeMillis() / 1000L
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "BitChord/1.0")
            .header("X-Auth-Key", apiKey)
            .header("X-Auth-Date", now.toString())
            .header("Authorization", authHeader(apiKey, apiSecret, now))
            .build()
        return runCatching {
            Http.transportClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull()
    }
}

/**
 * Merges shows and episodes from different sources. A show found by both Apple
 * and Podcast Index is one row: the one with an RSS feed wins, and the other's
 * categories and artwork fill gaps. Episodes are keyed by audio URL first, then
 * by title, so the same episode from two feeds is only shown once.
 */
object PodcastMerge {

    fun feedKey(feedUrl: String): String =
        feedUrl.trim().lowercase(Locale.ROOT)
            .removePrefix("https://").removePrefix("http://")
            .removePrefix("www.")
            .trimEnd('/')

    fun key(show: PodcastShow): String {
        show.feedUrl?.takeIf { it.isNotBlank() }?.let { return "feed:" + feedKey(it) }
        return "name:" + (show.title + "\u0000" + show.author).lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\u0000]+"), " ").trim()
    }

    fun mergeShows(shows: List<PodcastShow>): List<PodcastShow> {
        val merged = LinkedHashMap<String, PodcastShow>()
        shows.forEach { incoming ->
            val key = key(incoming)
            val existing = merged[key]
            merged[key] = if (existing == null) incoming else combine(existing, incoming)
        }
        // A feed-less entry from one directory can still be the same show as a
        // different directory's entry whose id matched by feed URL; fold those
        // by title too.
        val byTitle = LinkedHashMap<String, PodcastShow>()
        merged.values.forEach { show ->
            val titleKey = show.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()
            val existing = byTitle[titleKey]
            byTitle[titleKey] = if (existing == null) show else combine(existing, show)
        }
        return byTitle.values.toList()
    }

    private fun combine(a: PodcastShow, b: PodcastShow): PodcastShow {
        val prefer = if (a.feedUrl != null && b.feedUrl == null) a else if (b.feedUrl != null && a.feedUrl == null) b else a
        val other = if (prefer === a) b else a
        val title = prefer.title.ifBlank { other.title }
        val author = prefer.author.ifBlank { other.author }
        return prefer.copy(
            title = title,
            author = author,
            artworkUrl = prefer.artworkUrl ?: other.artworkUrl,
            feedUrl = prefer.feedUrl ?: other.feedUrl,
            categories = (prefer.categories + other.categories).filter { it.isNotBlank() }.distinct(),
        )
    }

    fun mergeEpisodes(episodes: List<PodcastEpisode>): List<PodcastEpisode> {
        val seen = HashMap<String, PodcastEpisode>()
        val out = mutableListOf<PodcastEpisode>()
        episodes.forEach { episode ->
            val audioKey = "a:" + episode.audioUrl.trim().lowercase(Locale.ROOT)
            val titleKey = "t:" + episode.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim() +
                ":" + episode.showTitle.lowercase(Locale.ROOT).trim()
            if (seen.containsKey(audioKey) || seen.containsKey(titleKey)) return@forEach
            seen[audioKey] = episode
            seen[titleKey] = episode
            out += episode
        }
        return out.sortedWith(compareByDescending<PodcastEpisode> { it.publishedAtMs ?: 0L })
    }
}

/** Simple exponential backoff for feed requests that answer 429 or 503. */
object PodcastBackoff {
    fun delayMs(attempt: Int, retryAfterSeconds: Long? = null): Long {
        if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            return (retryAfterSeconds * 1000L).coerceAtMost(15 * 60_000L)
        }
        val exponent = attempt.coerceIn(0, 6)
        val base = 1_000L shl exponent
        return base.coerceAtMost(5 * 60_000L)
    }
}
