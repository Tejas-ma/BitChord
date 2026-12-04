package com.music.bitchord.desktop

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The animated layer a Live Theme draws behind the pages.
 *
 * Motion is deliberately slow and low-contrast: it sits under every page, so it must never
 * compete with text. Two things stop it costing anything while nobody is looking —
 * [LocalWindowInfo] reports focus, and an unfocused window composes no infinite transition
 * at all (rather than animating behind another app), and a theme with
 * [BitLookLive.reactToPlayback] only reaches full intensity while audio is playing.
 */
@Composable
internal fun DesktopLiveBackdrop(
    theme: BitLookTheme,
    playing: Boolean,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
) {
    if (!theme.isLive) return
    val live = theme.live
    val colors = remember(theme.id, theme.live) { theme.livePalette() }
    val focused = LocalWindowInfo.current.isWindowFocused
    val intense = playing && live.reactToPlayback
    // No transition while the window is in the background: the phase freezes where it was
    // composed last rather than burning a frame per tick behind another app.
    val phase = if (focused) {
        val transition = rememberInfiniteTransition(label = "bitlook-live")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = (18_000f / live.safeSpeed).toInt().coerceIn(3_000, 90_000),
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Restart,
            ),
            label = "bitlook-phase",
        )
        value
    } else {
        0f
    }
    // The artwork's own colours would be the ideal source for the reactive glow; the theme's
    // live palette keeps the layer legible even when a track has no artwork, and the playing
    // state supplies the pulse.
    val glowColors = remember(colors, artworkUrl) { colors }
    Canvas(modifier.fillMaxSize()) {
        when (live.mode) {
            BitLookLiveMode.AURORA_MESH -> {
                val blobs = glowColors.take(4)
                blobs.forEachIndexed { index, color ->
                    val t = phase * 2f * PI.toFloat() + index * (PI.toFloat() / 2f)
                    val x = size.width * (0.5f + 0.34f * cos(t * (0.7f + index * 0.09f)))
                    val y = size.height * (0.32f + 0.26f * sin(t * (0.55f + index * 0.07f)))
                    val radius = size.minDimension * (0.42f + index * 0.06f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(color.copy(alpha = 0.20f), Color.Transparent),
                            center = Offset(x, y),
                            radius = radius,
                        ),
                        radius = radius,
                        center = Offset(x, y),
                    )
                }
            }

            BitLookLiveMode.ALBUM_REACTIVE_GLOW -> {
                val pulse = 0.5f + 0.5f * sin(phase * 2f * PI.toFloat() * 2f)
                val strength = (if (intense) 0.30f else 0.14f) * (0.72f + 0.28f * pulse)
                glowColors.take(3).forEachIndexed { index, color ->
                    val x = size.width * (0.5f + 0.12f * sin(phase * 2f * PI.toFloat() + index))
                    val radius = size.minDimension * (0.55f + index * 0.1f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(color.copy(alpha = strength / (index + 1)), Color.Transparent),
                            center = Offset(x, size.height * 0.62f),
                            radius = radius,
                        ),
                        radius = radius,
                        center = Offset(x, size.height * 0.62f),
                    )
                }
            }

            BitLookLiveMode.AMBIENT_PARTICLES -> {
                val count = 36
                val color = glowColors.firstOrNull() ?: theme.palette.primaryAccent
                repeat(count) { index ->
                    val seed = index * 0.6180339f
                    val t = (phase + seed) % 1f
                    val x = size.width * ((seed + t * 0.12f) % 1f)
                    val y = size.height * (1f - t)
                    val alpha = (0.35f * (1f - t) * (if (intense) 1.25f else 0.9f)).coerceIn(0f, 0.4f)
                    drawCircle(
                        color = color.copy(alpha = alpha),
                        radius = (1.2f + (index % 3) * 0.7f).dp.toPx(),
                        center = Offset(x, y),
                    )
                }
            }

            BitLookLiveMode.NONE -> Unit
        }
    }
}
