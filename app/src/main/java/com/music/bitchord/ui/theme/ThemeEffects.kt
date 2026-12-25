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

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.themes.MobileThemeTokens
import com.music.bitchord.themes.ThemeTextureKind
import kotlin.math.cos
import kotlin.math.sin

/**
 * The three things a `.bitlook` theme can turn on, and the maths behind them.
 *
 * Every continuous animation here is a loop that stops the moment it is not
 * wanted — off screen, paused, or with the app's own reduce-animation setting
 * on — and every decision it makes is a pure function, so it can be tested
 * without a device.
 */
object ThemeEffects {

    /** A 33⅓ rpm platter turns this far in one second. */
    const val PLATTER_DEGREES_PER_SECOND = 200f

    /** Sparkles never draw more than this many particles. */
    const val MAX_SPARKLES = 28

    /**
     * Where the platter is after [frameDeltaMs] of playback.
     *
     * Paused, the angle is returned unchanged: the record holds where it
     * stopped rather than springing back to the start of its turn. A paused
     * frame therefore costs nothing and the angle survives any number of them.
     */
    fun platterAngleAfter(
        angle: Float,
        isPlaying: Boolean,
        frameDeltaMs: Long,
        reduceAnimation: Boolean = false,
    ): Float {
        if (!isPlaying || reduceAnimation || frameDeltaMs <= 0L) return angle
        val turned = angle + frameDeltaMs / 1000f * PLATTER_DEGREES_PER_SECOND
        return turned % 360f
    }

    /** How far the tonearm has swung onto the record: 1 playing, 0 at rest. */
    fun tonearmSwing(isPlaying: Boolean): Float = if (isPlaying) 1f else 0f

    /** The arm's travel while it lifts away, or 0 ms when motion is reduced. */
    fun tonearmTravelMs(reduceAnimation: Boolean): Int = if (reduceAnimation) 0 else 320

    /** True while the sparkles have any reason to move. */
    fun sparklesRunning(visible: Boolean, reduceAnimation: Boolean): Boolean =
        visible && !reduceAnimation

    /** One sparkle's fixed properties; only its phase moves it. */
    data class Sparkle(
        val seed: Float,
        val phase: Float,
        val speed: Float,
        val size: Float,
    )

    /**
     * The sparkles for a theme, derived from the theme's id so the same look
     * always draws the same field. Never more than [MAX_SPARKLES].
     */
    fun sparklesFor(tokens: MobileThemeTokens, count: Int = 18): List<Sparkle> {
        val capped = count.coerceIn(0, MAX_SPARKLES)
        val seed = tokens.id.hashCode().toFloat() / Int.MAX_VALUE
        return List(capped) { index ->
            val step = (index + 1) * 0.618034f + seed
            Sparkle(
                seed = step - step.toInt(),
                phase = (step * 2f) % 1f,
                speed = 0.2f + (step * 3f) % 1f,
                size = 1.2f + (step * 5f) % 1f * 2.2f,
            )
        }
    }

    /**
     * Where one sparkle sits at [timeMs], across a [width] × [height] box.
     * A pure function of time, so nothing is stored per frame.
     */
    fun sparklePosition(sparkle: Sparkle, timeMs: Float, width: Float, height: Float): Offset {
        val drift = timeMs / 1000f * sparkle.speed
        val x = (sparkle.seed + sin(drift + sparkle.phase * 6.2831853f) * 0.5f) * width
        val y = (sparkle.phase - drift * 0.18f).mod(1f) * height
        return Offset(x.coerceIn(0f, width), y.coerceIn(0f, height))
    }

    /** A sparkle's alpha: brightest at its own phase, never fully opaque. */
    fun sparkleAlpha(sparkle: Sparkle, timeMs: Float): Float {
        val wave = sin(timeMs / 1000f * sparkle.speed * 2f + sparkle.phase * 6.2831853f)
        return (0.25f + (wave + 1f) * 0.25f).coerceIn(0.1f, 0.75f)
    }
}

/**
 * Claymorphism's surface: a soft float, a gentle top-to-bottom gradient and a
 * pale border, drawn behind the content.
 *
 * The modifier only paints — it has no pointer handlers, so every child keeps
 * its own touch behaviour — and its brushes are remembered, so a scrolling
 * card is not allocating one per frame.
 */
