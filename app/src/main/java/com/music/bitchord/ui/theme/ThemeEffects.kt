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

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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

    /** How far a pressed clay control sinks into itself. */
    const val CLAY_PRESSED_SCALE = 0.94f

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

    /** A platter with angular speed, so a pause can slow to a stop instead of cutting. */
    data class PlatterState(
        val angle: Float = 0f,
        val velocity: Float = 0f,
    )

    /**
     * One frame of the gramophone drive: spins up while [isPlaying], and on
     * pause lets the flywheel slow to a stop rather than freezing mid-turn.
     * With [reduceAnimation] on, the angle and speed stay put.
     */
    fun advancePlatter(
        state: PlatterState,
        isPlaying: Boolean,
        frameDeltaMs: Long,
        reduceAnimation: Boolean = false,
    ): PlatterState {
        if (reduceAnimation || frameDeltaMs <= 0L) return state
        val dt = (frameDeltaMs / 1000f).coerceAtMost(0.1f)
        val target = if (isPlaying) PLATTER_DEGREES_PER_SECOND else 0f
        // Spin-up is quick; spin-down is deliberately slower, like a real platter.
        val rate = if (isPlaying) 7.5f else 2.4f
        val blend = (1f - kotlin.math.exp(-rate * dt)).coerceIn(0f, 1f)
        val velocity = state.velocity + (target - state.velocity) * blend
        val settled = if (!isPlaying && kotlin.math.abs(velocity) < 0.6f) 0f else velocity
        val angle = (state.angle + settled * dt) % 360f
        return PlatterState(
            angle = if (angle < 0f) angle + 360f else angle,
            velocity = settled,
        )
    }

    /** How far the tonearm has swung onto the record: 1 playing, 0 at rest. */
    fun tonearmSwing(isPlaying: Boolean): Float = if (isPlaying) 1f else 0f

    /** Where the arm sits over the record, from 0 at the outer rim to 1 near the label. */
    fun tonearmTrackProgress(progress: Float): Float = progress.coerceIn(0f, 1f)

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

    /** The scale a clay control draws at: a soft squish when pressed. */
    fun claySquishScale(pressed: Boolean, reduceAnimation: Boolean = false): Float =
        if (!pressed || reduceAnimation) 1f else CLAY_PRESSED_SCALE

    /** A flickering emerald strength for an active Doom control, 0.3..1. */
    fun doomFlicker(timeMs: Float, seed: Float = 0f): Float {
        val a = sin(timeMs / 1000f * 9f + seed * 6.283f)
        val b = sin(timeMs / 1000f * 23f + seed * 3.1f)
        return (0.62f + 0.22f * a + 0.16f * b).coerceIn(0.25f, 1f)
    }

    /** How big a spell burst is at [elapsedMs] after a tap, 0..1. */
    fun spellBurstProgress(elapsedMs: Long, durationMs: Int = 700): Float =
        (elapsedMs.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)
}

/**
 * Claymorphism's surface: a thick, moulded shape with one light direction from
 * the top-left, two inner shadows, a soft outer float, matte grain, and a
 * squish while pressed.
 *
 * The modifier only paints — it has no pointer handlers, so every child keeps
 * its own touch behaviour. Pass the same [interactionSource] as the clickable
 * to make the press sink into the clay.
 */
