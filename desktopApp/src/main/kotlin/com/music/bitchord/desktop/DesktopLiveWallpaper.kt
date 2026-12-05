package com.music.bitchord.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.PlaybackPosition
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.WString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.math.min

/**
 * Follows the playing track with the desktop wallpaper while "Live media cover"
 * is on.
 *
 * The cover is composed into a screen-shaped picture once per artwork (and per
 * lyric line, when live lyrics is on) and written to the app's cache, then handed
 * to whichever system owns the desktop: `SystemParametersInfoW` on Windows,
 * `System Events` on macOS and `gsettings` (with `feh` as a fallback) on Linux.
 * Every step runs off the UI thread, every failure is swallowed, and nothing here
 * is reachable unless the listener turned the setting on — an app that cannot set
 * the wallpaper on a given desktop must still play music.
 *
 * The wallpaper that was there before the first cover was painted is written
 * down once and put back when the feature is switched off; a desktop that
 * refuses to report or restore it simply keeps whatever it has.
 */
internal object DesktopLiveWallpaper {

    private const val DEBOUNCE_MS = 850L
    private const val LINE_DEBOUNCE_MS = 90L
    private const val MAX_EDGE_PX = 2_560
    private const val FILE_NAME = "live-media-cover.jpg"

    private const val KEY_ORIGINAL = "live_cover_original_wallpaper"
    private const val KEY_ORIGINAL_SAVED = "live_cover_original_wallpaper_saved"
    private const val CROSSFADE_STEPS = 4
    private const val CROSSFADE_FRAME_MS = 120L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null

    @Volatile
    private var appliedKey: String? = null

    private var cachedArtwork: String? = null
    private var cachedImage: BufferedImage? = null

    /** The last full panel written, so the next track can fade from it. */
    private var lastImage: BufferedImage? = null
    private var lastArtwork: String? = null

    fun request(song: Song, line: String?, urgent: Boolean = false) {
        val artwork = song.thumbnailUrl ?: song.localUri ?: return
        val key = "$artwork|$line"
        if (key == appliedKey) return
        pending?.cancel()
        pending = scope.launch {
            delay(if (urgent) LINE_DEBOUNCE_MS else DEBOUNCE_MS)
            apply(artwork, key, line)
        }
    }

    fun reset() {
        pending?.cancel()
        pending = null
        appliedKey = null
    }

    /** Puts the original wallpaper back; does nothing if this feature never painted. */
    fun restore() {
        pending?.cancel()
        pending = null
        appliedKey = null
        lastImage = null
        lastArtwork = null
        scope.launch { restoreOriginal() }
    }

    private suspend fun apply(artwork: String, key: String, line: String?) {
        ensureOriginalSaved()
        val image = load(artwork) ?: return
        val next = compose(image, line)
        val previous = lastImage
        val blend = previous != null &&
            lastArtwork != artwork &&
            previous.width == next.width &&
            previous.height == next.height
        val written = if (blend) {
            crossfade(previous, next)
        } else {
            save(next)?.let(::setSystemWallpaper) ?: false
        }
        if (!written) return
        appliedKey = key
        lastImage = next
        lastArtwork = artwork
    }

    /**
     * Four intermediate panels from the outgoing sleeve to the incoming one. A
     * desktop only accepts a wallpaper by file path, so each blend is encoded
     * and handed over in turn; a newer skip cancels this one at its next delay.
     */
    private suspend fun crossfade(from: BufferedImage, to: BufferedImage): Boolean {
        for (step in 1..CROSSFADE_STEPS) {
            val progress = step.toFloat() / CROSSFADE_STEPS
            val frame = BufferedImage(to.width, to.height, BufferedImage.TYPE_INT_RGB)
            val g = frame.createGraphics()
            try {
                g.drawImage(to, 0, 0, null)
                g.composite = AlphaComposite.getInstance(
                    AlphaComposite.SRC_OVER,
                    (1f - progress).coerceIn(0f, 1f),
                )
                g.drawImage(from, 0, 0, null)
            } finally {
                g.dispose()
            }
            val file = save(frame) ?: return false
            if (!setSystemWallpaper(file)) return false
            if (step < CROSSFADE_STEPS) delay(CROSSFADE_FRAME_MS)
        }
        return true
    }

    private fun load(artwork: String): BufferedImage? {
        cachedImage?.let { if (cachedArtwork == artwork) return it }
        val image = runCatching {
            val stream = when {
                artwork.startsWith("http://", ignoreCase = true) ||
                    artwork.startsWith("https://", ignoreCase = true) -> URI.create(artwork).toURL().openStream()

                artwork.startsWith("file:", ignoreCase = true) -> Files.newInputStream(Path.of(URI.create(artwork)))

                else -> Files.newInputStream(Path.of(artwork))
            }
            stream.use { ImageIO.read(it) }
        }.getOrNull() ?: return null
        cachedImage = image
        cachedArtwork = artwork
        return image
    }