@Composable
fun Modifier.applyThemeSurface(
    tokens: MobileThemeTokens,
    shape: RoundedCornerShape = RoundedCornerShape(tokens.cornerRadiusDp.dp),
    elevation: Dp = 8.dp,
): Modifier {
    if (!tokens.clayShadows) return this
    val top = Color(tokens.card)
    val bottom = Color(tokens.surface)
    val edge = Color(tokens.borderColor).copy(alpha = tokens.borderAlpha * 0.6f)
    val clay = rememberThemeTexture(ThemeTextureKind.CLAY, tokens)
    val density = LocalDensity.current
    val radiusPx = with(density) { tokens.cornerRadiusDp.dp.toPx() }
    val corner = { androidx.compose.ui.geometry.CornerRadius(radiusPx, radiusPx) }
    return this
        // Soft outer elevation, then the surface itself.
        .shadow(elevation, shape, clip = false)
        .clip(shape)
        .background(Brush.verticalGradient(listOf(top, bottom)), shape)
        .then(
            Modifier.drawWithContent {
                // The fine clay grain, if the theme brought one; a shader-less
                // gradient still reads as clay when it did not.
                drawTexture(clay, ThemeTextureKind.CLAY)
                // Inner light, off-centre at the top, as clay is lit.
                drawRoundRect(
                    brush = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.34f), Color.Transparent),
                        center = Offset(size.width * 0.42f, size.height * 0.12f),
                        radius = size.minDimension * 0.9f,
                    ),
                    cornerRadius = corner(),
                )
                // Inner shadow along the bottom, under the content, so the
                // card looks raised rather than painted on.
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.20f),
                    ),
                    cornerRadius = corner(),
                )
                drawContent()
                // A pale rim on top of the light, a dark one at the bottom.
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.45f),
                        0.5f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.16f),
                    ),
                    cornerRadius = corner(),
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawRoundRect(color = edge, cornerRadius = corner(), style = Stroke(width = 1.dp.toPx()))
            },
        )
}

/**
 * Wooden vintage's surface: polished oak, with a warm varnish sheen and a
 * brass rim. Like [applyThemeSurface] it only paints — the bar's own gesture
 * and its buttons are untouched.
 */
@Composable
fun Modifier.woodenSurface(
    tokens: MobileThemeTokens,
    shape: RoundedCornerShape = RoundedCornerShape(tokens.cornerRadiusDp.dp),
    elevation: Dp = 6.dp,
): Modifier {
    val wood = rememberThemeTexture(ThemeTextureKind.WOOD, tokens)
    val card = Color(tokens.card)
    val rim = Color(tokens.primary).copy(alpha = 0.55f)
    val density = LocalDensity.current
    val radiusPx = with(density) { tokens.cornerRadiusDp.dp.toPx() }
    val corner = { androidx.compose.ui.geometry.CornerRadius(radiusPx, radiusPx) }
    return this
        .shadow(elevation, shape, clip = false)
        .clip(shape)
        .then(
            Modifier.drawWithContent {
                // The oak grain, darkened by the card colour so the theme's
                // own palette still sets the tone.
                drawRect(color = card)
                drawTexture(wood, ThemeTextureKind.WOOD)
                // A varnish highlight across the top and a darker foot.
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.10f),
                        0.35f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.28f),
                    ),
                )
                drawContent()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to rim,
                        0.5f to Color(tokens.borderColor).copy(alpha = 0.18f),
                        1f to Color.Black.copy(alpha = 0.30f),
                    ),
                    cornerRadius = corner(),
                    style = Stroke(width = 1.dp.toPx()),
                )
            },
        )
}

/**
 * The wooden vintage platter, drawn over [artwork]'s slot only.
 *
 * The cover becomes a record: the artwork, clipped to a circle, with grooves,
 * a spindle and the theme's warm rim. Nothing else on the player is touched —
 * the transport controls, the scrubber and every gesture are the caller's.
 *
 * The angle advances with the frame clock while [isPlaying] and holds its last
 * value when it stops, so a pause keeps the record where it was. With
 * [reduceAnimation] on, the angle still follows playback but stops between
 * frames the app is already drawing: there is no clock loop to speak of.
 */
