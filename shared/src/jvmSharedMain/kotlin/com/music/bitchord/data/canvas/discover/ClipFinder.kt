package com.music.bitchord.data.canvas.discover

import com.music.bitchord.data.canvas.ClipHttp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A video whose storyboard can be scored, plus what it claims to be. */
data class ClipCandidate(
    val videoId: String,
    val durationMs: Long,
    val storyboard: Storyboard,
    val title: String? = null,
    val author: String? = null,
)

/**
 * Finds the official music video for a track and its storyboard.
 *
 * The track already *is* a YouTube upload — `Song.videoId` is the video the
 * audio was streamed from, which for YouTube Music is the official video when
 * one exists and an art track when one does not. Asking the watch page for
 * that same id is therefore both the cheapest and the most accurate way to
 * "locate the official music video": no free-text search, no channel
 * impostors, no wrong edition. An art track answers with a storyboard too, but
 * its stills barely change, and [FrameScorer] rejects it — which is exactly the
 * intended outcome.
 *
 * Storyboard URLs are signed and time-limited. They are used once, while the
 * page that carried them is fresh; nothing here is persisted.
 */
class ClipFinder(private val http: ClipHttp) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun find(videoId: String): ClipCandidate? {
        if (!VIDEO_ID.matches(videoId)) return null
        val url = "https://www.youtube.com/watch?v=$videoId&bpctr=9999999999&has_verified=1&hl=en&gl=US"
        val response = http.get(
            url,
            headers = mapOf(
                "Accept-Language" to "en-US,en;q=0.9",
                "Cookie" to "CONSENT=YES+cb; SOCS=CAI",
            ),
            maxBytes = 3 * 1024 * 1024,
        ) ?: return null
        if (response.status !in 200..299) return null
        val html = response.bytes.toString(Charsets.UTF_8)
        val playerJson = extractPlayerResponse(html) ?: return null
        return parsePlayerResponse(playerJson, videoId)
    }

    /** Reads `ytInitialPlayerResponse` out of a watch page. */
    internal fun extractPlayerResponse(html: String): String? {
        val marker = PLAYER_MARKER.find(html) ?: return null
        val start = html.indexOf('{', marker.range.last + 1)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until html.length) {
            val c = html[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return html.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /** Parses the subset of the player response the pipeline needs. */
    internal fun parsePlayerResponse(body: String, videoId: String): ClipCandidate? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val status = root["playabilityStatus"]?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull
        if (status != null && status != "OK") return null
        val details = root["videoDetails"]?.jsonObject ?: return null
        val length = details["lengthSeconds"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        if (length <= 0L) return null
        val spec = root["storyboards"]?.jsonObject
            ?.get("playerStoryboardSpecRenderer")?.jsonObject
            ?.get("spec")?.jsonPrimitive?.contentOrNull
            ?: return null
        val storyboard = StoryboardParser.parse(spec) ?: return null
        return ClipCandidate(
            videoId = videoId,
            durationMs = length * 1000L,
            storyboard = storyboard,
            title = details.text("title"),
            author = details.text("author"),
        )
    }

    /**
     * Downloads and decodes stills across [candidate] at [level].
     *
     * Sheet count is capped: a three-minute song at the coarse level is a
     * handful of sheets, but a long mix would otherwise spend tens of
     * megabytes of storyboard JPEGs to choose fifteen seconds.
     */
    suspend fun frames(
        candidate: ClipCandidate,
        level: StoryboardLevel,
        decoder: StoryboardDecoder,
        maxSheets: Int = 8,
        gridWidth: Int = 16,
        gridHeight: Int = 9,
    ): List<LumaFrame> {
        val perSheet = candidate.storyboard.framesPerSheet(level)
        val sheets = minOf(candidate.storyboard.sheetCount(level), maxSheets.coerceAtLeast(1))
        val frames = ArrayList<LumaFrame>(perSheet * sheets)
        for (sheet in 0 until sheets) {
            val url = candidate.storyboard.sheetUrl(level, sheet)
            val response = http.get(url, maxBytes = 512 * 1024) ?: break
            if (response.status !in 200..299) continue
            val image = decoder.decode(response.bytes) ?: continue
            for (slot in 0 until perSheet) {
                val index = sheet * perSheet + slot
                if (index >= level.frameCount) break
                val col = slot % level.cols
                val row = slot / level.cols
                val timeMs = if (index < level.frameCount) {
                    if (level.intervalMs > 0) index.toLong() * level.intervalMs
                    else candidate.durationMs * index / level.frameCount
                } else {
                    candidate.durationMs
                }
                image.lumaFrame(timeMs, col, row, level.width, level.height, gridWidth, gridHeight)
                    ?.let(frames::add)
            }
        }
        return frames.sortedBy { it.timeMs }
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
        val PLAYER_MARKER = Regex("""ytInitialPlayerResponse\s*=\s*""")
    }
}
