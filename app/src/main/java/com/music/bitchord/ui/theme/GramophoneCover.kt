/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.ui.theme

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.music.bitchord.themes.MobileThemeTokens
import com.music.bitchord.themes.ThemeTextureKind
import kotlin.math.min

/**
 * A realistic gramophone replacing the square sleeve.
 *
 * Everything here is drawn: an aged oak base with bevelled edges and a brass
 * plate, a brass horn with a flared bell, a platter, a black vinyl record with
 * grooves, the song's own artwork as the centre label, and a steel tonearm
 * with a needle. The record spins on play and slows to a stop on pause, the
 * arm lifts when paused and lowers onto the record when playing, the arm moves
 * inward with [progress], dragging the record seeks, and a new [songKey] swaps
 * the record (and its label) immediately.
 */
@Composable
fun GramophoneRecordCover(
    tokens: MobileThemeTokens,
    isPlaying: Boolean,
    reduceAnimation: Boolean,
    progress: Float,
    onSeek: ((Float) -> Unit)?,
    songKey: Any?,
    modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit,
) {
    var platter by remember(songKey) { mutableStateOf(ThemeEffects.PlatterState()) }
    LaunchedEffect(isPlaying, reduceAnimation, songKey) {
        if (reduceAnimation) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            platter = ThemeEffects.advancePlatter(
                state = platter,
                isPlaying = isPlaying,
                frameDeltaMs = (now - last) / 1_000_000L,
            )
            last = now
            // A paused record keeps turning until its flywheel slows to a stop;
            // after that there is nothing to animate.
            if (!isPlaying && platter.velocity == 0f) break
        }
    }
    val swing by animateFloatAsState(
        targetValue = ThemeEffects.tonearmSwing(isPlaying),
        animationSpec = tween(ThemeEffects.tonearmTravelMs(reduceAnimation)),
        label = "gramophoneTonearm",
    )
    val track = ThemeEffects.tonearmTrackProgress(progress)
    val wood = rememberThemeTexture(ThemeTextureKind.WOOD, tokens)
    val card = Color(tokens.card)
    val brass = Color(tokens.primary)
    val brassDark = Color(0xFF5A3A18)
    val grainShift = remember(songKey) { (songKey?.hashCode() ?: 0) % 3 }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val currentSeek by rememberUpdatedState(onSeek)

    Box(
        modifier = modifier
            .onSizeChanged { boxSize = it }
            .then(
                if (onSeek == null) {
                    Modifier
                } else {
                    Modifier.pointerInput(songKey) {
                        var fraction = progress.coerceIn(0f, 1f)
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val span = size.width.coerceAtLeast(1).toFloat()
                            fraction = (fraction + dragAmount.x / span).coerceIn(0f, 1f)
                            currentSeek?.invoke(fraction)
                        }
                    }
                },
            ),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val unit = min(w, h)

            // ---- Brass horn, behind the deck ----
            val hornPath = Path().apply {
                moveTo(w * 0.78f, h * 0.34f)
                cubicTo(w * 0.76f, h * 0.14f, w * 0.58f, h * 0.05f, w * 0.34f, h * 0.10f)
                cubicTo(w * 0.22f, h * 0.12f, w * 0.14f, h * 0.22f, w * 0.16f, h * 0.36f)
                cubicTo(w * 0.22f, h * 0.30f, w * 0.36f, h * 0.24f, w * 0.52f, h * 0.30f)
                cubicTo(w * 0.64f, h * 0.34f, w * 0.72f, h * 0.40f, w * 0.78f, h * 0.42f)
                close()
            }
            drawPath(
                path = hornPath,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFFFE6A0),
                        brass,
                        Color(0xFFB07A2C),
                        brassDark,
                        Color(0xFFE6C070),
                    ),
                    start = Offset(w * 0.16f, h * 0.08f),
                    end = Offset(w * 0.78f, h * 0.42f),
                ),
            )
            // Horn bell ellipse and its dark throat.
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
            // Horn highlight sweep.
            drawPath(
                path = Path().apply {
                    moveTo(w * 0.70f, h * 0.28f)
                    cubicTo(w * 0.62f, h * 0.16f, w * 0.46f, h * 0.12f, w * 0.30f, h * 0.16f)
                },
                color = Color.White.copy(alpha = 0.35f),
                style = Stroke(width = (unit * 0.018f).coerceAtLeast(1f)),
            )

            // ---- Wooden base ----
            val baseLeft = w * 0.07f
            val baseTop = h * 0.55f
            val baseW = w * 0.86f
            val baseH = h * 0.37f
            val baseRadius = unit * 0.06f
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.42f),
                topLeft = Offset(baseLeft + unit * 0.015f, baseTop + unit * 0.025f),
                size = Size(baseW, baseH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(baseRadius, baseRadius),
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        card.lighten(0.18f),
                        card,
                        Color(0xFF2E1C10),
                    ),
                    startY = baseTop,
                    endY = baseTop + baseH,
                ),
                topLeft = Offset(baseLeft, baseTop),
                size = Size(baseW, baseH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(baseRadius, baseRadius),
            )
            // The real oak CC0 picture, clipped to the wooden base.
            if (wood != null) {
                val baseClip = Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            androidx.compose.ui.geometry.Rect(baseLeft, baseTop, baseLeft + baseW, baseTop + baseH),
                            androidx.compose.ui.geometry.CornerRadius(baseRadius, baseRadius),
                        ),
                    )
                }
                clipPath(baseClip) {
                    drawTexture(wood, ThemeTextureKind.WOOD, alpha = 0.82f, tileDp = 180f)
                }
            }
            // Carved wood grain lines over the picture.
            val grain = Color.Black.copy(alpha = 0.20f)
            repeat(7) { line ->
                val y = baseTop + baseH * (0.16f + line * 0.11f)
                drawLine(
                    color = grain,
                    start = Offset(baseLeft + baseW * 0.06f, y),
                    end = Offset(baseLeft + baseW * (0.78f + (line + grainShift) % 3 * 0.04f), y + unit * 0.008f),
                    strokeWidth = (unit * 0.006f).coerceAtLeast(1f),
                )
            }
            // Bevelled top lip of the base.
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.38f), Color.Transparent),
                    startY = baseTop,
                    endY = baseTop + baseH * 0.35f,
                ),
                topLeft = Offset(baseLeft, baseTop),
                size = Size(baseW, baseH * 0.35f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(baseRadius, baseRadius),
                style = Stroke(width = (unit * 0.015f).coerceAtLeast(1f)),
            )
            // Brass name plate and corner studs.
            drawRoundRect(
                brush = Brush.linearGradient(listOf(Color(0xFFFFE6A0), brass, brassDark)),
                topLeft = Offset(w * 0.36f, baseTop + baseH * 0.58f),
                size = Size(w * 0.28f, baseH * 0.22f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(unit * 0.02f, unit * 0.02f),
            )
            drawRoundRect(
                color = Color(0x331A0F08),
                topLeft = Offset(w * 0.38f, baseTop + baseH * 0.62f),
                size = Size(w * 0.24f, baseH * 0.14f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(unit * 0.012f, unit * 0.012f),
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

            // ---- Platter and vinyl record ----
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
            drawCircle(color = brass.copy(alpha = 0.75f), radius = rim, center = center, style = Stroke(width = (unit * 0.012f).coerceAtLeast(1f)))
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF242424), Color(0xFF0A0A0A), Color.Black),
                    center = Offset(center.x - rim * 0.28f, center.y - rim * 0.28f),
                    radius = rim * 1.05f,
                ),
                radius = rim * 0.92f,
                center = center,
            )
            // Vinyl grooves, rotating with the platter so the record visibly turns.
            val angle = platter.angle
            var groove = rim * 0.88f
            var index = 0
            while (groove > rim * 0.40f) {
                val shade = if (index % 2 == 0) 0.22f else 0.10f
                drawCircle(
                    color = Color.White.copy(alpha = shade),
                    radius = groove,
                    center = center,
                    style = Stroke(width = (unit * 0.0035f).coerceAtLeast(1f)),
                )
                groove -= rim * 0.07f
                index++
            }
            // A rotating highlight on the vinyl.
            drawArc(
                color = Color.White.copy(alpha = 0.14f),
                startAngle = angle,
                sweepAngle = 36f,
                useCenter = false,
                topLeft = Offset(center.x - rim * 0.86f, center.y - rim * 0.86f),
                size = Size(rim * 1.72f, rim * 1.72f),
                style = Stroke(width = rim * 0.12f),
            )
            // Spindle.
            drawCircle(color = Color(0xFFD9D9D9), radius = rim * 0.045f, center = center)
            drawCircle(color = Color(0x66808080), radius = rim * 0.07f, center = center, style = Stroke(width = 1f))

            // ---- Tonearm and needle ----
            val pivot = Offset(w * 0.80f, h * 0.44f)
            val armLength = unit * 0.48f
            // At rest it sits outside the record; playing it swings in. Progress
            // moves the needle inward towards the label. Paused, it lifts up.
            val armAngle = -46f + 30f * swing + 18f * track * swing
            val lift = (1f - swing) * unit * 0.055f
            rotate(degrees = armAngle, pivot = Offset(pivot.x, pivot.y - lift)) {
                val basePivot = Offset(pivot.x, pivot.y - lift)
                // Arm shadow when lowered.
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
                // Counterweight behind the pivot.
                drawCircle(color = Color(0xFF1A1A1A), radius = unit * 0.036f, center = Offset(basePivot.x + unit * 0.03f, basePivot.y - unit * 0.03f))
                // Headshell and needle.
                val head = Offset(basePivot.x - armLength * 0.06f, basePivot.y + armLength)
                drawRoundRect(
                    color = brass,
                    topLeft = Offset(head.x - unit * 0.035f, head.y - unit * 0.025f),
                    size = Size(unit * 0.07f, unit * 0.085f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(unit * 0.012f, unit * 0.012f),
                )
                drawLine(
                    color = Color(0xFFD8D8D8),
                    start = Offset(head.x, head.y + unit * 0.05f),
                    end = Offset(head.x, head.y + unit * 0.085f),
                    strokeWidth = (unit * 0.012f).coerceAtLeast(1f),
                )
                // Pivot boss.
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

        // ---- The record label: the song artwork, clipped to the centre circle ----
        val labelSize = if (boxSize.width > 0) (min(boxSize.width, boxSize.height) * 0.29f) else 0f
        if (labelSize > 0f) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = boxSize.width * 0.46f - labelSize / 2f
                        translationY = boxSize.height * 0.42f - labelSize / 2f
                        rotationZ = platter.angle
                        // A swap of song gives the label a small settle.
                        scaleX = 1f
                        scaleY = 1f
                    }
                    .clip(CircleShape),
            ) {
                key(songKey) {
                    Box(Modifier.androidxSize(labelSize)) {
                        artwork()
                    }
                }
            }
        }
    }
}

/** Local helper so this file does not rely on Dp-to-px before layout. */
private fun Modifier.androidxSize(px: Float): Modifier = this.then(
    Modifier.layout { measurable, constraints ->
        val side = px.toInt().coerceAtLeast(1)
        val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(side, side))
        layout(side, side) { placeable.place(0, 0) }
    },
)

private fun Color.lighten(amount: Float): Color = Color(
    red = (red + (1f - red) * amount).coerceIn(0f, 1f),
    green = (green + (1f - green) * amount).coerceIn(0f, 1f),
    blue = (blue + (1f - blue) * amount).coerceIn(0f, 1f),
    alpha = alpha,
)