@Composable
fun Modifier.applyThemeSurface(
    tokens: MobileThemeTokens,
    shape: RoundedCornerShape = RoundedCornerShape(tokens.cornerRadiusDp.dp),
    elevation: Dp = 8.dp,
    reduceAnimation: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
): Modifier {
    if (!tokens.clayShadows) return this
    val top = Color(tokens.card)
    val bottom = Color(tokens.surface)
    val edge = Color(tokens.borderColor).copy(alpha = tokens.borderAlpha * 0.72f)
    val clay = rememberThemeTexture(ThemeTextureKind.CLAY, tokens)
    val density = LocalDensity.current
    val radiusPx = with(density) { tokens.cornerRadiusDp.dp.toPx() }
    val corner = { CornerRadius(radiusPx, radiusPx) }
    val pressed = if (interactionSource != null) interactionSource.collectIsPressedAsState().value else false
    val squish by animateFloatAsState(
        targetValue = ThemeEffects.claySquishScale(pressed, reduceAnimation),
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "claySquish",
    )
    return this
        .graphicsLayer {
            scaleX = squish
            scaleY = squish
        }
        // Soft outer float, then the puffy body.
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = Color(0x556B4A3A),
            spotColor = Color(0x556B4A3A),
        )
        .clip(shape)
        .background(Brush.verticalGradient(listOf(top, bottom)), shape)
        .drawWithContent {
            // Matte clay grain.
            drawTexture(clay, ThemeTextureKind.CLAY, alpha = 0.20f, tileDp = 260f)
            // One light, from the top-left: the soft top-left bloom.
            drawRoundRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.38f), Color.Transparent),
                    center = Offset(size.width * 0.28f, size.height * 0.18f),
                    radius = size.minDimension * 0.95f,
                ),
                cornerRadius = corner(),
            )
            // Inner shadow 1: the upper-left wall, where the light goes over.
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.White.copy(alpha = 0.45f), Color.Transparent),
                    start = Offset.Zero,
                    end = Offset(size.width * 0.42f, size.height * 0.42f),
                ),
                cornerRadius = corner(),
                style = Stroke(width = 3.dp.toPx()),
            )
            // Inner shadow 2: the lower-right wall, falling into itself.
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.24f)),
                    start = Offset(size.width * 0.58f, size.height * 0.58f),
                    end = Offset(size.width, size.height),
                ),
                cornerRadius = corner(),
                style = Stroke(width = 4.dp.toPx()),
            )
            // A soft inset shadow under the top edge, under the content.
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.16f),
                    0.16f to Color.Transparent,
                    0.84f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.18f),
                ),
                cornerRadius = corner(),
            )
            drawContent()
            // Puffy pale rim on the lit side, dark lip on the other.
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.58f),
                        Color.White.copy(alpha = 0.05f),
                        Color.Black.copy(alpha = 0.22f),
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                ),
                cornerRadius = corner(),
                style = Stroke(width = 2.dp.toPx()),
            )
            drawRoundRect(color = edge, cornerRadius = corner(), style = Stroke(width = 1.dp.toPx()))
        }
}

/**
 * Wooden vintage's surface: aged, polished oak with visible grain, a varnish
 * reflection, bevelled edges, a carved inset and brass fittings. Like
 * [applyThemeSurface] it only paints — the bar's own gesture and its buttons
 * are untouched.
 */
