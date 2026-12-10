package com.music.bitchord.data.canvas.prism

import com.music.bitchord.data.canvas.ClipHttp
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * Prism's clip finder (plan-canvas 4.1): for a song, whether it gets a loop
 * from its music video and which ~8 seconds, without downloading or decoding
 * any of the video. The gate is stricter than video mode's, because a silent
 * wrong picture is worse than none; each "no" says why ([NoClip]).
 *
 * Network failures are thrown, not turned into a "no": the caller keeps the old
 * row and asks again later, rather than storing a week-long "no loop" over a
 * dropped connection. No storage in here: the caller stores the row.
 */
class ClipFinder(private val net: Net) {
    /** What the finder asks the network for; the app wires the real ones, tests pass fakes. */
    interface Net {
        /** The song's music video (YouTube's pairing, else a search), or null. */
        suspend fun findVideo(song: Song): String?
        /** Other videos that may be the song's music video, best first, none of [not]. */
        suspend fun otherVideos(song: Song, not: Set<String>): List<String> = emptyList()
        /** Videos the listener may pick from for the song. */
        suspend fun videoChoices(song: Song): List<VideoChoice> = emptyList()
        /** YouTube Music's own word for the video, as it says it ("MUSIC_VIDEO_TYPE_OMV"), or null. */
        suspend fun videoType(videoId: String): String?
        suspend fun player(videoId: String): PlayerInfo
        /** Every preview frame of [board]. */
        suspend fun frames(board: Storyboard): Frames
        suspend fun heatmap(videoId: String): Heatmap?
    }

    /** One video offered under "Pick another video": its id, its title and who posted it. */
    data class VideoChoice(val id: String, val title: String, val by: String)

    /** The videos offered for [song] under "Pick another video" (none the listener said "Not this video" to). */
    suspend fun choices(song: Song, old: ClipRow?): List<VideoChoice> =
        if (!ClipGate.isSong(song)) emptyList() else net.videoChoices(song).filter { it.id !in old?.rejected().orEmpty() }

    /**
     * The row for a video the listener picked themselves: its title and type are
     * theirs to judge, so only what can't make a loop refuses it.
     */
    suspend fun forVideo(
        song: Song, video: String, old: ClipRow?, height: Int, now: Long = System.currentTimeMillis(),
    ): ClipRow = tryVideo(net, song, video, old?.copy(picked = false), height, null, now, own = true).row
        .let { if (it.videoId != null) it.copy(picked = true) else it }

    /** A storyboard's frames, and how many bytes its sheets took. */
    class Frames(val grids: List<Grid>, val bytes: Long)

    /** A row, plus what it cost to find (diagnostics). */
    class Found(val row: ClipRow, val boardBytes: Long, val steps: String = "")

    /**
     * The network asked through a clock: how long each kind of request took,
     * added up. Requests made side by side each count their own time.
     */
    private class Timed(private val net: Net) : Net by net {
        private val took = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private suspend fun <T> time(name: String, ask: suspend () -> T): T {
            val t = System.nanoTime()
            try {
                return ask()
            } finally {
                took.merge(name, (System.nanoTime() - t) / 1_000_000, Long::plus)
            }
        }

        override suspend fun findVideo(song: Song) = time("video") { net.findVideo(song) }
        override suspend fun otherVideos(song: Song, not: Set<String>) = time("others") { net.otherVideos(song, not) }
        override suspend fun videoType(videoId: String) = time("type") { net.videoType(videoId) }
        override suspend fun player(videoId: String) = time("player") { net.player(videoId) }
        override suspend fun frames(board: Storyboard) = time("board") { net.frames(board) }
        override suspend fun heatmap(videoId: String) = time("heat") { net.heatmap(videoId) }
        fun steps(): String = ORDER.mapNotNull { k -> took[k]?.let { "$k $it ms" } }.joinToString(", ")

        companion object {
            val ORDER = listOf("video", "others", "type", "player", "board", "heat")
        }
    }