    /**
     * A square sleeve on a widescreen panel: its blurred self fills the frame
     * and the picture sits centred, rounded, at a comfortable size. With live
     * lyrics on, the current line sits directly below it in the player's own
     * one-line presentation. Stretching the square to the screen is the
     * alternative, and it ruins the artwork.
     */
    private fun compose(source: BufferedImage, line: String?): BufferedImage {
        val screen = runCatching {
            if (GraphicsEnvironment.isHeadless()) null else java.awt.Toolkit.getDefaultToolkit().screenSize
        }.getOrNull()
        val ratio = if (screen != null && screen.width > 0) {
            screen.height.toFloat() / screen.width
        } else {
            9f / 16f
        }
        val width = min(screen?.width?.takeIf { it > 0 } ?: 1920, MAX_EDGE_PX)
        val height = (width * ratio).toInt().coerceIn(1, MAX_EDGE_PX)

        val target = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = target.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            // Downscale then upscale is a soft, cheap blur for a backdrop.
            val tiny = BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB)
            tiny.createGraphics().apply {
                drawImage(source, 0, 0, 32, 32, null)
                dispose()
            }
            g.drawImage(tiny, 0, 0, width, height, null)
            g.color = Color(0, 0, 0, 110)
            g.fillRect(0, 0, width, height)

            val side = (min(width, height) * 0.78f).toInt()
            val left = (width - side) / 2
            val fontSize = (side * 0.045f).toInt().coerceAtLeast(14)
            val lineGap = (side * 0.075f).toInt()
            val blockShift = if (!line.isNullOrBlank()) (fontSize + lineGap) / 2 else 0
            val top = (height - side) / 2 - blockShift
            val radius = (side * 0.055f).toInt().coerceAtLeast(4)
            val shape = RoundRectangle2D.Float(
                left.toFloat(), top.toFloat(), side.toFloat(), side.toFloat(),
                radius.toFloat(), radius.toFloat(),
            )
            val previous = g.clip
            g.clip = shape
            g.drawImage(source, left, top, side, side, null)
            g.clip = previous

            g.color = Color(255, 255, 255, 51)
            g.draw(shape)