@Composable
fun Modifier.woodenSurface(
    tokens: MobileThemeTokens,
    shape: RoundedCornerShape = RoundedCornerShape(tokens.cornerRadiusDp.dp),
    elevation: Dp = 6.dp,
) : Modifier {
    val wood = rememberThemeTexture(ThemeTextureKind.WOOD, tokens)
    val card = Color(tokens.card)
    val rim = Color(tokens.primary)
    val density = LocalDensity.current
    val radiusPx = with(density) { tokens.cornerRadiusDp.dp.toPx() }
    val corner = { CornerRadius(radiusPx, radiusPx) }
    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = Color(0x661A0F08),
            spotColor = Color(0x661A0F08),
        )
        .clip(shape)
        .then(
            Modifier.drawWithContent {
                // The oak: real CC0 grain, at a density-sized tile, toned by the
                // theme card colour so the palette still sets the warmth.
                drawRect(color = card)
                drawTexture(wood, ThemeTextureKind.WOOD, alpha = 0.80f, tileDp = 300f)
                // Varnish: a diagonal reflection band and a top-left sheen.
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.20f),
                            Color.Transparent,
                            Color.White.copy(alpha = 0.08f),
                            Color.Transparent,
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width * 0.78f, size.height),
                    ),
                )
                drawRoundRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.28f), Color.Transparent),
                        center = Offset(size.width * 0.24f, size.height * 0.12f),
                        radius = size.minDimension * 0.9f,
                    ),
                    cornerRadius = corner(),
                )
                // Carved inset: a dark groove and a lit lower lip.
                val inset = 3.dp.toPx()
                drawRoundRect(
                    color = Color.Black.copy(alpha = 0.34f),
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    cornerRadius = corner(),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.14f),
                    topLeft = Offset(inset + 1.5.dp.toPx(), inset + 1.5.dp.toPx()),
                    size = Size(size.width - (inset + 1.5.dp.toPx()) * 2f, size.height - (inset + 1.5.dp.toPx()) * 2f),
                    cornerRadius = corner(),
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawContent()
                // Bevelled edge: lit top-left, shadowed bottom-right.
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.42f),
                            Color.White.copy(alpha = 0.06f),
                            Color.Black.copy(alpha = 0.40f),
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                    cornerRadius = corner(),
                    style = Stroke(width = 2.dp.toPx()),
                )
                // Brass rim and four corner studs.
                drawRoundRect(
                    color = rim.copy(alpha = 0.68f),
                    cornerRadius = corner(),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
                val stud = 2.6.dp.toPx()
                val pad = 7.dp.toPx()
                if (size.width > pad * 4f && size.height > pad * 4f) {
                    listOf(
                        Offset(pad, pad),
                        Offset(size.width - pad, pad),
                        Offset(pad, size.height - pad),
                        Offset(size.width - pad, size.height - pad),
                    ).forEach { at ->
                        drawCircle(color = Color(0xFF3A2412), radius = stud * 1.15f, center = at)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color.White.copy(alpha = 0.75f), rim, Color(0xFF5A3A18)),
                                center = Offset(at.x - stud * 0.35f, at.y - stud * 0.35f),
                                radius = stud * 1.5f,
                            ),
                            radius = stud,
                            center = at,
                        )
                    }
                }
            },
        )
}

/**
 * Doctor Doom's forged-iron surface: etched runes, scorch and claw marks,
 * bevelled iron edges, and — on an active control — a flickering emerald
 * energy edge. Paints only; [reduceAnimation] freezes the flicker.
 */
