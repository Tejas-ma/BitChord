package com.music.bitchord.data.canvas

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.canvas.policy.CanvasPolicy
import com.music.bitchord.data.canvas.policy.CanvasPolicyInput
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Finds the looping video that belongs behind a track's or a release's cover
 * art — Spotify's Canvas, Apple's motion artwork.
 *
 * Four sources, asked in turn until one answers. They cover genuinely
 * different ground rather than being four routes to the same catalogue:
 * Apple has the most, Tidal has square covers on a lot of what Apple misses,
 * the community index is the only one that reaches back catalogue, and
 * Spotify has the original Canvas but needs the listener's own session
 * cookie to reach (see [SpotifyCanvas]) and is a free no-op without one.
 * Spotify goes last by default even once it's set up: it's the heaviest of the
 * four to reach (an offscreen WebView, not just a request) and the other three
 * between them already cover most of what it would have answered. The Spotify
 * integration setting can deliberately put it first when its original Canvas
 * is more important to the listener than that lookup cost.
 *
 * Every one of them is a public endpoint belonging to someone else, reached
 * without an account, and all of them will confidently answer a search with
 * the wrong record. So the shape of this is: ask, then re-check the answer
 * against what was asked for ([CanvasArtwork.matches]), and treat any failure
 * — network, parse, mismatch — as simply no canvas. The still art is always
 * underneath, so nothing here can break the player or the album page.
 *
 * Results are cached, misses included: nothing having a canvas is the common
 * case, and without negative caching every revisit would pay for three
 * lookups again to learn the same thing.
 */
/** A settled canvas result: the clip, or why it is missing. */
internal data class CanvasResult(
    val artwork: CanvasArtwork?,
    val miss: YoutubeHighlightCanvas.Miss = YoutubeHighlightCanvas.Miss.NONE,
)

object CanvasRepository {

    private const val TAG = "CanvasRepository"
    private const val CACHE_SIZE = 64

    /** How long a "no canvas" answer stands before it is looked up again. */
    private const val MISS_TTL_MS = 5L * 60 * 1000

    /** A timeout or network miss says nothing about the track: forget it quickly. */
    internal const val TRANSIENT_MISS_TTL_MS = 20L * 1000

    /**
     * A settled answer for one track or release.
     *
     * [withAlbum] records whether the album name was known when this was
     * worked out. It is the one thing that can turn a miss into a hit later:
     * the album is what makes the catalogue searches land, and on the player
     * it resolves a beat after the track starts. A miss reached without it is
     * therefore provisional; everything else is final.
     *
     * [atMs] is when the answer was reached. A miss is only trusted for
     * [MISS_TTL_MS]: a failed request is indistinguishable from "this track
     * has no canvas", and standing on that for the session left tracks with
     * no canvas that a later attempt would have found. A hit never expires.
     */
    private class Entry(
        val artwork: CanvasArtwork?,
        val withAlbum: Boolean,
        val atMs: Long = System.currentTimeMillis(),
        val miss: YoutubeHighlightCanvas.Miss = YoutubeHighlightCanvas.Miss.NONE,
        val ttlMs: Long = MISS_TTL_MS,
    )

