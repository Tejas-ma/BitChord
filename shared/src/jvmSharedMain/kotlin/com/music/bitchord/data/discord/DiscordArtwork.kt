package com.music.bitchord.data.discord

import com.music.bitchord.data.model.youTubeThumbnailFallback
import java.util.concurrent.ConcurrentHashMap

/**
 * The artwork URL a Discord presence can actually draw.
 *
 * Discord fetches `large_image` over the public internet, so a local
 * `content://` or `file://` cover — an embedded picture extracted by the phone,
 * a custom local playlist cover, a downloaded file's folder art — cannot be
 * sent as-is. It would either be rejected or leave the sleeve blank.
 *
 * The two clean answers, in order:
 *
 *  1. A public `http(s)` URL, upgraded to a rendition every server has (an old
 *     YouTube upload answers 404 for `maxresdefault`).
 *  2. No asset at all, which makes Discord draw the BitChord application's own
 *     icon. That is deliberately the fallback rather than a made-up image URL:
 *     a broken link renders worse than an intentional icon.
 *
 * A public URL for a local cover can only come from a hosting/mirroring helper,
 * and this repository has none. [remember] is where such a helper drops what it
 * resolved, keyed by the cover's stable identifier (a local URI or art hash), so
 * a future mirror plugs in here without every caller learning about it. Until
 * then lookups miss and the icon fallback is used — no exception, no stall.
 */
object DiscordArtwork {

    /**
     * Local cover identifier (a `content://`/`file://` URI, or an art hash) to
     * the public URL a helper resolved for it.
     */
    private val hosted = ConcurrentHashMap<String, String>()

    /**
     * The public URL for [artwork], or null when Discord cannot fetch it.
     *
     * [artwork] is the cover a track reports (which may be a local path), and
     * [localKey] a stable identifier for it. A hosted copy registered for
     * [localKey] wins over a local path; a public [artwork] needs no lookup.
     */
    fun forSong(artwork: String?, localKey: String? = null): String? {
        val raw = artwork?.trim().orEmpty()
        if (raw.startsWith("https://") || raw.startsWith("http://")) {
            // Old uploads have no `maxresdefault`; Discord won't retry.
            return youTubeThumbnailFallback(raw) ?: raw
        }
        val key = localKey?.trim().orEmpty().ifEmpty { raw }
        if (key.isEmpty()) return null
        return hosted[key]
    }

    /**
     * Records the public URL a cover helper resolved for [artKey], for later
     * updates of the same track. A null or non-http [url] unregisters the key.
     */
    fun remember(artKey: String, url: String?) {
        val key = artKey.trim()
        if (key.isEmpty()) return
        val public = url?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        if (public == null) hosted.remove(key) else hosted[key] = public
    }

    /** Test/teardown hook: forgets every hosted cover. */
    internal fun clear() = hosted.clear()
}
