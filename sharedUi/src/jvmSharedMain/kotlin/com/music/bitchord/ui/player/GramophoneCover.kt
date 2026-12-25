package com.music.bitchord.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import com.music.bitchord.themes.MobileThemeTokens
import kotlin.math.min

/** Platter state for the gramophone: angle in degrees and flywheel velocity. */
internal data class GramophonePlatter(
    val angleDeg: Float = 0f,
    val velocityDegPerSec: Float = 0f,
)

/** Maximises speed while playing and decays it smoothly when paused. */
internal fun advanceGramophonePlatter(
    state: GramophonePlatter,
    isPlaying: Boolean,
    deltaMs: Long,
): GramophonePlatter {
    if (deltaMs <= 0L) return state
    val dt = (deltaMs.coerceAtMost(100L)) / 1000f
    val velocity = if (isPlaying) {
        (state.velocityDegPerSec + 900f * dt).coerceAtMost(220f)
    } else {
        (state.velocityDegPerSec - 150f * dt).coerceAtLeast(0f)
    }
    if (velocity == 0f && !isPlaying && state.velocityDegPerSec == 0f) return state
    return GramophonePlatter((state.angleDeg + velocity * dt) % 360f, velocity)
}

/**
 * The player's gramophone sleeve, built in shared UI so it can sit behind the
 * queue, canvas and gesture layers. The record is the song's own artwork as a
 * centre label. Dragging it seeks; the arm follows [progress] and lifts when
 * paused. A new [songKey] swaps the record.
 */