            if (!line.isNullOrBlank()) {
                // A dedicated strip below the 1:1 card, as on the phone: the
                // cover itself is never repainted for a lyric change.
                drawLyricsBox(g, line, width, width / 2, top + side + lineGap, fontSize)
            }
        } finally {
            g.dispose()
        }
        return target
    }

    /**
     * The lyric strip under the cover: a soft rounded box with `♪` on the left
     * and `›` on the right, around the player's bold one-line presentation.
     */
    private fun drawLyricsBox(
        g: java.awt.Graphics2D,
        text: String,
        panelWidth: Int,
        centerX: Int,
        top: Int,
        size: Int,
    ) {
        val boxHeight = (size * 2.3f).toInt().coerceAtLeast(30)
        val boxWidth = (panelWidth * 0.46f).toInt()
        val left = centerX - boxWidth / 2
        val radius = (boxHeight * 0.42f).toInt()
        val previous = g.color
        g.color = Color(16, 16, 20, 150)
        g.fill(RoundRectangle2D.Float(left.toFloat(), top.toFloat(), boxWidth.toFloat(), boxHeight.toFloat(), radius.toFloat(), radius.toFloat()))
        g.color = Color(255, 255, 255, 46)
        g.draw(RoundRectangle2D.Float(left.toFloat(), top.toFloat(), boxWidth.toFloat(), boxHeight.toFloat(), radius.toFloat(), radius.toFloat()))
        g.color = previous

        val glyphSize = (boxHeight * 0.42f).toInt().coerceAtLeast(12)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, glyphSize)
        g.color = Color(255, 255, 255, 190)
        g.drawString("\u266A", left + boxHeight / 3, top + boxHeight / 2 + glyphSize / 3)
        val arrow = "\u203A"
        g.drawString(arrow, left + boxWidth - boxHeight / 3 - g.fontMetrics.stringWidth(arrow), top + boxHeight / 2 + glyphSize / 3)

        g.font = Font(Font.SANS_SERIF, Font.BOLD, size)
        val metrics = g.fontMetrics
        val maxWidth = (boxWidth - boxHeight * 1.4f).toInt().coerceAtLeast(40)
        val fitted = fitLine(g, metrics, text, maxWidth)
        val textWidth = metrics.stringWidth(fitted)
        val baseline = top + boxHeight / 2 + size / 3
        g.color = Color(0, 0, 0, 150)
        g.drawString(fitted, centerX - textWidth / 2 + 1, baseline + 2)
        g.color = Color(255, 255, 255, 242)
        g.drawString(fitted, centerX - textWidth / 2, baseline)
    }

    /** The player's one-line strip: bold, white, ellipsised, with a soft shadow. */
    private fun drawLyricLine(
        g: java.awt.Graphics2D,
        text: String,
        panelWidth: Int,
        centerX: Int,
        baseline: Int,
        size: Int,
    ) {
        g.font = Font(Font.SANS_SERIF, Font.BOLD, size)
        val metrics = g.fontMetrics
        val maxWidth = (panelWidth * 0.86f).toInt()
        val fitted = fitLine(g, metrics, text, maxWidth)
        val textWidth = metrics.stringWidth(fitted)
        // A shadow keeps the line legible over a pale sleeve.
        g.color = Color(0, 0, 0, 150)
        g.drawString(fitted, centerX - textWidth / 2 + 1, baseline + 2)
        g.color = Color(255, 255, 255, 242)
        g.drawString(fitted, centerX - textWidth / 2, baseline)
    }

    private fun fitLine(g: java.awt.Graphics2D, metrics: java.awt.FontMetrics, text: String, maxWidth: Int): String {
        if (metrics.stringWidth(text) <= maxWidth) return text
        val ellipsis = "\u2026"
        val available = maxWidth - metrics.stringWidth(ellipsis)
        if (available <= 0) return ellipsis
        var count = text.length
        while (count > 1 && metrics.stringWidth(text.substring(0, count)) > available) count--
        return text.substring(0, count).trimEnd() + ellipsis
    }

    private fun save(image: BufferedImage): File? = runCatching {
        val dir = DesktopDirectories.ensure(DesktopDirectories.cache.resolve("wallpaper"))
        val file = dir.resolve(FILE_NAME).toFile()
        ImageIO.write(image, "jpg", file)
        file.takeIf { it.length() > 0 }
    }.getOrNull()

    private fun setSystemWallpaper(file: File): Boolean = runCatching {
        setWallpaper(file.absolutePath)
    }.getOrDefault(false)

    private fun setWallpaper(path: String): Boolean = when {
        DesktopPlatform.isWindows -> setWindows(path)
        DesktopPlatform.isMac -> setMac(path)
        DesktopPlatform.isLinux -> setLinux(path)
        else -> false
    }

    // ---- Original wallpaper backup -------------------------------------------------

    private fun persistence() = DesktopPersistence()

    private fun ensureOriginalSaved() {
        val store = persistence()
        if (store.boolean(KEY_ORIGINAL_SAVED, false)) return
        val original = runCatching { readCurrentWallpaper() }.getOrNull().orEmpty()
        store.saveString(KEY_ORIGINAL, original)
        store.saveBoolean(KEY_ORIGINAL_SAVED, true)
    }

    private fun restoreOriginal() {
        val store = persistence()
        if (!store.boolean(KEY_ORIGINAL_SAVED, false)) return
        val original = store.string(KEY_ORIGINAL).trim()
        if (original.isNotBlank()) {
            runCatching { setWallpaper(normalizePath(original)) }
        }
        // A desktop that refuses to restore keeps no stale plan: the next enable
        // captures whatever is on screen then.
        store.saveBoolean(KEY_ORIGINAL_SAVED, false)
        store.saveString(KEY_ORIGINAL, "")
    }

    private fun normalizePath(value: String): String =
        if (value.startsWith("file:", ignoreCase = true)) {
            runCatching { Path.of(URI.create(value)).toString() }.getOrDefault(value)
        } else {
            value
        }

    private fun readCurrentWallpaper(): String? = when {
        DesktopPlatform.isWindows -> readWindows()
        DesktopPlatform.isMac -> commandOutput(
            listOf(
                "osascript", "-e",
                "tell application \"System Events\" to get picture of every desktop",
            ),
        )?.substringBefore(',')?.trim()?.takeIf { it.isNotBlank() }

        DesktopPlatform.isLinux -> readLinux()
        else -> null
    }

    private fun readWindows(): String? = runCatching {
        val user32 = Native.load("user32", User32Get::class.java)
        val buffer = Memory(32_768L)
        // SPI_GETDESKWALLPAPER, with SPIF_UPDATEINIFILE left off for a read.
        if (!user32.SystemParametersInfoW(0x0073, 32_768, buffer, 0)) return null
        buffer.getWideString(0).takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun readLinux(): String? = commandOutput(
        listOf("gsettings", "get", "org.gnome.desktop.background", "picture-uri"),
    )?.trim()?.trim('\'')?.takeIf { it.isNotBlank() && it != "''" }

    private fun commandOutput(args: List<String>): String? = runCatching {
        val process = ProcessBuilder(args)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        if (process.waitFor(15, TimeUnit.SECONDS) && process.exitValue() == 0) text else null
    }.getOrNull()

    private fun setWindows(path: String): Boolean {
        val user32 = Native.load("user32", User32::class.java)
        // SPI_SETDESKWALLPAPER, SPIF_UPDATEINIFILE or SPIF_SENDCHANGE.
        return user32.SystemParametersInfoW(0x0014, 0, WString(path), 0x01 or 0x02)
    }

    private fun setMac(path: String): Boolean {
        val script = "tell application \"System Events\" to set picture of every desktop to POSIX file \"$path\""
        return command(listOf("osascript", "-e", script))
    }

    private fun setLinux(path: String): Boolean {
        val uri = if (path.startsWith("file:", ignoreCase = true)) path else "file://$path"
        val gnome = command(listOf("gsettings", "set", "org.gnome.desktop.background", "picture-uri", uri))
        // Older GNOME has no dark variant; a failure there must not undo the light one.
        if (gnome) {
            command(listOf("gsettings", "set", "org.gnome.desktop.background", "picture-uri-dark", uri))
            return true
        }
        // KDE, XFCE and bare window managers: feh covers the plainest case, and
        // qdbus the KDE one; either failing leaves the wallpaper as it was.
        return command(listOf("feh", "--bg-fill", path)) ||
            command(
                listOf(
                    "qdbus", "org.kde.plasmashell", "/PlasmaShell", "org.kde.PlasmaShell.evaluateScript",
                    "var allDesktops = desktops(); for (var i = 0; i < allDesktops.length; i++) { allDesktops[i].wallpaperPlugin = \"org.kde.image\"; allDesktops[i].currentConfigGroup = [\"Wallpaper\", \"org.kde.image\", \"General\"]; allDesktops[i].writeConfig(\"Image\", \"$path\"); }",
                ),
            )
    }

    private fun command(args: List<String>): Boolean = runCatching {
        val process = ProcessBuilder(args)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        process.waitFor(15, TimeUnit.SECONDS) && process.exitValue() == 0
    }.getOrDefault(false)

    private interface User32 : Library {
        fun SystemParametersInfoW(uAction: Int, uParam: Int, lpvParam: WString?, fuWinIni: Int): Boolean
    }

    private interface User32Get : Library {
        fun SystemParametersInfoW(uAction: Int, uParam: Int, lpvParam: Memory?, fuWinIni: Int): Boolean
    }
}

