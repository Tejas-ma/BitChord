package com.music.bitchord.desktop

import com.music.bitchord.data.canvas.ClipHttp
import com.music.bitchord.data.canvas.HighlightLoop
import com.music.bitchord.data.canvas.discover.DecodedImage
import com.music.bitchord.data.canvas.discover.StoryboardDecoder
import com.music.bitchord.data.canvas.fetch.ClipFetcher
import com.music.bitchord.data.canvas.policy.CanvasPolicy
import com.music.bitchord.data.canvas.policy.CanvasPolicyInput
import com.music.bitchord.data.canvas.store.ClipRepository
import com.music.bitchord.data.innertube.InnerTubeXResolver
import com.music.bitchord.data.model.Song
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/**
 * The desktop's last animated-cover provider: a ~15s highlight cut from the
 * track's official music video.
 *
 * The pipeline itself lives in `:shared` and is the same code the phone runs.
 * This object contributes the desktop's parts: `ImageIO` as the storyboard
 * decoder, the XDG/AppData cache directory, InnerTubeX for a video-only
 * stream, and the app's Reduce Motion flag. It is asked only after Apple,
 * Spotify, Tidal and the community index have all come up empty.
 */
internal object DesktopYoutubeCanvas {

    private val decoder = StoryboardDecoder { bytes ->
        runCatching {
            val image = ImageIO.read(ByteArrayInputStream(bytes)) ?: return@runCatching null
            val width = image.width
            val height = image.height
            if (width <= 0 || height <= 0) return@runCatching null
            DecodedImage(width, height, image.getRGB(0, 0, width, height, null, 0, width))
        }.getOrNull()
    }

    private val loop: HighlightLoop by lazy {
        val directory = DesktopDirectories.ensure(DesktopDirectories.cache.resolve("canvas-highlight"))
        HighlightLoop(
            repository = ClipRepository(directory.toFile()),
            decoder = decoder,
            http = com.music.bitchord.data.canvas.OkHttpClipHttp,
            streamFor = { videoId ->
                runCatching { InnerTubeXResolver.extractVideo(videoId, maxHeight = 480) }
                    .getOrNull()
                    ?.let { stream ->
                        ClipFetcher.VideoSource(stream.url, stream.headers)
                    }
            },
            log = { message -> DesktopTrackLog.log(message) },
        )
    }

    /** The highlight loop for [song], or null. Never throws. */
    suspend fun lookup(song: Song): DesktopCanvasArtwork? {
        if (!VIDEO_ID.matches(song.videoId)) return null
        if (!allowed()) return null
        val clip = loop.find(song.videoId) ?: return null
        val file = clip.file ?: return null
        return DesktopCanvasArtwork(
            url = file.toURI().toString(),
            title = song.title,
            artist = song.artist,
            album = song.albumName,
            source = DesktopCanvasSource.BITCHORD,
        )
    }

    /** Warms an upcoming track's clip; the caller owns the settle delay. */
    suspend fun prefetch(song: Song) {
        if (!VIDEO_ID.matches(song.videoId) || !allowed()) return
        loop.prefetch(song.videoId)
    }

    private fun allowed(): Boolean = CanvasPolicy.allows(
        CanvasPolicyInput(
            canvasEnabled = DesktopAppearanceSettings.canvasEnabled.value,
            reduceMotion = DesktopAppearanceSettings.reduceAnimation.value,
            powerSaver = DesktopCanvasPower.isLowPower,
            // The desktop resolves clips for the player and the album page,
            // both of which are mounted only while the window is composed.
            foreground = true,
            visible = true,
            validSong = true,
            online = true,
            unmetered = true,
            mobileDataOptIn = true,
            dataSaver = false,
        ),
    )

    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
}

/**
 * Whether the machine is running low enough that a looping video should stop.
 *
 * Linux exposes this without a dependency (`/sys/class/power_supply`); macOS
 * and Windows have no equivalent reachable from the JVM without a native
 * library, so they report "not low" and rely on Reduce Motion instead of
 * pretending to know.
 */
internal object DesktopCanvasPower {

    /** Re-read at most once a minute: this is checked from the render path. */
    @Volatile private var checkedAtMs = 0L
    @Volatile private var low = false

    val isLowPower: Boolean
        get() {
            val now = System.currentTimeMillis()
            if (now - checkedAtMs < 60_000) return low
            checkedAtMs = now
            low = read()
            return low
        }

    private fun read(): Boolean {
        if (!System.getProperty("os.name").orEmpty().startsWith("Linux", ignoreCase = true)) return false
        val supplies = java.io.File("/sys/class/power_supply").listFiles() ?: return false
        val battery = supplies.firstOrNull { it.name.startsWith("BAT") } ?: return false
        val capacity = java.io.File(battery, "capacity").takeIf { it.isFile }
            ?.let { runCatching { it.readText().trim().toIntOrNull() }.getOrNull() }
            ?: return false
        val onBattery = java.io.File(battery, "status").takeIf { it.isFile }
            ?.let { runCatching { it.readText().trim().equals("Discharging", ignoreCase = true) }.getOrDefault(false) }
            ?: false
        return onBattery && capacity <= 15
    }
}