@Composable
internal fun GramophoneCover(
    tokens: MobileThemeTokens,
    playing: Boolean,
    reduceAnimation: Boolean,
    progress: () -> Float,
    onSeek: ((Float) -> Unit)?,
    songKey: Any?,
    modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit,
) {
    var platter by remember(songKey) { mutableStateOf(GramophonePlatter()) }
    LaunchedEffect(playing, reduceAnimation, songKey) {
        if (reduceAnimation) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            platter = advanceGramophonePlatter(platter, playing, (now - last) / 1_000_000L)
            last = now
            if (!playing && platter.velocityDegPerSec == 0f) break
        }
    }
    val swing by animateFloatAsState(
        targetValue = if (playing) 1f else 0f,
        animationSpec = tween(if (reduceAnimation) 120 else 620),
        label = "sharedGramophoneArm",
    )
    val wood = Color(tokens.card)
    val brass = Color(tokens.primary)
    val brassDark = Color(0xFF5A3A18)
    val grainShift = remember(songKey) { (songKey?.hashCode() ?: 0) % 3 }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val currentSeek by rememberUpdatedState(onSeek)

    Box(
        modifier = modifier
            .onSizeChanged { boxSize = it }
            .then(
                if (onSeek == null) Modifier else Modifier.pointerInput(songKey) {
                    var fraction = progress().coerceIn(0f, 1f)
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val span = size.width.coerceAtLeast(1).toFloat()
                        fraction = (fraction + dragAmount.x / span).coerceIn(0f, 1f)
                        currentSeek?.invoke(fraction)
                    }
                },
            ),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val unit = min(w, h)

            // Brass horn behind the deck.
            val hornPath = Path().apply {
                moveTo(w * 0.78f, h * 0.34f)
                cubicTo(w * 0.76f, h * 0.14f, w * 0.58f, h * 0.05f, w * 0.34f, h * 0.10f)
                cubicTo(w * 0.22f, h * 0.12f, w * 0.14f, h * 0.22f, w * 0.16f, h * 0.36f)
                cubicTo(w * 0.22f, h * 0.30f, w * 0.36f, h * 0.24f, w * 0.52f, h * 0.30f)
                cubicTo(w * 0.64f, h * 0.34f, w * 0.72f, h * 0.40f, w * 0.78f, h * 0.42f)
                close()
            }
            drawPath(
                hornPath,
                Brush.linearGradient(
                    colors = listOf(Color(0xFFFFE6A0), brass, Color(0xFFB07A2C), brassDark, Color(0xFFE6C070)),
                    start = Offset(w * 0.16f, h * 0.08f),
                    end = Offset(w * 0.78f, h * 0.42f),
                ),
            )
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF2A1A0A), Color(0xFF7A5224), Color(0xFFFFDF8C)),
                    center = Offset(w * 0.235f, h * 0.25f),
                    radius = unit * 0.16f,
                ),
                topLeft = Offset(w * 0.12f, h * 0.12f),
                size = Size(w * 0.25f, h * 0.28f),
            )
            drawOval(
                color = Color(0xFFFFF0B8).copy(alpha = 0.7f),
                topLeft = Offset(w * 0.13f, h * 0.13f),
                size = Size(w * 0.23f, h * 0.26f),
                style = Stroke(width = (unit * 0.012f).coerceAtLeast(1f)),
            )
            drawPath(
                Path().apply {
                    moveTo(w * 0.70f, h * 0.28f)
                    cubicTo(w * 0.62f, h * 0.16f, w * 0.46f, h * 0.12f, w * 0.30f, h * 0.16f)
                },
                color = Color.White.copy(alpha = 0.35f),
                style = Stroke(width = (unit * 0.018f).coerceAtLeast(1f)),
            )

            // Oak base with shadow, grain, bevel and brass plate.
            val baseLeft = w * 0.07f
            val baseTop = h * 0.55f
            val baseW = w * 0.86f
            val baseH = h * 0.37f
            val baseRadius = unit * 0.06f
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.42f),
                topLeft = Offset(baseLeft + unit * 0.015f, baseTop + unit * 0.025f),
                size = Size(baseW, baseH),
                cornerRadius = CornerRadius(baseRadius, baseRadius),
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(wood.lighten(0.18f), wood, Color(0xFF2E1C10)),
                    startY = baseTop,
                    endY = baseTop + baseH,
                ),
                topLeft = Offset(baseLeft, baseTop),
                size = Size(baseW, baseH),
                cornerRadius = CornerRadius(baseRadius, baseRadius),
            )
            repeat(7) { line ->
                val y = baseTop + baseH * (0.16f + line * 0.11f)
                drawLine(
                    color = Color.Black.copy(alpha = 0.20f),
                    start = Offset(baseLeft + baseW * 0.06f, y),
                    end = Offset(baseLeft + baseW * (0.78f + (line + grainShift) % 3 * 0.04f), y + unit * 0.008f),
                    strokeWidth = (unit * 0.006f).coerceAtLeast(1f),
                )
            }
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.38f), Color.Transparent),
                    startY = baseTop,
                    endY = baseTop + baseH * 0.35f,
                ),
                topLeft = Offset(baseLeft, baseTop),
                size = Size(baseW, baseH * 0.35f),
                cornerRadius = CornerRadius(baseRadius, baseRadius),
                style = Stroke(width = (unit * 0.015f).coerceAtLeast(1f)),
            )
            drawRoundRect(
                brush = Brush.linearGradient(listOf(Color(0xFFFFE6A0), brass, brassDark)),
                topLeft = Offset(w * 0.36f, baseTop + baseH * 0.58f),
                size = Size(w * 0.28f, baseH * 0.22f),
                cornerRadius = CornerRadius(unit * 0.02f, unit * 0.02f),
            )
            drawRoundRect(
                color = Color(0x331A0F08),
                topLeft = Offset(w * 0.38f, baseTop + baseH * 0.62f),
                size = Size(w * 0.24f, baseH * 0.14f),
                cornerRadius = CornerRadius(unit * 0.012f, unit * 0.012f),
            )
            listOf(
                Offset(baseLeft + baseW * 0.06f, baseTop + baseH * 0.5f),
                Offset(baseLeft + baseW * 0.94f, baseTop + baseH * 0.5f),
            ).forEach { at ->
                drawCircle(color = brassDark, radius = unit * 0.022f, center = at)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFFFF2C0), brass, brassDark),
                        center = Offset(at.x - unit * 0.006f, at.y - unit * 0.006f),
                        radius = unit * 0.03f,
                    ),
                    radius = unit * 0.017f,
                    center = at,
                )
            }

            // Platter and vinyl.
            val center = Offset(w * 0.46f, h * 0.42f)
            val rim = unit * 0.285f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF4A4A4A), Color(0xFF1A1A1A), Color.Black),
                    center = Offset(center.x - rim * 0.3f, center.y - rim * 0.3f),
                    radius = rim * 1.2f,
                ),
                radius = rim,
                center = center,
            )
            drawCircle(
                color = brass.copy(alpha = 0.75f),
                radius = rim,
                center = center,
                style = Stroke(width = (unit * 0.012f).coerceAtLeast(1f)),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF242424), Color(0xFF0A0A0A), Color.Black),
                    center = Offset(center.x - rim * 0.28f, center.y - rim * 0.28f),
                    radius = rim * 1.05f,
                ),
                radius = rim * 0.92f,
                center = center,
            )
            val angle = platter.angleDeg
            var groove = rim * 0.88f
            var index = 0
            while (groove > rim * 0.40f) {
                drawCircle(
                    color = Color.White.copy(alpha = if (index % 2 == 0) 0.22f else 0.10f),
                    radius = groove,
                    center = center,
                    style = Stroke(width = (unit * 0.0035f).coerceAtLeast(1f)),
                )
                groove -= rim * 0.07f
                index++
            }
            drawArc(
                color = Color.White.copy(alpha = 0.14f),
                startAngle = angle,
                sweepAngle = 36f,
                useCenter = false,
                topLeft = Offset(center.x - rim * 0.86f, center.y - rim * 0.86f),
                size = Size(rim * 1.72f, rim * 1.72f),
                style = Stroke(width = rim * 0.12f),
            )
            drawCircle(color = Color(0xFFD9D9D9), radius = rim * 0.045f, center = center)
            drawCircle(color = Color(0x66808080), radius = rim * 0.07f, center = center, style = Stroke(width = 1f))

            // Tonearm.
            val pivot = Offset(w * 0.80f, h * 0.44f)
            val armLength = unit * 0.48f
            val track = progress().coerceIn(0f, 1f)
            val armAngle = -46f + 30f * swing + 18f * track * swing
            val lift = (1f - swing) * unit * 0.055f
            rotate(armAngle, Offset(pivot.x, pivot.y - lift)) {
                val basePivot = Offset(pivot.x, pivot.y - lift)
                if (swing > 0.2f) {
                    drawLine(
                        color = Color.Black.copy(alpha = 0.32f * swing),
                        start = Offset(basePivot.x + unit * 0.02f, basePivot.y + unit * 0.03f),
                        end = Offset(basePivot.x - armLength * 0.06f + unit * 0.02f, basePivot.y + armLength + unit * 0.03f),
                        strokeWidth = (unit * 0.032f).coerceAtLeast(1f),
                    )
                }
                drawLine(
                    color = Color(0xFF2A2A2A),
                    start = basePivot,
                    end = Offset(basePivot.x - armLength * 0.06f, basePivot.y + armLength),
                    strokeWidth = (unit * 0.032f).coerceAtLeast(1f),
                )
                drawLine(
                    brush = Brush.linearGradient(listOf(Color(0xFFF0F0F0), Color(0xFF8A8A8A), Color(0xFF3A3A3A))),
                    start = basePivot,
                    end = Offset(basePivot.x - armLength * 0.06f, basePivot.y + armLength),
                    strokeWidth = (unit * 0.020f).coerceAtLeast(1f),
                )
                drawCircle(color = Color(0xFF1A1A1A), radius = unit * 0.036f, center = Offset(basePivot.x + unit * 0.03f, basePivot.y - unit * 0.03f))
                val head = Offset(basePivot.x - armLength * 0.06f, basePivot.y + armLength)
                drawRoundRect(
                    color = brass,
                    topLeft = Offset(head.x - unit * 0.035f, head.y - unit * 0.025f),
                    size = Size(unit * 0.07f, unit * 0.085f),
                    cornerRadius = CornerRadius(unit * 0.012f, unit * 0.012f),
                )
                drawLine(
                    color = Color(0xFFD8D8D8),
                    start = Offset(head.x, head.y + unit * 0.05f),
                    end = Offset(head.x, head.y + unit * 0.085f),
                    strokeWidth = (unit * 0.012f).coerceAtLeast(1f),
                )
                drawCircle(color = brassDark, radius = unit * 0.045f, center = basePivot)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFFFE6A0), brass, brassDark),
                        center = Offset(basePivot.x - unit * 0.015f, basePivot.y - unit * 0.015f),
                        radius = unit * 0.06f,
                    ),
                    radius = unit * 0.032f,
                    center = basePivot,
                )
            }
        }

        // The centre label is the song artwork, clipped round and turning with the record.
        val labelSize = if (boxSize.width > 0) min(boxSize.width, boxSize.height) * 0.29f else 0f
        if (labelSize > 0f) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = boxSize.width * 0.46f - labelSize / 2f
                        translationY = boxSize.height * 0.42f - labelSize / 2f
                        rotationZ = platter.angleDeg
                    }
                    .clip(CircleShape),
            ) {
                key(songKey) {
                    Box(Modifier.fixedPxSize(labelSize)) { artwork() }
                }
            }
        }
    }
}

private fun Modifier.fixedPxSize(px: Float): Modifier = this.then(
    Modifier.layout { measurable, _ ->
        val side = px.toInt().coerceAtLeast(1)
        val placeable = measurable.measure(Constraints.fixed(side, side))
        layout(side, side) { placeable.place(0, 0) }
    },
)

private fun Color.lighten(amount: Float): Color = Color(
    red = (red + (1f - red) * amount).coerceIn(0f, 1f),
    green = (green + (1f - green) * amount).coerceIn(0f, 1f),
    blue = (blue + (1f - blue) * amount).coerceIn(0f, 1f),
    alpha = alpha,
)
