package com.music.bitchord.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.rememberWindowState
import com.music.bitchord.data.model.ROW_ART_PX
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.awt.MouseInfo
import java.util.Locale

/**
 * The detachable mini player: a small always-on-top window that keeps the current track, its
 * read-along line and the transport within reach while the rest of the app is behind something
 * else.
 *
 * It lives in its own window, so it is drawn by its own Compose scene: the main window's player is
 * not visible and cannot be sampled. Its state is therefore pushed in by the shell
 * ([update] and the callbacks below) rather than read from the player's composition, and its
 * visibility is persisted so the widget comes back with the next launch.
 */
internal object DesktopMiniWidget {

    private const val VISIBLE_KEY = "mini_widget_visible"

    /** What the widget draws. A plain snapshot, so a new track is one assignment. */
    internal data class Snapshot(
        val title: String = "",
        val artist: String = "",
        val artworkUrl: String? = null,
        val isPlaying: Boolean = false,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val lyric: String? = null,
        val isVideo: Boolean = false,
    )

    private val _visible = MutableStateFlow(DesktopPersistence().boolean(VISIBLE_KEY, false))
    val visible: StateFlow<Boolean> = _visible

    private val _snapshot = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = _snapshot

    /** What the widget's buttons reach. Installed by the shell once. */
    var onPlayPause: () -> Unit = {}
    var onNext: () -> Unit = {}
    var onPrevious: () -> Unit = {}

    fun setVisible(value: Boolean) {
        DesktopPersistence().saveBoolean(VISIBLE_KEY, value)
        _visible.value = value
    }

    fun toggle() = setVisible(!_visible.value)

    fun update(snapshot: Snapshot) {
        _snapshot.value = snapshot
    }
}

/**
 * The mini player's window. Called from the application scope beside the main [Window], so it can
 * outlive the main window being minimized or hidden behind another app.
 */
@Composable
internal fun DesktopMiniWidgetWindow() {
    // Transparent windows are what let the rounded corners and the glass show the desktop through;
    // Linux without a compositor would paint the corners black, so there the pane stays solid.
    val transparent = DesktopWindowBackdrop.available
    Window(
        onCloseRequest = { DesktopMiniWidget.setVisible(false) },
        title = "BitChord mini player",
        state = rememberWindowState(
            size = DpSize(340.dp, 165.dp),
            position = WindowPosition(Alignment.BottomEnd),
        ),
        undecorated = true,
        transparent = transparent,
        alwaysOnTop = true,
        resizable = false,
    ) {
        window.background = if (transparent) java.awt.Color(0, 0, 0, 0) else java.awt.Color(0x14, 0x14, 0x16)
        window.contentPane.background = window.background
        (window.contentPane as? javax.swing.JComponent)?.isOpaque = !transparent
        DesktopMiniWidgetContent(transparent = transparent)
    }
}

