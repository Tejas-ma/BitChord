package com.music.bitchord.data.canvas

import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.Http
import com.music.bitchord.data.settings.AppSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * m8tec's Apple Music animated artwork service — an independent, self-hostable
 * wrapper around Apple's own motion artwork scraping that catches albums the
 * direct Apple catalog search misses.
 *
 * API shape (read from the m8tec repository's Program.cs):
 * `GET /api/v1/artwork/search?artist=&album=&title=`
 * answers `200 { "url": m3u8?, "url_tall": m3u8?, "artist": "...", "album": "...", "isCached": bool }`.
 * `url` is the square rendition and `url_tall` the 3:4 rendition used by the
 * fullscreen player. A 404 is a definite miss, 429 comes with Retry-After and
 * 5xx/network errors are transient.
 *
 * The public instance is rate limited per IP, so requests are spaced out and a
 * 429 starts a cooldown. All failures are swallowed: animated cover art is
 * decoration, and the still artwork is always underneath.
 */
object M8tecCanvas {

    private const val TAG = "M8tecCanvas"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The client is deliberately short-lived per call: a slow artwork host must not stall a track. */
    private val client by lazy {
        Http.client.newBuilder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private data class Cached(
        val artwork: CanvasArtwork?,
        val atMs: Long,
        val transient: Boolean,
    )

    private val cache = object : LinkedHashMap<String, Cached>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>) = size > 64
    }

    private const val HIT_TTL_MS = 6L * 60 * 60 * 1000
    private const val MISS_TTL_MS = 5L * 60 * 1000
    private const val TRANSIENT_TTL_MS = 20L * 1000L
    private const val MIN_INTERVAL_MS = 300L

    private val rateLock = Any()
    private var lastRequestAtMs = 0L
    private var cooldownUntilMs = 0L

    fun search(title: String, artist: String, album: String?): CanvasArtwork? {
        val albumName = album?.trim().orEmpty()
        if (albumName.isBlank() || artist.isBlank()) return null
        val base = AppSettings.m8tecCanvasUrl.value.trimEnd('/')
        if (base.isBlank()) return null
        val key = "$base|${artist.normalizeForMatch()}|${albumName.normalizeForMatch()}"

        val now = System.currentTimeMillis()
        synchronized(cache) {
            cache[key]?.let { cached ->
                val ttl = when {
                    cached.artwork != null -> HIT_TTL_MS
                    cached.transient -> TRANSIENT_TTL_MS
                    else -> MISS_TTL_MS
                }
                if (now - cached.atMs < ttl) return cached.artwork
            }
        }

        if (!acquireSlot()) return null
        val url = "$base/api/v1/artwork/search".toHttpUrl().newBuilder()
            .addQueryParameter("artist", artist)
            .addQueryParameter("album", albumName)
            .addQueryParameter("title", title.takeIf { it.isNotBlank() })
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", CANVAS_UA)
            .header("Accept", "application/json")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (response.code == 429) {
                    val waitSeconds = response.header("Retry-After")?.trim()?.toLongOrNull()
                        ?.coerceIn(1L, 300L) ?: 30L
                    synchronized(rateLock) {
                        cooldownUntilMs = maxOf(cooldownUntilMs, System.currentTimeMillis() + waitSeconds * 1000L)
                    }
                    Log.w(TAG, "rate limited; backing off ${waitSeconds}s")
                    remember(key, null, transient = true)
                    return null
                }
                if (!response.isSuccessful) {
                    // 404 is a settled miss; 5xx and auth hiccups get retried soon.
                    val transient = response.code >= 500 || response.code == 408
                    remember(key, null, transient = transient)
                    return null
                }
                val body = response.body?.string() ?: run {
                    remember(key, null, transient = true)
                    return null
                }
                val artwork = parse(body, title, artist, albumName)?.takeIf {
                    it.matches(title, artist, albumName)
                }
                if (artwork == null) {
                    remember(key, null, transient = false)
                } else {
                    remember(key, artwork, transient = false)
                }
                artwork
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.d(TAG, "lookup failed: ${failure.message}")
            remember(key, null, transient = true)
            null
        }
    }

    fun searchAlbum(album: String, artist: String): CanvasArtwork? =
        search(title = album, artist = artist, album = album)

    /** Whether a self-hosted base URL answers its status endpoint. */
    fun checkHealth(baseUrl: String): Boolean {
        val base = baseUrl.trim().trimEnd('/')
        if (!base.startsWith("http://", ignoreCase = true) && !base.startsWith("https://", ignoreCase = true)) {
            return false
        }
        return runCatching {
            val request = Request.Builder().url("$base/api/v1/status")
                .header("User-Agent", CANVAS_UA)
                .build()
            client.newCall(request).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private fun remember(key: String, artwork: CanvasArtwork?, transient: Boolean) {
        synchronized(cache) {
            cache[key] = Cached(artwork, System.currentTimeMillis(), transient)
        }
    }

    /** Space outgoing requests and honour a server cooldown. Called on the lookup thread. */
    private fun acquireSlot(): Boolean = synchronized(rateLock) {
        val now = System.currentTimeMillis()
        if (now < cooldownUntilMs) return false
        val wait = MIN_INTERVAL_MS - (now - lastRequestAtMs)
        if (wait > 0) {
            try {
                Thread.sleep(wait)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        lastRequestAtMs = System.currentTimeMillis()
        true
    }

    internal fun parse(body: String, title: String, artist: String, album: String): CanvasArtwork? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val square = root["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val tall = root["url_tall"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val primary = square ?: tall ?: return null
        val alternate = listOfNotNull(square, tall).firstOrNull { it != primary }
        return CanvasArtwork(
            url = primary,
            fallbackUrl = alternate,
            title = title,
            artist = root["artist"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: artist,
            album = root["album"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: album,
            source = CanvasSource.APPLE,
            portraitUrl = tall,
        )
    }
}