/**
 * Watches the playing track and hands cover and lyric changes to
 * [DesktopLiveWallpaper]. Keyed on the artwork (and lyric line), so the same
 * sleeve is never written twice, and cancels when the setting is off.
 */
@Composable
internal fun DesktopLiveWallpaperEffect(
    song: Song?,
    lyrics: DesktopLyrics? = null,
    position: PlaybackPosition? = null,
) {
    val enabled by DesktopAppearanceSettings.liveMediaCoverEnabled.collectAsState()
    val showLyrics by DesktopAppearanceSettings.liveCoverLyricsEnabled.collectAsState()
    val offsetMs by DesktopPlayerSettings.lyricsOffsetMs.collectAsState()
    LaunchedEffect(
        enabled,
        showLyrics,
        song?.videoId,
        song?.thumbnailUrl,
        song?.localUri,
        lyrics,
        offsetMs,
    ) {
        if (!enabled) {
            DesktopLiveWallpaper.restore()
            return@LaunchedEffect
        }
        val current = song ?: return@LaunchedEffect
        if (!showLyrics) {
            DesktopLiveWallpaper.request(current, line = null)
            return@LaunchedEffect
        }
        // Positive offsets delay the words; subtracting here keeps the static
        // painter on the same clock as the player's lyric strip.
        snapshotFlow {
            displayedLiveLine(current, lyrics?.lines, (position?.positionMs ?: 0L) - offsetMs)
        }
            .distinctUntilChanged()
            .collect { line -> DesktopLiveWallpaper.request(current, line, urgent = true) }
    }
}

/**
 * The line live lyrics puts under the cover. With no synced lyrics the track's
 * own credits are shown quietly; a gap inside a track with lyrics omits it.
 */
internal fun displayedLiveLine(
    song: Song,
    lyrics: List<LyricLine>?,
    positionMs: Long,
): String? {
    val usable = lyrics.orEmpty().filter { it.timeMs >= 0L && it.text.isNotBlank() }
    if (usable.isEmpty()) {
        return song.artist.takeIf { it.isNotBlank() }
            ?.let { "${song.title} \u2014 $it" }
            ?: song.title.takeIf { it.isNotBlank() }
    }
    return usable.lastOrNull { it.timeMs <= positionMs && !it.isGap }?.text?.takeIf { it.isNotBlank() }
}