@Composable
fun Modifier.forgedIronSurface(
    tokens: MobileThemeTokens,
    shape: RoundedCornerShape = RoundedCornerShape(tokens.cornerRadiusDp.dp),
    elevation: Dp = 6.dp,
    active: Boolean = false,
    reduceAnimation: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
): Modifier {
    val iron = rememberThemeTexture(ThemeTextureKind.RUNES, tokens)
    val card = Color(tokens.card)
    val emerald = Color(tokens.primary)
    val density = LocalDensity.current
    val radiusPx = with(density) { tokens.cornerRadiusDp.dp.toPx() }
    val corner = { CornerRadius(radiusPx, radiusPx) }
    val pressed = if (interactionSource != null) interactionSource.collectIsPressedAsState().value else false
    val squish by animateFloatAsState(
        targetValue = if (pressed && !reduceAnimation) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium),
        label = "ironPress",
    )
    val flickerState: State<Float> = if (active && !reduceAnimation) {
        val transition = rememberInfiniteTransition(label = "doomEnergy")
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 420, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "doomEnergyAlpha",
        )
    } else {
        remember { mutableFloatStateOf(if (active) 0.75f else 0f) }
    }
    val flicker = flickerState.value
    val runes = rememberRunesPattern()
    return this
        .graphicsLayer {
            scaleX = squish
            scaleY = squish
        }
        .shadow(elevation, shape, clip = false, ambientColor = Color(0x66000000), spotColor = Color(0x66000000))
        .clip(shape)
        .drawWithContent {
            drawRect(color = card)
            // Forged iron grain.
            drawTexture(iron, ThemeTextureKind.RUNES, alpha = 0.72f, tileDp = 280f)
            // Scorched corner and three claw marks.
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.42f), Color.Transparent),
                    center = Offset(size.width * 0.12f, size.height * 0.12f),
                    radius = size.minDimension * 0.55f,
                ),
            )
            val claw = Color.Black.copy(alpha = 0.34f)
            repeat(3) { index ->
                val x = size.width * 0.78f + index * size.minDimension * 0.045f
                drawLine(
                    color = claw,
                    start = Offset(x, size.height * 0.14f),
                    end = Offset(x + size.minDimension * 0.10f, size.height * 0.42f),
                    strokeWidth = 3.dp.toPx(),
                )
            }
            // Etched rune circle, faint under the content.
            drawRuneRing(
                color = emerald.copy(alpha = 0.26f),
                center = Offset(size.width * 0.5f, size.height * 0.5f),
                radius = size.minDimension * 0.36f,
                shimmer = 0f,
                runes = runes,
            )
            drawContent()
            // Bevelled iron edge.
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.30f),
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.48f),
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                ),
                cornerRadius = corner(),
                style = Stroke(width = 2.dp.toPx()),
            )
            if (active) {
                // Energy that flickers around the active control.
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            emerald.copy(alpha = 0.15f * flicker),
                            emerald.copy(alpha = 0.85f * flicker),
                            Color(0xFF9CFFB8).copy(alpha = 0.5f * flicker),
                            emerald.copy(alpha = 0.15f * flicker),
                        ),
                    ),
                    cornerRadius = corner(),
                    style = Stroke(width = 2.5.dp.toPx()),
                )
                drawRoundRect(
                    color = emerald.copy(alpha = 0.22f * flicker),
                    cornerRadius = corner(),
                    style = Stroke(width = 7.dp.toPx()),
                )
            }
        }
}

/** The surface a panel or control gets for [tokens], or null for the default look. */
@Composable
fun Modifier.themeSurface(
    tokens: MobileThemeTokens?,
    shape: RoundedCornerShape,
    elevation: Dp = 6.dp,
    active: Boolean = false,
    reduceAnimation: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
): Modifier = when {
    tokens == null -> this
    tokens.gramophoneCover -> woodenSurface(tokens, shape, elevation)
    tokens.doomSparkles -> forgedIronSurface(tokens, shape, elevation, active, reduceAnimation, interactionSource)
    tokens.clayShadows -> applyThemeSurface(tokens, shape, elevation, reduceAnimation, interactionSource)
    else -> this
}

/**
 * The wooden vintage gramophone, drawn over [artwork]'s slot only.
 *
 * Kept as a thin alias over [GramophoneRecordCover] so existing call sites
 * keep their arguments. The record slows to a stop on pause, the tonearm lifts
 * and lowers and tracks inward with [progress], dragging the record calls
 * [onSeek] with a 0..1 position, and a new [songKey] swaps the label.
 */
@Composable
fun SimpleGramophoneCover(
    tokens: MobileThemeTokens,
    isPlaying: Boolean,
    reduceAnimation: Boolean,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    onSeek: ((Float) -> Unit)? = null,
    songKey: Any? = null,
    artwork: @Composable () -> Unit,
) {
    GramophoneRecordCover(
        tokens = tokens,
        isPlaying = isPlaying,
        reduceAnimation = reduceAnimation,
        progress = progress,
        onSeek = onSeek,
        songKey = songKey,
        modifier = modifier,
        artwork = artwork,
    )
}

/**
 * Doctor Doom's arcane layer: forged-iron grain, glowing arcane circles,
 * etched runes, scorch and claw marks, sparkles, and a spell burst when
 * [burstKey] changes.
 *
 * Drawn on a plain Canvas with no touch handler of any kind: a touch that
 * lands on a rune or a sparkle reaches the button, slider or gesture
 * underneath it. The loop runs only while [running] is true — pass
 * [ThemeEffects.sparklesRunning], which is false with reduce-animation on or
 * while the player is not the visible screen.
 */
