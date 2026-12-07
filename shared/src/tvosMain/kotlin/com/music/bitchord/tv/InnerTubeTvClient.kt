package com.music.bitchord.tv

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The TV's own catalogue client: the same public InnerTube endpoints the phone
 * uses, over Ktor's Darwin engine instead of OkHttp.
 *
 * The phone's client cannot be reused here — it is JVM-only — but the request
 * bodies are the documented WEB_REMIX ones, so the responses have the same
 * shape and [TvParsing] (shared with the JVM tests) reads both.
 *
 * Deliberate limit: stream URLs are taken as returned. A format that only
 * offers a signature cipher is reported as no URL rather than deciphered; that
 * is the one part of playback this layer does not implement.
 */
internal class InnerTubeTvClient(
    private val client: HttpClient = HttpClient(Darwin) { expectSuccess = false },
    private val json: Json = Json { ignoreUnknownKeys = true },
) {

    suspend fun browse(browseId: String, fallbackTitle: String): TvShelf {
        val body = requestBody {
            put("browseId", browseId)
        }
        val response = post("browse", body) ?: return TvShelf(title = fallbackTitle)
        return TvParsing.shelf(response, fallbackTitle)
    }

    suspend fun search(query: String): TvSearchResults {
        val body = requestBody {
            put("query", query)
            // Songs, albums, artists, playlists — one request, parsed by type.
            put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
        }
        val response = post("search", body) ?: return TvSearchResults()
        return TvParsing.search(response)
    }

    suspend fun streamUrl(videoId: String): String? {
        val body = buildJsonObject {
            put("context", contextBlock())
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val response = post("player", body) ?: return null
        return TvParsing.audioUrl(response)
    }

    /**
     * Synced lyrics from LRCLIB, the same public endpoint the phone falls back
     * to. A miss is a normal answer, never an error.
     */
    suspend fun lyrics(title: String, artist: String, durationSeconds: Int? = null): TvLyrics? {
        val response = runCatching {
            client.get("https://lrclib.net/api/get") {
                parameter("track_name", title)
                parameter("artist_name", artist)
                durationSeconds?.let { parameter("duration", it) }
            }.bodyAsText()
        }.getOrNull() ?: return null
        return runCatching {
            val root = json.parseToJsonElement(response).jsonObject
            TvLyrics(
                plain = root.stringOrNull("plainLyrics"),
                synced = root.stringOrNull("syncedLyrics"),
            ).takeIf { it.plain != null || it.synced != null }
        }.getOrNull()
    }

    fun close() = client.close()

    private suspend fun post(path: String, body: JsonObject): JsonObject? = runCatching {
        val text = client.post("https://music.youtube.com/youtubei/v1/$path?prettyPrint=false") {
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }.bodyAsText()
        json.parseToJsonElement(text).jsonObject
    }.getOrNull()

    private fun requestBody(extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject =
        buildJsonObject {
            put("context", contextBlock())
            extra()
        }

    private fun contextBlock(): JsonObject = buildJsonObject {
        putJsonObject("client") {
            put("clientName", "WEB_REMIX")
            put("clientVersion", "1.20240401.00.00")
            put("hl", "en")
            put("gl", "US")
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
}