    private val cache = object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) =
            size > CACHE_SIZE
    }

    private val _canvasRevision = MutableStateFlow(0)

    /** Goes up when the listener changes the clip for a song ("Pick another part"). */
    val canvasRevision: StateFlow<Int> = _canvasRevision.asStateFlow()

    /** Forgets cached answers for [videoId] so the next lookup fetches the new part. */
    fun invalidateSong(videoId: String) {
        synchronized(cache) { cache.keys.removeAll { it.startsWith("song|$videoId|") } }
    }

    /** Tells the player to ask again for the current song's canvas. */
    fun bumpCanvasRevision() {
        while (true) {
            val current = _canvasRevision.value
            if (_canvasRevision.compareAndSet(current, current + 1)) return
        }
    }

    // Skipping through a queue fires a lookup per track. Serialising them
    // keeps three providers' worth of requests off the wire at once, and means
    // a track that was already resolved by the time its turn comes up is
    // answered from the cache instead of fetched again.
    private val lock = Mutex()

    /**
     * The canvas for [song], or null when there isn't one. Never throws.
     *
     * A local file with no catalogue identity (no [Song.videoId]) is answered
     * as a miss without a request — there is nothing to search on.  Downloaded
     * tracks carry a videoId and full metadata, so they get the same canvas
     * lookup as streaming ones; network guards live in the caller
     * ([NowPlayingScreen], which checks [AppSettings.canvasOverCellular]).
     */
    suspend fun canvasFor(song: Song): CanvasArtwork? = canvasForResult(song).artwork

    /** Like [canvasFor], but also says why the BitChord source left without a clip. */
    internal suspend fun canvasForResult(song: Song): CanvasResult = resolveSong(song)

    /**
     * A late answer after any provider saved a clip: use the same priority
     * chain as the player. A cached hit is returned as-is (it is what the
     * player is showing); a cached miss is looked up again now that a clip
     * exists.
     */
    internal suspend fun lateCanvasFor(song: Song): CanvasArtwork? {
        cached(song)?.let { return it }
        return resolveSong(song, bypassMissCache = true).artwork
    }

    /** The best cover for [song] that is not [excludeUrl], for the next source after a player error. */
    internal suspend fun canvasForExcluding(song: Song, excludeUrl: String): CanvasArtwork? =
        resolveSong(song, excludeUrl = excludeUrl, bypassMissCache = true, writeCache = false).artwork

    private suspend fun resolveSong(
        song: Song,
        excludeUrl: String? = null,
        bypassMissCache: Boolean = false,
        writeCache: Boolean = true,
    ): CanvasResult {
        // Only skip when there is no catalogue identity to search on.
        if (song.videoId.isBlank() && (song.localUri != null || song.localPath != null)) return CanvasResult(null)

        val title = song.title.cleaned()
        val artist = song.artist.cleaned()
        if (title.isBlank() || artist.isBlank()) return CanvasResult(null)

        // Keyed on the track alone. The album is deliberately not part of
        // this: it arrives after the player opens, and keying on it made the
        // late arrival look like a different question and run the whole chain
        // a second time. [reusable] decides when the earlier answer still
        // stands instead.
        val album = song.albumName
        val spotifyFirst = AppSettings.effectivePrioritizeSpotifyCanvas.value
        val spotifyDisabled = AppSettings.disableSpotifyCanvas.value
        val animated = AppSettings.animatedCanvas.value
        val bitChord = AppSettings.canvasEnabled.value
        if (!animated && !bitChord) return CanvasResult(null)
        // A locally saved cover for a downloaded song comes before every
        // network provider and keeps working offline. It still obeys the
        // switches it was saved under (Spotify Canvas, animated artwork,
        // BitChord's highlight).
        val local = OfflineCanvasStore.artworkFor(song)
            ?.takeUnless { spotifyDisabled && it.source == CanvasSource.SPOTIFY }
            ?.takeIf { if (it.source == CanvasSource.BITCHORD) bitChord else animated }
            ?.takeIf { excludeUrl == null || !it.containsUrl(excludeUrl) }
        if (local != null) return CanvasResult(local)
        // One cellular gate for every provider — Spotify, Apple, Tidal, the
        // community index and BitChord's own highlight. A cached clip is
        // answered before this: turning the cellular allowance off stops new
        // fetches, it does not take away a loop already downloaded.
        if (!networkAllowed()) return CanvasResult(cached(song))
        val key = cacheKey("song|${song.videoId}", spotifyFirst, spotifyDisabled, animated, bitChord)

        return resolve(key, album != null, excludeUrl, bypassMissCache, writeCache) {
            var bitChordMiss = YoutubeHighlightCanvas.Miss.NONE
            // BitChord's own highlight, reached only while its switch is on. In
            // the Spotify-first order it is the first fallback, before the
            // remaining lower-priority and static ones.
            val bitChordSource: suspend () -> CanvasArtwork? = {
                if (AppSettings.canvasEnabled.value) {
                    val result = YoutubeHighlightCanvas.search(song)
                    if (result.artwork == null) bitChordMiss = result.miss
                    result.artwork
                } else {
                    null
                }
            }
            val found = when {
                // Animated artwork off, BitChord's Canvas still on: nothing else
                // may answer, so there is no catalogue chain to run.
                !animated -> firstHit(excludeUrl, bitChordSource) { it.matches(title, artist, album) }
                spotifyFirst -> firstHit(
                    excludeUrl,
                    { if (AppSettings.disableSpotifyCanvas.value) null else SpotifyCanvas.search(title, artist, album) },
                    { AppleMusicCanvas.search(title, artist, album) },
                    { M8tecCanvas.search(title, artist, album) },
                    { TidalCanvas.search(title, artist, album) },
                    { CommunityCanvas.search(title, artist, album) },
                    bitChordSource,
                ) { it.matches(title, artist, album) }
                else -> {
                    // The default order: Apple's own motion artwork, m8tec for
                    // what Apple's direct search misses, Tidal, the community
                    // index, Spotify's original Canvas, then BitChord's own
                    // highlight last when it is enabled.
                    firstHit(
                        excludeUrl,
                        { AppleMusicCanvas.search(title, artist, album) },
                        { M8tecCanvas.search(title, artist, album) },
                        { TidalCanvas.search(title, artist, album) },
                        { CommunityCanvas.search(title, artist, album) },
                        { if (AppSettings.disableSpotifyCanvas.value) null else SpotifyCanvas.search(title, artist, album) },
                        bitChordSource,
                    ) { it.matches(title, artist, album) }
                }
            }
            CanvasResult(found, if (found == null) bitChordMiss else YoutubeHighlightCanvas.Miss.NONE)
        }
    }

    /**
     * The animated covers the lyrics share can offer for [song], by source.
     *
     * Starts from the clip the player is already showing ([cached]) — that is
     * the one the listener has seen, and it was found with the album in hand,
     * which is what lets Apple's search land. Searching again here without it
     * was turning the player's own clip down. Whatever source the player's
     * clip didn't come from is then looked up on its own, Apple and Spotify
     * each, rather than first-hit-wins. A clip from Tidal or the community
     * index comes back under [CanvasSource.OTHER]. Each search is held to
     * [CanvasArtwork.matches].
     */
    suspend fun shareClipsFor(song: Song): Map<CanvasSource, CanvasArtwork> = coroutineScope {
        val playing = cached(song)
        val title = song.title.cleaned()
        val artist = song.artist.cleaned()
        if (title.isBlank() || artist.isBlank()) {
            return@coroutineScope playing?.let { mapOf(it.source to it) }.orEmpty()
        }
        val album = song.albumName ?: playing?.album
        fun CanvasArtwork?.ok() = this?.takeIf { it.matches(title, artist, album) }
        val apple = async(Dispatchers.IO) {
            if (playing?.source == CanvasSource.APPLE) playing
            else runCatching { AppleMusicCanvas.search(title, artist, album) }.getOrNull().ok()
                ?: runCatching { M8tecCanvas.search(title, artist, album) }.getOrNull().ok()
        }
        val spotify = async(Dispatchers.IO) {
            when {
                AppSettings.disableSpotifyCanvas.value -> null
                playing?.source == CanvasSource.SPOTIFY -> playing
                else -> runCatching { SpotifyCanvas.search(title, artist, album) }.getOrNull().ok()
            }
        }
        buildMap {
            if (playing?.source == CanvasSource.OTHER) put(CanvasSource.OTHER, playing)
            apple.await()?.let { put(CanvasSource.APPLE, it) }
            spotify.await()?.let { put(CanvasSource.SPOTIFY, it) }
        }
    }

    /**
     * A canvas already worked out for [song], without going near the network.
     *
     * Lets a caller paint what it knows before it starts waiting on anything —
     * reopening the player on a track resolved a minute ago should not go
     * through the settling delay again to arrive back at the same clip.
     */
    /**
     * Whether a canvas lookup may spend the network right now.
     *
     * The cellular switch covers every animated source, not just BitChord's
     * highlight: all of them are a looping video, so "do not stream canvas on
     * mobile data" reads the same whichever provider would have answered.
     * Data Saver refuses a fetch even when the cellular allowance is on.
     */
    /**
     * Stricter gate for optional canvas catch-up downloads: also honours the
     * Wi-Fi-only downloads setting, because that is the network rule the user
     * set for exactly this kind of bulk download.
     */
    fun networkAllowedForDownload(): Boolean {
        if (AppSettings.wifiOnlyDownloads.value && AppSettings.meteredConnection.value == true) return false
        return networkAllowed()
    }

    fun networkAllowed(): Boolean = CanvasPolicy.allowsNetwork(
        CanvasPolicyInput(
            canvasEnabled = AppSettings.animatedCanvas.value || AppSettings.canvasEnabled.value,
            online = AppSettings.meteredConnection.value != null,
            unmetered = AppSettings.meteredConnection.value != true,
            mobileDataOptIn = AppSettings.canvasOverCellular.value,
            dataSaver = AppSettings.dataSaverEnabled.value,
        ),
    )

    fun cached(song: Song): CanvasArtwork? {
        OfflineCanvasStore.artworkFor(song)
            ?.takeUnless { AppSettings.disableSpotifyCanvas.value && it.source == CanvasSource.SPOTIFY }
            ?.takeIf { if (it.source == CanvasSource.BITCHORD) AppSettings.canvasEnabled.value else AppSettings.animatedCanvas.value }
            ?.let { return it }
        val key = cacheKey(
            base = "song|${song.videoId}",
            spotifyFirst = AppSettings.effectivePrioritizeSpotifyCanvas.value,
            spotifyDisabled = AppSettings.disableSpotifyCanvas.value,
            animated = AppSettings.animatedCanvas.value,
            bitChord = AppSettings.canvasEnabled.value,
        )
        return synchronized(cache) { cache[key]?.artwork }
            ?.takeUnless { AppSettings.disableSpotifyCanvas.value && it.source == CanvasSource.SPOTIFY }
    }

    /**
     * The canvas for a release, for the album page's header artwork.
     *
     * A separate lookup rather than the first track's: the services hang
     * motion artwork off the album, so asking for it directly is both fewer
     * requests and a better match than picking a song and hoping it sits on
     * the right edition.
     */
    suspend fun canvasForAlbum(album: String, artist: String): CanvasArtwork? {
        val name = album.cleaned()
        val credit = artist.cleaned()
        if (name.isBlank() || credit.isBlank()) return null

        if (!AppSettings.animatedCanvas.value) return null
        OfflineCanvasStore.artworkForAlbum(name, credit)
            ?.takeUnless { AppSettings.disableSpotifyCanvas.value && it.source == CanvasSource.SPOTIFY }
            ?.let { return it }
        val spotifyFirst = AppSettings.effectivePrioritizeSpotifyCanvas.value
        val spotifyDisabled = AppSettings.disableSpotifyCanvas.value
        return resolve(
            cacheKey(
                "album|$name|$credit",
                spotifyFirst,
                spotifyDisabled,
                animated = true,
                // A release has no BitChord highlight of its own.
                bitChord = false,
            ),
            withAlbum = true,
        ) {
            val found = if (spotifyFirst) {
                firstHit(
                    null,
                    { if (AppSettings.disableSpotifyCanvas.value) null else SpotifyCanvas.searchAlbum(name, credit) },
                    { AppleMusicCanvas.searchAlbum(name, credit) },
                    { M8tecCanvas.searchAlbum(name, credit) },
                    { TidalCanvas.searchAlbum(name, credit) },
                    { CommunityCanvas.searchAlbum(name, credit) },
                ) { it.matches(name, credit, name) }
            } else {
                firstHit(
                    null,
                    { AppleMusicCanvas.searchAlbum(name, credit) },
                    { M8tecCanvas.searchAlbum(name, credit) },
                    { TidalCanvas.searchAlbum(name, credit) },
                    { CommunityCanvas.searchAlbum(name, credit) },
                    { if (AppSettings.disableSpotifyCanvas.value) null else SpotifyCanvas.searchAlbum(name, credit) },
                ) { it.matches(name, credit, name) }
            }
            CanvasResult(found)
        }.artwork
    }

    /** Provider settings are part of the question, not just the search order. */
    private fun cacheKey(
        base: String,
        spotifyFirst: Boolean,
        spotifyDisabled: Boolean,
        animated: Boolean,
        bitChord: Boolean,
    ): String = "$base|spotifyFirst=$spotifyFirst|spotifyDisabled=$spotifyDisabled" +
        "|animated=$animated|bitChord=$bitChord|m8tec=${AppSettings.m8tecCanvasUrl.value}"

    private suspend fun resolve(
        key: String,
        withAlbum: Boolean,
        excludeUrl: String? = null,
        bypassMissCache: Boolean = false,
        writeCache: Boolean = true,
        lookUp: suspend () -> CanvasResult,
    ): CanvasResult = lock.withLock {
        if (!bypassMissCache) {
            synchronized(cache) {
                cache[key]?.let {
                    if (it.reusable(withAlbum) &&
                        !(AppSettings.disableSpotifyCanvas.value && it.artwork?.source == CanvasSource.SPOTIFY)
                    ) {
                        return@withLock CanvasResult(
                            it.artwork,
                            if (it.artwork == null) it.miss else YoutubeHighlightCanvas.Miss.NONE,
                        )
                    }
                }
            }
        }
        val result = withContext(Dispatchers.IO) { lookUp() }
        val found = result.artwork
        if (AppSettings.disableSpotifyCanvas.value && found?.source == CanvasSource.SPOTIFY) {
            return@withLock CanvasResult(null)
        }
        // A switch flipped while the lookup was in flight: do not hand back a
        // clip that no longer belongs to the settings it was found under.
        if (found != null) {
            val belongs = if (found.source == CanvasSource.BITCHORD) {
                AppSettings.canvasEnabled.value
            } else {
                AppSettings.animatedCanvas.value
            }
            if (!belongs) return@withLock CanvasResult(null)
        }
        val miss = if (found == null) result.miss else YoutubeHighlightCanvas.Miss.NONE
        val ttlMs = if (found == null) missTtlFor(miss) else MISS_TTL_MS
        if (writeCache && excludeUrl == null) {
            synchronized(cache) { cache[key] = Entry(found, withAlbum, miss = miss, ttlMs = ttlMs) }
        }
        CanvasResult(found, miss)
    }

    /**
     * Whether this answer can stand in for a lookup made now.
     *
     * A hit is a hit — the album could only have confirmed it. A miss is only
     * good while it is recent: the lookup may have failed rather than found
     * nothing, and a track's canvas can appear later.
     */
    private fun Entry.reusable(withAlbumNow: Boolean): Boolean {
        if (artwork != null) return true
        // The album arriving turns the earlier provisional miss into a
        // different question: retry once, then this entry is final.
        if (withAlbumNow && !withAlbum) return false
        return missIsFresh(atMs, System.currentTimeMillis(), ttlMs)
    }

    /** Whether a cached miss should be asked again because the album just arrived. */
    internal fun missNeedsAlbumRetry(artwork: CanvasArtwork?, cachedWithAlbum: Boolean, albumNow: Boolean): Boolean =
        artwork == null && albumNow && !cachedWithAlbum

    /**
     * [Entry.reusable]'s rule for a miss, as a function of the two times, so
     * the five-minute window can be checked without waiting it out.
     */
    internal fun missIsFresh(atMs: Long, nowMs: Long, ttlMs: Long = MISS_TTL_MS): Boolean =
        nowMs - atMs < ttlMs

    /** How long a miss stands, by why the BitChord source gave up. */
    internal fun missTtlFor(miss: YoutubeHighlightCanvas.Miss): Long = when (miss) {
        YoutubeHighlightCanvas.Miss.NONE,
        YoutubeHighlightCanvas.Miss.STILL -> MISS_TTL_MS
        YoutubeHighlightCanvas.Miss.TIMEOUT,
        YoutubeHighlightCanvas.Miss.NETWORK,
        YoutubeHighlightCanvas.Miss.BLOCKED -> TRANSIENT_MISS_TTL_MS
    }

    /**
     * The first source that answers with something that survives [accept].
     *
     * Sources are passed unevaluated so each is only reached — and only paid
     * for — if the ones before it came up empty. One that throws is treated as
     * one that found nothing: none of these hosts are ours, and a missing
     * canvas is not worth surfacing as an error.
     */
    private suspend fun firstHit(
        excludeUrl: String?,
        vararg sources: suspend () -> CanvasArtwork?,
        accept: (CanvasArtwork) -> Boolean,
    ): CanvasArtwork? {
        for (source in sources) {
            // A failure is treated as an empty answer, but the cancellation of
            // the lookup is not: a source asked for a track that has been
            // skipped past must abandon its request, not report one.
            var found = try {
                source()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.d(TAG, "source failed: ${failure.message}")
                null
            } ?: continue
            if (excludeUrl != null && found.containsUrl(excludeUrl)) {
                val alternate = found.fallbackUrl?.takeIf { it.isNotBlank() && it != excludeUrl }
                if (alternate != null) {
                    found = found.copy(url = alternate, fallbackUrl = null, portraitUrl = null)
                } else {
                    continue
                }
            }
            // BitChord's own highlight is already the track that is playing: the
            // loop was found by video id, and its metadata is the raw YouTube
            // Music title that [String.cleaned] strips tags from before the
            // comparison — so asking [matches] here rejects our own clip.
            // Every other provider still has to match, because they answer a
            // free-text search and will happily hand back the wrong record.
            if (found.source != CanvasSource.BITCHORD && !accept(found)) {
                Log.d(TAG, "rejected '${found.title}' by '${found.artist}'")
                continue
            }
            return found
        }
        return null
    }

    private fun CanvasArtwork.containsUrl(url: String): Boolean =
        url == this.url || url == portraitUrl || url == fallbackUrl

    /**
     * YouTube Music titles carry packaging the catalogue services never see —
     * "| Official Video", bracketed tags, "(Lyrical)". Searching with it finds
     * nothing and matching against it rejects everything, so it comes off
     * before either. Same treatment as the lyrics lookup gives it.
     */
    private fun String.cleaned(): String = replace(NOISE, " ")
        .substringBefore(" | ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { this }

    private val NOISE = Regex(
        """\((?:from|official|lyrical|video|audio)[^)]*\)|\[[^]]*]|""" +
            """\b(?:official (?:video|audio|music video)|lyrical|full song|4k video)\b""",
        RegexOption.IGNORE_CASE,
    )
}