    /**
     * The row for [song]: a loop (unrefined, cut later from the stream [height]
     * lines tall) or the reason there is none. [chorusMs]: the song's best part,
     * in the video's time, if known.
     */
    suspend fun find(
        song: Song, old: ClipRow?, height: Int, chorusMs: Long? = null, now: Long = System.currentTimeMillis(),
    ): ClipRow = findWithCost(song, old, height, chorusMs, now).row

    suspend fun findWithCost(song: Song, old: ClipRow?, height: Int, chorusMs: Long?, now: Long): Found {
        val timed = Timed(net)
        val found = findOn(timed, song, old, height, chorusMs, now)
        return Found(found.row, found.boardBytes, timed.steps())
    }

    private suspend fun findOn(net: Net, song: Song, old: ClipRow?, height: Int, chorusMs: Long?, now: Long): Found {
        if (!ClipGate.isSong(song)) return Found(clipRow(song.videoId, null, NoClip.NOT_A_SONG, old, now), 0)
        val rejected = old?.rejected().orEmpty()
        // A part the listener picked: its video is asked first, so a new search can't take the part away.
        val picked = old?.takeIf { it.picked }?.videoId?.takeIf { it !in rejected && !song.isVideo }
        val first = picked?.let { tryVideo(net, song, it, old, height, chorusMs, now, own = true) }
        if (first != null && first.row.videoId != null) return first
        val bytes = first?.boardBytes ?: 0L
        val video = if (song.isVideo) song.videoId else net.findVideo(song)
        if (video == null) return Found(clipRow(song.videoId, null, NoClip.NO_VIDEO, old, now), bytes)
        if (video in rejected) return Found(clipRow(song.videoId, null, NoClip.REJECTED, old, now), bytes)
        // The search found the picked part's video again: it was just judged.
        if (first != null && video == picked) return first
        val tried = tryVideo(net, song, video, old, height, chorusMs, now)
        var spent = bytes + tried.boardBytes
        // The video YouTube gave is a lyric video, an audio upload or not official: the real one may be a search away.
        if (tried.row.videoId == null && tried.row.why in SEARCH_AGAIN && !song.isVideo) {
            val others = try {
                net.otherVideos(song, rejected + video)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            for (other in others.take(OTHER_VIDEOS)) {
                val next = tryVideo(net, song, other, old, height, chorusMs, now)
                spent += next.boardBytes
                if (next.row.videoId != null) return Found(next.row, spent)
            }
        }
        // No better video: the song's own, whatever it is called.
        if (tried.row.videoId == null && tried.row.why in SEARCH_AGAIN) {
            val asItIs = tryVideo(net, song, video, old, height, chorusMs, now, own = true)
            spent += asItIs.boardBytes
            return Found(asItIs.row, spent)
        }
        return Found(tried.row, spent)
    }

    /** One video through the gate (official, title, playable, not a still) and, if it passes, its window. */
    private suspend fun tryVideo(
        net: Net, song: Song, video: String, old: ClipRow?, height: Int, chorusMs: Long?, now: Long, own: Boolean = false,
    ): Found = coroutineScope {
        // The questions that need only the video's id are asked side by side, and each answer is
        // looked at in the same order as before, so the row is the same; a request whose answer
        // isn't needed is let go.
        val answer = async {
            try {
                Result.success(net.player(video))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        var heat: kotlinx.coroutines.Deferred<Heatmap?>? = null
        try {
            tryVideoWith(net, song, video, old, height, chorusMs, now, own, { answer.await().getOrThrow() }) { _ ->
                async {
                    try {
                        net.heatmap(video)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                }.also { heat = it }
            }
        } finally {
            answer.cancel(); heat?.cancel()
        }
    }

    private suspend fun tryVideoWith(
        net: Net, song: Song, video: String, old: ClipRow?, height: Int, chorusMs: Long?, now: Long, own: Boolean,
        player: suspend () -> PlayerInfo, heatFor: (Storyboard) -> kotlinx.coroutines.Deferred<Heatmap?>,
    ): Found {
        fun no(why: NoClip, type: String?, bytes: Long = 0) =
            Found(clipRow(song.videoId, null, why, old, now, videoType = type), bytes)
        val type = net.videoType(video)?.removePrefix(TYPE_PREFIX)
        // [own]: the song's own video, with no better one found: its type and title are not held against it.
        // A type the player answer doesn't name is unknown, not a rejection (BitChord's pairing already
        // resolves the music video's id, so silence here must not throw it away).
        if (!own && type != null && type != OFFICIAL) return no(NoClip.NOT_OFFICIAL, type)
        val info = player()
        if (!own && ClipGate.titleSays(song.title, info.title)) return no(NoClip.TITLE, type)
        if (!info.playable) return no(NoClip.RESTRICTED, type)
        val board = Storyboard.parse(info.storyboardSpec, info.lengthMs)
        // The "most replayed" curve comes beside the storyboard's sheets; it is only used for a video that moves.
        val heat = board?.let(heatFor)
        val frames = board?.let { net.frames(it) }
        val bytes = frames?.bytes ?: 0
        val length = maxOf(info.lengthMs, if (board != null && frames != null) frames.grids.size.toLong() * board.intervalMs else 0)
        // A video with no length and no frames: nothing to cut a loop from.
        if (length < FrameJudge.WINDOW_MS) return no(NoClip.NO_STREAM, type, bytes)
        val verdict = if (board == null || frames == null || frames.grids.size < MIN_FRAMES) {
            // No preview frames: nothing to judge by, so the middle of the video.
            FrameJudge.noFrames(length)
        } else {
            val bars = FrameJudge.bars(frames.grids)
            // The still check first: a still upload needs no "most replayed" curve.
            if (FrameJudge.isStill(frames.grids, bars)) return no(NoClip.STILL, type, bytes)
            // Without the curve the chorus or the middle decides: not worth failing the whole find over.
            val peak = heat?.await()?.let { HeatPeak.peakMs(it, length) }
            FrameJudge.judge(frames.grids, board.intervalMs, length, peak, chorusMs)
        }
        if (verdict !is FrameJudge.Verdict.Loop) return no(NoClip.STILL, type, bytes)
        val keep = old?.takeIf { it.picked && it.videoId == video && it.endMs > it.startMs }
        val clip = when {
            // The same part, already cut to its real frames at this height: nothing to redo.
            keep != null && keep.refined && keep.height == height -> keep.clip()!!
            keep != null -> VideoClip(video, keep.startMs, keep.endMs, height, verdict.cropX, verdict.bars)
            else -> VideoClip(video, verdict.startMs, verdict.endMs, height, verdict.cropX, verdict.bars)
        }
        val others = verdict.otherParts.filter { kotlin.math.abs(it - clip.startMs) >= FrameJudge.APART_MS }
        return Found(
            clipRow(song.videoId, clip, null, old, now, videoType = type, otherParts = others, picked = keep != null),
            bytes,
        )
    }

    companion object {
        private const val TYPE_PREFIX = "MUSIC_VIDEO_TYPE_"

        /** A first video refused for these is not the last word: another is searched for. */
        private val SEARCH_AGAIN = setOf(NoClip.TITLE.name, NoClip.NOT_OFFICIAL.name)
        private const val OTHER_VIDEOS = 2

        /** Fewer preview frames than this can't tell a still from a moving video. */
        private const val MIN_FRAMES = 8

        /** Storyboards are 0.21 MB at the median and 0.47 MB at most: more is not a storyboard. */
        private const val MAX_BOARD_BYTES = 2L * 1024 * 1024

        /**
         * Downloads [board]'s sheets and cuts them into grids. A sheet that
         * fails ends it: the frames so far are what there is (the still check
         * needs only a few). Only network errors are thrown.
         */
        suspend fun fetchFrames(http: ClipHttp, board: Storyboard, decoder: SheetDecoder): Frames =
            withContext(Dispatchers.IO) {
                val grids = ArrayList<Grid>(board.count)
                var bytes = 0L
                for (n in 0 until board.sheets) {
                    val response = http.get(board.sheetUrl(n), maxBytes = 512 * 1024) ?: break
                    if (response.status !in 200..299) break
                    bytes += response.bytes.size
                    val sheet = decoder.decode(response.bytes) ?: break
                    board.cut(sheet, n, grids)
                    if (bytes > MAX_BOARD_BYTES) break
                }
                Frames(grids, bytes)
            }
    }
}

/** What the visionOS player answer says about a video, for the gate and the storyboard. */
data class PlayerInfo(
    /** playabilityStatus.status: "OK", "LOGIN_REQUIRED", "UNPLAYABLE", "ERROR"… */
    val status: String,
    val title: String,
    val lengthMs: Long,
    val isPrivate: Boolean = false,
    /** A live stream (on now, or one with no length yet). */
    val isLive: Boolean = false,
    val storyboardSpec: String? = null,
) {
    val playable: Boolean get() = status == "OK" && !isPrivate && !isLive

    companion object {
        fun parse(res: JsonObject): PlayerInfo {
            val d = res.obj("videoDetails")
            val length = d.str("lengthSeconds")?.toLongOrNull() ?: 0L
            val live = d.str("isLive") == "true" || d.str("isLiveContent") == "true" && length <= 0
            val spec = (res.obj("storyboards").values.firstOrNull() as? JsonObject)?.str("spec")
            return PlayerInfo(
                status = res.str("playabilityStatus", "status") ?: "ERROR",
                title = d.str("title").orEmpty(),
                lengthMs = length * 1000,
                isPrivate = d.str("isPrivate") == "true",
                isLive = live,
                storyboardSpec = spec,
            )
        }
    }
}

/** The parts of the gate that need no network: is it a song at all, is the video official, what its title says. */
object ClipGate {
    /**
     * Podcasts, feed episodes, files on the phone, the listener's uploads and
     * live stations are never looked up. BitChord's [Song] has no episode or
     * live flag; a track with a local file is the one it can rule out cheaply.
     */
    fun isSong(song: Song): Boolean = song.videoId.isNotBlank() && song.localUri == null

    fun official(type: String?): Boolean = type?.removePrefix("MUSIC_VIDEO_TYPE_") == OFFICIAL

    /**
     * Whether a video's title says it is not the music video itself. A word that
     * is in the song's own title doesn't count. "Visualizer" is allowed: the
     * still check decides.
     */
    fun titleSays(songTitle: String, videoTitle: String, lyricsOk: Boolean = false): Boolean {
        val song = songTitle.lowercase()
        val video = videoTitle.lowercase()
        fun counts(r: Regex) = r.containsMatchIn(video) && !r.containsMatchIn(song)
        if (WORDS.any(::counts)) return true
        if (!lyricsOk && LYRIC_WORDS.any(::counts)) return true
        if (FULL_SONG.containsMatchIn(video) && !VIDEO.containsMatchIn(video) && !FULL_SONG.containsMatchIn(song)) return true
        return (if (lyricsOk) SCRIPT - LYRIC_SCRIPT else SCRIPT).any { it in video && it !in song }
    }

    /** As in MusicVideoMatch: a word only where it stands alone. */
    private fun words(vararg w: String) =
        w.map { Regex("(?<![\\p{L}\\p{N}])${Regex.escape(it)}(?![\\p{L}\\p{N}])") }

    private val WORDS = words(
        "audio", "karaoke", "chords", "performance", "live", "stage", "cover", "fancam", "fan cam",
        "recording", "jukebox", "bgm",
        "en vivo", "ao vivo", "en directo",
    )
    private val LYRIC_WORDS = words("lyric", "lyrics", "lyrical", "letra", "letras", "paroles", "testo")
    private val LYRIC_SCRIPT = setOf("가사", "歌詞", "歌词")
    private val FULL_SONG = words("full song").single()
    private val VIDEO = words("video").single()

    private val SCRIPT = listOf(
        "직캠", "무대", "가사", "라이브",
        "推しカメラ", "歌詞", "ライブ", "歌ってみた",
        "歌词", "现场", "翻唱",
    )
}
