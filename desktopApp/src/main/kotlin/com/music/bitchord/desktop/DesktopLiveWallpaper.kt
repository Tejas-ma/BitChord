package com.music.bitchord.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.music.bitchord.data.model.Song
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.WString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Color
import java.awt.Graphics2D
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
 * The cover is composed into a screen-shaped picture once per artwork and
 * written to the app's cache, then handed to whichever system owns the desktop:
 * `SystemParametersInfoW` on Windows, `System Events` on macOS and `gsettings`
 * (with `feh` as a fallback) on Linux. Every step runs off the UI thread, every
 * failure is swallowed, and nothing here is reachable unless the listener turned
 * the setting on — an app that cannot set the wallpaper on a given desktop must
 * still play music.
 */
internal object DesktopLiveWallpaper {

    private const val DEBOUNCE_MS = 850L
    private const val MAX_EDGE_PX = 2_560
    private const val FILE_NAME = "live-media-cover.jpg"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null

    @Volatile
    private var appliedKey: String? = null

    fun request(song: Song) {
        val key = song.thumbnailUrl ?: song.localUri ?: song.videoId
        if (key == appliedKey) return
        pending?.cancel()
        pending = scope.launch {
            delay(DEBOUNCE_MS)
            apply(song.thumbnailUrl ?: song.localUri, key)
        }
    }

    fun reset() {
        pending?.cancel()
        pending = null
        appliedKey = null
    }

    private fun apply(artwork: String?, key: String) {
        if (artwork.isNullOrBlank()) return
        val image = load(artwork) ?: return
        val file = save(compose(image)) ?: return
        if (!setSystemWallpaper(file)) return
        appliedKey = key
    }

    private fun load(artwork: String): BufferedImage? = runCatching {
        val stream = when {
            artwork.startsWith("http://", ignoreCase = true) ||
                artwork.startsWith("https://", ignoreCase = true) -> URI.create(artwork).toURL().openStream()

            artwork.startsWith("file:", ignoreCase = true) -> Files.newInputStream(Path.of(URI.create(artwork)))

            else -> Files.newInputStream(Path.of(artwork))
        }
        stream.use { ImageIO.read(it) }
    }.getOrNull()

    /**
     * A square sleeve on a widescreen panel: its blurred self fills the frame
     * and the picture sits centred, rounded, at a comfortable size. Stretching
     * the square to the screen is the alternative, and it ruins the artwork.
     */
    private fun compose(source: BufferedImage): BufferedImage {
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
            val top = (height - side) / 2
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
        } finally {
            g.dispose()
        }
        return target
    }

    private fun save(image: BufferedImage): File? = runCatching {
        val dir = DesktopDirectories.ensure(DesktopDirectories.cache.resolve("wallpaper"))
        val file = dir.resolve(FILE_NAME).toFile()
        ImageIO.write(image, "jpg", file)
        file.takeIf { it.length() > 0 }
    }.getOrNull()

    private fun setSystemWallpaper(file: File): Boolean = runCatching {
        val path = file.absolutePath
        when {
            DesktopPlatform.isWindows -> setWindows(path)
            DesktopPlatform.isMac -> setMac(path)
            DesktopPlatform.isLinux -> setLinux(path)
            else -> false
        }
    }.getOrDefault(false)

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
        val uri = "file://$path"
        val gnome = command(listOf("gsettings", "set", "org.gnome.desktop.background", "picture-uri", uri))
        // Older GNOME has no dark variant; a failure there must not undo the light one.
        if (gnome) {
            command(listOf("gsettings", "set", "org.gnome.desktop.background", "picture-uri-dark", uri))
            return true
        }
        // KDE, XFCE and bare window managers: feh covers the plainest case, and
        // qdbus the KDE one; either failing leaves the wallpaper as it was.
        return command(listOf("feh", "--bg-fill", path)) ||
            command(listOf("qdbus", "org.kde.plasmashell", "/PlasmaShell", "org.kde.PlasmaShell.evaluateScript",
                "var allDesktops = desktops(); for (var i = 0; i < allDesktops.length; i++) { allDesktops[i].wallpaperPlugin = \"org.kde.image\"; allDesktops[i].currentConfigGroup = [\"Wallpaper\", \"org.kde.image\", \"General\"]; allDesktops[i].writeConfig(\"Image\", \"$path\"); }"))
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
}

/**
 * Watches the playing track and hands cover changes to [DesktopLiveWallpaper].
 * Keyed on the artwork, so the same sleeve is never written twice, and cancels
 * when the setting is off.
 */
@Composable
internal fun DesktopLiveWallpaperEffect(song: Song?) {
    val enabled by DesktopAppearanceSettings.liveMediaCoverEnabled.collectAsState()
    LaunchedEffect(enabled, song?.thumbnailUrl, song?.localUri, song?.videoId) {
        if (!enabled) {
            DesktopLiveWallpaper.reset()
            return@LaunchedEffect
        }
        song?.let { DesktopLiveWallpaper.request(it) }
    }
}
