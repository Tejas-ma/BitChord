package com.music.bitchord.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import javafx.animation.FadeTransition
import javafx.animation.PauseTransition
import javafx.application.Platform
import javafx.scene.Scene
import javafx.scene.image.Image
import javafx.scene.image.ImageView
import javafx.scene.layout.StackPane
import javafx.scene.media.Media
import javafx.scene.media.MediaPlayer
import javafx.scene.media.MediaView
import javafx.scene.paint.Color
import javafx.stage.Stage
import javafx.stage.StageStyle
import javafx.util.Duration
import java.awt.Window
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The desktop entrance: the landscape clip in a borderless JavaFX scene over the
 * window for about three seconds, muted, then disposed.
 *
 * A scene of its own rather than an embedded panel because `javafx-swing` (and
 * so `JFXPanel`) is not one of the JavaFX modules this app ships; the media
 * module is. The scene is placed exactly over the app window, so it reads as
 * one window, and it is gone before anyone can drag that window away.
 */
internal object DesktopEntrance {

    private const val BACKGROUND = "#071115"
    private const val FADE_FROM_MS = 3_100.0
    private const val FADE_MS = 250.0
    private const val POSTER_MS = 400.0
    private const val FIRST_FRAME_TIMEOUT_MS = 1_500.0

    private val played = AtomicBoolean(false)

    private fun log(message: String) = DesktopTrackLog.log("entrance: $message")

    fun launch(owner: Window) {
        if (!DesktopAppearanceSettings.startupAnimation.value) {
            log("skipped (setting off)")
            return
        }
        if (DesktopAppearanceSettings.reduceAnimation.value) {
            if (!played.compareAndSet(false, true)) return
            if (!DesktopPoTokenWebView.available) {
                log("skipped (JavaFX unavailable)")
                return
            }
            val poster = resourceFile("entrance/entrance_poster_landscape.png")
            if (poster == null) {
                log("skipped (no poster)")
                return
            }
            platform { showPoster(owner, poster) }
            return
        }
        if (!played.compareAndSet(false, true)) return
        if (!DesktopPoTokenWebView.available) {
            log("skipped (JavaFX unavailable)")
            return
        }
        val video = resourceFile("entrance/entrance_landscape.mp4")
        if (video == null) {
            log("skipped (no video)")
            return
        }
        platform { showVideo(owner, video) }
    }

    /** Compose hook: asks once, after the window has its first frame. */
    @Composable
    internal fun Overlay(owner: Window) {
        LaunchedEffect(owner) { launch(owner) }
    }

    private fun platform(block: () -> Unit) {
        runCatching { Platform.runLater(block) }
            .onFailure { log("skipped (JavaFX unavailable)") }
    }

    private fun showPoster(owner: Window, poster: File) {
        runCatching {
            log("start landscape")
            val stage = overlayStage(owner)
            val root = StackPane().apply { background = javafx.scene.layout.Background.fill(Color.web(BACKGROUND)) }
            val image = ImageView(Image(poster.toURI().toString()))
            image.isPreserveRatio = true
            image.fitWidthProperty().bind(root.widthProperty())
            image.fitHeightProperty().bind(root.heightProperty())
            root.children += image
            val scene = Scene(root, Color.web(BACKGROUND))
            scene.setOnKeyPressed { end(stage, null, null) }
            scene.setOnMouseClicked { end(stage, null, null) }
            stage.scene = scene
            stage.show()
            root.requestFocus()
            val hold = PauseTransition(Duration.millis(POSTER_MS))
            hold.setOnFinished {
                val fade = FadeTransition(Duration.millis(FADE_MS), root)
                fade.fromValue = 1.0
                fade.toValue = 0.0
                fade.setOnFinished { end(stage, null, null) }
                fade.play()
            }
            hold.play()
        }.onFailure {
            log("skipped (overlay failed)")
        }
    }

    private fun showVideo(owner: Window, video: File) {
        runCatching {
            log("start landscape")
            val stage = overlayStage(owner)
            val root = StackPane().apply { background = javafx.scene.layout.Background.fill(Color.web(BACKGROUND)) }
            val media = Media(video.toURI().toString())
            val player = MediaPlayer(media)
            player.isMute = true
            player.volume = 0.0
            player.cycleCount = 1
            val view = MediaView(player)
            view.isPreserveRatio = true
            view.fitWidthProperty().bind(root.widthProperty())
            view.fitHeightProperty().bind(root.heightProperty())
            root.children += view
            val scene = Scene(root, Color.web(BACKGROUND))
            scene.setOnKeyPressed { end(stage, player, video) }
            scene.setOnMouseClicked { end(stage, player, video) }
            stage.scene = scene
            stage.show()
            root.requestFocus()

            val firstFrame = AtomicBoolean(false)
            val fading = AtomicBoolean(false)
            fun startFade() {
                if (!fading.compareAndSet(false, true)) return
                val transition = FadeTransition(Duration.millis(FADE_MS), root)
                transition.fromValue = 1.0
                transition.toValue = 0.0
                transition.setOnFinished { log("done"); end(stage, player, video) }
                transition.play()
            }

            val timeout = PauseTransition(Duration.millis(FIRST_FRAME_TIMEOUT_MS))
            timeout.setOnFinished {
                if (!firstFrame.get() && !fading.get()) {
                    log("skipped (no first frame)")
                    end(stage, player, video)
                }
            }
            timeout.play()

            player.currentTimeProperty().addListener { _, _, now ->
                if (firstFrame.compareAndSet(false, true)) {
                    timeout.stop()
                    log("first frame ${now.toMillis().toLong()}")
                    val pause = PauseTransition(Duration.millis(FADE_FROM_MS))
                    pause.setOnFinished { startFade() }
                    pause.play()
                }
            }
            player.setOnEndOfMedia { startFade() }
            player.setOnError {
                log("skipped (playback failed)")
                end(stage, player, video)
            }
            player.play()
        }.onFailure {
            log("skipped (overlay failed)")
        }
    }

    private fun overlayStage(owner: Window): Stage {
        val stage = Stage(StageStyle.TRANSPARENT)
        val location = runCatching { owner.locationOnScreen }.getOrNull()
        val width = owner.width.coerceAtLeast(1)
        val height = owner.height.coerceAtLeast(1)
        stage.x = (location?.x ?: 0).toDouble()
        stage.y = (location?.y ?: 0).toDouble()
        stage.width = width.toDouble()
        stage.height = height.toDouble()
        stage.isAlwaysOnTop = false
        return stage
    }

    private fun end(stage: Stage, player: MediaPlayer?, file: File?) {
        runCatching { player?.stop() }
        runCatching { player?.dispose() }
        runCatching { stage.close() }
        runCatching { if (file != null) file.delete() }
    }

    /** JavaFX Media reads a URI, not a classpath entry, so the clip is unpacked once. */
    private fun resourceFile(name: String): File? = runCatching {
        val stream = DesktopEntrance::class.java.classLoader?.getResourceAsStream(name) ?: return null
        val file = Files.createTempFile("bitchord-entrance", name.substringAfterLast('.').let { ".$it" }).toFile()
        stream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
        file.deleteOnExit()
        file
    }.getOrNull()
}