@Composable
fun SimpleGramophoneCover(
    tokens: MobileThemeTokens,
    isPlaying: Boolean,
    reduceAnimation: Boolean,
    modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit,
) {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying, reduceAnimation) {
        if (!isPlaying || reduceAnimation) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            angle = ThemeEffects.platterAngleAfter(angle, isPlaying = true, frameDeltaMs = (now - last) / 1_000_000L)
            last = now
        }
    }
    val swing by animateFloatAsState(
        targetValue = ThemeEffects.tonearmSwing(isPlaying),
        animationSpec = tween(ThemeEffects.tonearmTravelMs(reduceAnimation)),
        label = "tonearm",
    )
    val wood = Color(tokens.card)
    val rim = Color(tokens.primary)
    // The oak under the record. The platter itself stays round; only this
    // cover slot is affected.
    val oak = rememberThemeTexture(ThemeTextureKind.WOOD, tokens)
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(brush = Brush.radialGradient(listOf(wood, Color.Black.copy(alpha = 0.55f))), radius = radius, center = center)
            drawTexture(oak, ThemeTextureKind.WOOD)
            drawCircle(color = rim.copy(alpha = 0.5f), radius = radius, center = center, style = Stroke(width = 1.5.dp.toPx()))
        }
        Box(
            Modifier
                .fillMaxSize()
                .clip(androidx.compose.foundation.shape.CircleShape)
                .rotate(angle),
        ) {
            artwork()
        }
        // Grooves and the spindle, over the label rather than under it.
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            var ring = radius * 0.98f
            while (ring > radius * 0.42f) {
                drawCircle(
                    color = Color.Black.copy(alpha = 0.10f),
                    radius = ring,
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
                ring -= radius * 0.075f
            }
            drawCircle(color = Color(0xFF1A1A1A), radius = radius * 0.06f, center = center)
        }
        // The tonearm: at rest it sits off the record, playing it swings in.
        Canvas(Modifier.fillMaxSize()) {
            val pivot = Offset(size.width * 0.86f, size.height * 0.14f)
            val length = size.minDimension * 0.62f
            rotate(degrees = -38f + 26f * swing, pivot = pivot) {
                drawLine(
                    color = rim,
                    start = pivot,
                    end = Offset(pivot.x - length * 0.16f, pivot.y + length),
                    strokeWidth = 3.dp.toPx(),
                )
                drawCircle(color = rim, radius = 5.dp.toPx(), center = pivot)
            }
        }
    }
}

/**
 * Doctor Doom's sparks, drifting over the player.
 *
 * Drawn on a plain Canvas with no pointer handlers at all: a touch that lands
 * on a sparkle reaches the button, slider or gesture underneath it, because
 * this layer never consumes anything.
 *
 * The loop runs only while [running] is true — pass
 * [ThemeEffects.sparklesRunning], which is false with reduce-animation on or
 * while the player is not the visible screen.
 */
@Composable
fun DoomSparklesOverlay(
    tokens: MobileThemeTokens,
    running: Boolean,
    modifier: Modifier = Modifier,
) {
    val sparkles = remember(tokens.id) { ThemeEffects.sparklesFor(tokens) }
    var timeMs by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            timeMs += (now - last) / 1_000_000f
            last = now
        }
    }
    val spark = Color(tokens.primary)
    val second = Color(tokens.secondary)
    // Doctor Doom's engraved runes sit under the particles. Both are painted
    // here, on the same non-interactive Canvas.
    val runes = rememberThemeTexture(ThemeTextureKind.RUNES, tokens)
    // Clipped to the caller's box and with no pointer handler of any kind:
    // a touch on a rune or a sparkle reaches the control underneath it.
    Canvas(modifier.clipToBounds()) {
        drawTexture(runes, ThemeTextureKind.RUNES)
        sparkles.forEachIndexed { index, sparkle ->
            val at = ThemeEffects.sparklePosition(sparkle, timeMs, size.width, size.height)
            drawCircle(
                color = (if (index % 2 == 0) spark else second).copy(alpha = ThemeEffects.sparkleAlpha(sparkle, timeMs)),
                radius = sparkle.size.dp.toPx(),
                center = at,
            )
        }
    }
}

/**
 * A scrim for text that sits over moving artwork or sparkles: a thin dark wash
 * under the words, so a bright frame cannot take the title with it.
 */
@Composable
fun Modifier.textScrim(alpha: Float = 0.35f): Modifier =
    this.background(Color.Black.copy(alpha = alpha.coerceIn(0f, 1f)))