@Composable
fun DoomSparklesOverlay(
    tokens: MobileThemeTokens,
    running: Boolean,
    modifier: Modifier = Modifier,
    burstKey: Int = 0,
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
    val burst = remember { Animatable(0f) }
    LaunchedEffect(burstKey, running) {
        if (burstKey <= 0 || !running) return@LaunchedEffect
        burst.snapTo(0f)
        burst.animateTo(1f, tween(durationMillis = 700))
    }
    val spark = Color(tokens.primary)
    val second = Color(tokens.secondary)
    val runes = rememberThemeTexture(ThemeTextureKind.RUNES, tokens)
    val runePattern = rememberRunesPattern()
    Canvas(modifier.clipToBounds()) {
        // Forged iron base, then the arcane field.
        drawTexture(runes, ThemeTextureKind.RUNES, alpha = 0.42f, tileDp = 360f)
        val radius = size.minDimension * 0.32f
        val center = Offset(size.width * 0.5f, size.height * 0.48f)
        val shimmer = (timeMs / 1000f) * 0.28f
        if (running) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        spark.copy(alpha = 0.16f),
                        spark.copy(alpha = 0.06f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = radius * 1.7f,
                ),
                radius = radius * 1.7f,
                center = center,
            )
        }
        drawRuneRing(
            color = spark.copy(alpha = 0.44f),
            center = center,
            radius = radius,
            shimmer = shimmer,
            runes = runePattern,
        )
        drawRuneRing(
            color = second.copy(alpha = 0.20f),
            center = center,
            radius = radius * 0.62f,
            shimmer = -shimmer * 1.3f,
            runes = runePattern,
        )
        // Scorched claw marks in the corner.
        val claw = Color.Black.copy(alpha = 0.32f)
        repeat(3) { index ->
            val x = size.width * 0.10f + index * size.minDimension * 0.04f
            drawLine(
                color = claw,
                start = Offset(x, size.height * 0.10f),
                end = Offset(x + size.minDimension * 0.08f, size.height * 0.30f),
                strokeWidth = 3.dp.toPx(),
            )
        }
        sparkles.forEachIndexed { index, sparkle ->
            val at = ThemeEffects.sparklePosition(sparkle, timeMs, size.width, size.height)
            drawCircle(
                color = (if (index % 2 == 0) spark else second).copy(alpha = ThemeEffects.sparkleAlpha(sparkle, timeMs)),
                radius = sparkle.size.dp.toPx(),
                center = at,
            )
        }
        // Spell burst on tap: a spreading emerald ring and eight radial rays.
        val b = burst.value
        if (b > 0f && b < 1f) {
            val eased = 1f - (1f - b) * (1f - b)
            val burstRadius = size.minDimension * (0.10f + 0.52f * eased)
            val alpha = (1f - b).coerceIn(0f, 1f)
            drawCircle(
                color = spark.copy(alpha = alpha * 0.85f),
                radius = burstRadius,
                center = center,
                style = Stroke(width = 3.dp.toPx() * alpha + 1f),
            )
            drawCircle(
                color = Color(0xFFB9FFD0).copy(alpha = alpha * 0.45f),
                radius = burstRadius * 0.62f,
                center = center,
                style = Stroke(width = 1.5.dp.toPx()),
            )
            repeat(8) { ray ->
                val a = ray * 0.7853982f + timeMs / 1900f
                val inner = burstRadius * 0.78f
                val outer = burstRadius * 1.18f
                drawLine(
                    color = spark.copy(alpha = alpha * 0.75f),
                    start = Offset(center.x + cos(a) * inner, center.y + sin(a) * inner),
                    end = Offset(center.x + cos(a) * outer, center.y + sin(a) * outer),
                    strokeWidth = 2.dp.toPx(),
                )
            }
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