@Composable
private fun WindowScope.DesktopMiniWidgetContent(transparent: Boolean) {
    val snapshot by DesktopMiniWidget.snapshot.collectAsState()
    // The widget is its own window and its own composition, but the look is global: it follows
    // the active .bitlook shape, colours and accent like the rest of the shell.
    val palette = DesktopThemeEngine.theme.palette
    val widgetShape = RoundedCornerShape(DesktopThemeEngine.theme.cornerRadius.coerceIn(10.dp, 24.dp))
    Box(
        Modifier
            .fillMaxSize()
            // The whole pane is the drag handle, except the controls, which take the press first.
            .clip(widgetShape)
            .background(
                Brush.verticalGradient(
                    listOf(palette.surface, palette.background),
                ),
            )
            .border(0.5.dp, palette.hairlineBorder, widgetShape)
            // The whole pane moves the window; the transport controls still take their own press.
            .widgetDrag(window)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WidgetBrand()
                        Spacer(Modifier.weight(1f))
                        WidgetIconButton(Icons.Rounded.Close, "Close mini player", 0.6f) {
                            DesktopMiniWidget.setVisible(false)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DesktopArtwork(
                            snapshot.artworkUrl,
                            Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)),
                            px = ROW_ART_PX,
                        )
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                snapshot.title.ifBlank { "Nothing playing" },
                                color = palette.onSurface,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                snapshot.artist.ifBlank { "BitChord" },
                                color = DesktopSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(5.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                WidgetIconButton(Icons.Rounded.SkipPrevious, "Previous", 0.85f) {
                                    DesktopMiniWidget.onPrevious()
                                }
                                Box(
                                    Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(palette.primaryAccent)
                                        .clickable { DesktopMiniWidget.onPlayPause() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        if (snapshot.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        if (snapshot.isPlaying) "Pause" else "Play",
                                        tint = palette.onAccent,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                                WidgetIconButton(Icons.Rounded.SkipNext, "Next", 0.85f) {
                                    DesktopMiniWidget.onNext()
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        snapshot.lyric?.takeIf { it.isNotBlank() }
                            ?: snapshot.title.takeIf { it.isNotBlank() }?.let { "♪ $it" }
                            ?: "Open BitChord to start listening",
                        color = palette.onSurface.copy(alpha = 0.78f),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    WidgetProgress(
                        positionMs = snapshot.positionMs,
                        durationMs = snapshot.durationMs,
                    )
                }
            }
        }
}


/** The wordmark, small enough to read as branding rather than as a label. */
@Composable
private fun WidgetBrand() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(12.dp)
                .drawBehind {
                    val bars = listOf(0.34f, 0.72f, 1f, 0.55f)
                    val barWidth = size.width / (bars.size * 2f + 1f)
                    bars.forEachIndexed { index, height ->
                        val x = barWidth * (index * 2 + 1)
                        drawRoundRect(
                            color = DesktopAccent,
                            topLeft = androidx.compose.ui.geometry.Offset(x, size.height * (1f - height) / 2f),
                            size = androidx.compose.ui.geometry.Size(barWidth, size.height * height),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f),
                        )
                    }
                },
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "BitChord",
            color = DesktopThemeEngine.theme.palette.onSurface.copy(alpha = 0.62f),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
        )
    }
}

@Composable
private fun WidgetIconButton(
    icon: ImageVector,
    description: String,
    alpha: Float,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(26.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            description,
            tint = DesktopThemeEngine.theme.palette.onSurface.copy(alpha = alpha),
            modifier = Modifier.size(17.dp),
        )
    }
}

/** A hairline bar with elapsed and remaining either side, as the full player draws it. */
@Composable
private fun WidgetProgress(positionMs: Long, durationMs: Long) {
    val fraction = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            elapsedText(positionMs),
            color = DesktopSecondary,
            fontSize = 9.sp,
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .weight(1f)
                .height(3.dp)
                .clip(CircleShape)
                .background(DesktopThemeEngine.theme.palette.onSurface.copy(alpha = 0.18f))
                .drawBehind {
                    drawRect(
                        color = DesktopThemeEngine.theme.palette.primaryAccent.copy(alpha = 0.82f),
                        size = androidx.compose.ui.geometry.Size(size.width * fraction, size.height),
                    )
                },
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "-" + elapsedText((durationMs - positionMs).coerceAtLeast(0L)),
            color = DesktopSecondary,
            fontSize = 9.sp,
        )
    }
}

/**
 * Moves the widget's window from the pointer.
 *
 * Compose 1.12 has no `WindowDraggableArea`, and this window is borderless, so the drag is done
 * against AWT directly — the same fallback the main window's caption uses when its native frame
 * bridge is unavailable. It works on every desktop, which a platform-specific bridge would not.
 */
private fun Modifier.widgetDrag(window: java.awt.Window): Modifier = pointerInput(window) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val windowAtStart = window.location
        val pointerAtStart = MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
        drag(down.id) {
            val pointer = MouseInfo.getPointerInfo()?.location ?: return@drag
            window.setLocation(
                windowAtStart.x + pointer.x - pointerAtStart.x,
                windowAtStart.y + pointer.y - pointerAtStart.y,
            )
        }
    }
}

private fun elapsedText(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    return String.format(Locale.ROOT, "%d:%02d", total / 60, total % 60)
}
