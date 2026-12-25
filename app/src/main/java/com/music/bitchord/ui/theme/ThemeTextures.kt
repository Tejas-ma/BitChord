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

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt
import com.music.bitchord.R
import com.music.bitchord.themes.MobileThemeTokens
import com.music.bitchord.themes.MobileThemes
import com.music.bitchord.themes.ThemeTextureKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Where a theme's picture layer actually comes from. */
sealed interface ThemeTextureSource {
    /** No picture was found: the layer is drawn with plain brushes. */
    data object Procedural : ThemeTextureSource

    /** One of the app's own drawables. Always available, online or not. */
    data class Bundled(val resId: Int) : ThemeTextureSource

    /** A file the user downloaded or imported into the theme cache. */
    data class Cached(val file: File) : ThemeTextureSource
}

/**
 * Resolves a theme's optional texture references to a picture.
 *
 * The lookup is deliberately narrow. A reference is a name, never a path or a
 * URL (see [MobileThemes.normalizeTextureRef]); a `cache:` name is looked for
 * only inside `filesDir/themes/textures`, and anything else is matched against
 * the app's bundled drawables. A name that resolves to nothing is not an
 * error: the caller draws the procedural layer instead, so a theme keeps its
 * colours and layout with no network and no extra file.
 *
 * Every decision here is a pure function of the tokens, the cache folder and
 * the bundle, so it can be tested without a device.
 */
object ThemeTextures {

    /** The prefix for an app-bundled picture; a bare name means the same. */
    const val BUNDLED_PREFIX = "bundled:"

    /** The prefix for a picture in the theme cache folder. */
    const val CACHE_PREFIX = "cache:"

    /** The app drawables a theme may name by folder-less name. */
    private val bundled: Map<String, Int> = mapOf(
        "wood_oak" to R.drawable.theme_texture_wood_oak,
        "doom_runes" to R.drawable.theme_texture_doom_runes,
        "clay_grain" to R.drawable.theme_texture_clay_grain,
    )

    /** The built-in name for a layer, used when a theme names none. */
    fun defaultName(kind: ThemeTextureKind): String = when (kind) {
        ThemeTextureKind.WOOD -> "wood_oak"
        ThemeTextureKind.VINYL -> "wood_oak"
        ThemeTextureKind.RUNES -> "doom_runes"
        ThemeTextureKind.CLAY -> "clay_grain"
    }

    /**
     * The layer a theme's feature flags imply, so the three shipped looks are
     * textured without the published files having to mention a picture.
     */
    fun impliedKind(tokens: MobileThemeTokens): ThemeTextureKind? = when {
        tokens.gramophoneCover -> ThemeTextureKind.WOOD
        tokens.doomSparkles -> ThemeTextureKind.RUNES
        tokens.clayShadows -> ThemeTextureKind.CLAY
        else -> null
    }

    /** The theme's own reference, or the built-in name for [kind]. */
    fun refFor(kind: ThemeTextureKind, tokens: MobileThemeTokens): String =
        tokens.textures.refFor(kind) ?: defaultName(kind)

    /**
     * A bundled resource for [ref], or null when the reference is not one.
     * `bundled:` and a bare name are the same lookup.
     */
    fun bundledResId(ref: String?): Int? {
        val name = ref?.removePrefix(BUNDLED_PREFIX)?.trim()?.lowercase() ?: return null
        if (name.isEmpty() || name.contains(":") || name.contains('/')) return null
        return bundled[name]
    }

    /**
     * The source to load for [kind], in priority order: a cached file the
     * reference names, a bundled drawable the reference names, the built-in
     * drawable for this kind, then the procedural fallback.
     *
     * Never throws: an unreadable cache folder yields the bundled layer, and a
     * build with no bundled picture yields [ThemeTextureSource.Procedural].
     */
    fun sourceFor(
        kind: ThemeTextureKind,
        tokens: MobileThemeTokens,
        cacheDir: File?,
    ): ThemeTextureSource {
        val ref = refFor(kind, tokens)
        if (ref.startsWith(CACHE_PREFIX)) {
            val name = ref.removePrefix(CACHE_PREFIX)
            val file = runCatching { File(cacheDir, name) }.getOrNull()
            if (file != null && file.isFile) return ThemeTextureSource.Cached(file)
        }
        bundledResId(ref)?.let { return ThemeTextureSource.Bundled(it) }
        bundledResId(defaultName(kind))?.let { return ThemeTextureSource.Bundled(it) }
        return ThemeTextureSource.Procedural
    }

    /** The cache folder pictures are kept in, next to the theme files. */
    fun cacheDir(context: Context): File =
        File(File(context.filesDir, "themes"), "textures")

    /**
     * Decodes a source on the IO dispatcher. A missing or corrupt file is a
     * null picture, never an exception at the caller.
     */
    suspend fun load(context: Context, source: ThemeTextureSource): ImageBitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                when (source) {
                    ThemeTextureSource.Procedural -> null
                    is ThemeTextureSource.Bundled ->
                        BitmapFactory.decodeResource(context.resources, source.resId)?.asImageBitmap()
                    is ThemeTextureSource.Cached ->
                        BitmapFactory.decodeFile(source.file.absolutePath)?.asImageBitmap()
                }
            }.getOrNull()
        }

    /**
     * The most a picture layer is drawn at. A body line keeps its WCAG ratio
     * over the result because the picture never takes over the surface.
     */
    const val MAX_TEXTURE_ALPHA = 0.28f

    /** The wash colour laid under a picture, always the theme background. */
    fun wash(tokens: MobileThemeTokens): Color = Color(tokens.background)

    /** How hard the picture is drawn, per layer, before [MAX_TEXTURE_ALPHA]. */
    fun alphaFor(kind: ThemeTextureKind): Float = when (kind) {
        ThemeTextureKind.WOOD -> 0.28f
        ThemeTextureKind.RUNES -> 0.22f
        ThemeTextureKind.CLAY -> 0.10f
        ThemeTextureKind.VINYL -> 0.18f
    }

    /**
     * The colour a text-bearing surface reaches after the picture is laid over
     * the theme background. The app keeps a readable onSurface over this, not
     * merely over the flat background.
     */
    fun compositedBackground(tokens: MobileThemeTokens, kind: ThemeTextureKind): Long =
        MobileThemes.blend(textureTint(kind), tokens.background, alphaFor(kind))

    /** A representative colour of each bundled picture, for contrast checks. */
    fun textureTint(kind: ThemeTextureKind): Long = when (kind) {
        ThemeTextureKind.WOOD -> 0xFF6B4A2FL
        ThemeTextureKind.RUNES -> 0xFF22C55EL
        ThemeTextureKind.CLAY -> 0xFFE8DCD2L
        ThemeTextureKind.VINYL -> 0xFF1A1A1AL
    }

    /**
     * True when the theme's text is still readable over the textured
     * background. A theme whose text fails here is forced back to a flat
     * surface, so a picture cannot break accessibility.
     */
    fun textStaysReadable(tokens: MobileThemeTokens, kind: ThemeTextureKind): Boolean =
        MobileThemes.contrastRatio(tokens.onSurface, compositedBackground(tokens, kind)) >=
            MobileThemes.BODY_CONTRAST

}

/**
 * Draws the picture as uniform, density-sized tiles instead of stretching it
 * to the bounds or repeating its pixels one-for-one at native resolution. The
 * source pictures are 1024 px and seamless; a 420 dp tile keeps the grain at a
 * believable scale on a phone and means a full-screen page shows a handful of
 * joins rather than dozens. [alpha] defaults to the per-kind backdrop value,
 * which is capped by [ThemeTextures.MAX_TEXTURE_ALPHA].
 */
fun DrawScope.drawTexture(
    image: ImageBitmap?,
    kind: ThemeTextureKind,
    alpha: Float = ThemeTextures.alphaFor(kind).coerceAtMost(ThemeTextures.MAX_TEXTURE_ALPHA),
    tileDp: Float = 420f,
) {
    if (image == null) return
    val tile = tileDp.dp.toPx().coerceAtLeast(1f)
    val side = tile.roundToInt().coerceAtLeast(1)
    val dstSize = IntSize(side, side)
    val a = alpha.coerceIn(0f, 1f)
    if (a <= 0f) return
    // Offset each kind slightly so two pictures never line up in a visible grid.
    val seed = (kind.ordinal + 1) * 0.173f
    val startX = -tile * (0.35f + (seed % 0.4f))
    val startY = -tile * (0.35f + ((seed * 2f) % 0.4f))
    clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height) {
        var y = startY
        while (y < size.height) {
            var x = startX
            while (x < size.width) {
                drawImage(
                    image = image,
                    dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                    dstSize = dstSize,
                    alpha = a,
                    filterQuality = FilterQuality.Medium,
                )
                x += tile
            }
            y += tile
        }
    }
}

/** Paints the themed page: base colour, seam wash, picture, and material light. */
fun DrawScope.drawThemeBackdrop(
    tokens: MobileThemeTokens,
    kind: ThemeTextureKind,
    image: ImageBitmap?,
) {
    drawRect(color = Color(tokens.background))
    // A wash of the theme background keeps the picture from taking the
    // surface's contrast with it.
    drawRect(color = ThemeTextures.wash(tokens).copy(alpha = 0.55f))
    drawTexture(image, kind)
    when (kind) {
        ThemeTextureKind.WOOD -> {
            // Long plank seams, a varnish sweep from the top-left light, and
            // thin brass inlay lines: oak furniture rather than a flat panel.
            val plank = 190.dp.toPx()
            var y = plank * 0.5f
            while (y < size.height) {
                drawRect(
                    color = Color.Black.copy(alpha = 0.22f),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, y),
                    size = androidx.compose.ui.geometry.Size(size.width, 2.dp.toPx()),
                )
                drawRect(
                    color = Color.White.copy(alpha = 0.08f),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, y + 2.dp.toPx()),
                    size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()),
                )
                y += plank
            }
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.18f, size.height * 0.08f),
                    radius = size.maxDimension * 0.9f,
                ),
            )
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.72f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.30f),
                ),
            )
            val brass = Color(tokens.primary).copy(alpha = 0.14f)
            drawRect(
                color = brass,
                topLeft = androidx.compose.ui.geometry.Offset(0f, 18.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(size.width, 1.5.dp.toPx()),
            )
            drawRect(
                color = brass,
                topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - 20.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(size.width, 1.5.dp.toPx()),
            )
        }
        ThemeTextureKind.RUNES -> {
            // Emerald edge light and scorched claw marks, under the content.
            val accent = Color(tokens.primary).copy(alpha = 0.12f)
            drawRect(
                brush = Brush.verticalGradient(
                    0f to accent,
                    0.18f to Color.Transparent,
                    0.82f to Color.Transparent,
                    1f to accent,
                ),
            )
            val claw = Color.Black.copy(alpha = 0.26f)
            val unit = size.minDimension
            repeat(4) { i ->
                val x = size.width * (0.72f + i * 0.035f)
                val y = size.height * 0.22f
                drawLine(
                    color = claw,
                    start = androidx.compose.ui.geometry.Offset(x, y),
                    end = androidx.compose.ui.geometry.Offset(x + unit * 0.10f, y + unit * 0.24f),
                    strokeWidth = 5.dp.toPx(),
                )
            }
            val runes = rememberRunesPattern()
            drawRuneRing(
                color = Color(tokens.primary).copy(alpha = 0.10f),
                center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.48f),
                radius = size.minDimension * 0.34f,
                shimmer = 0f,
                runes = runes,
            )
        }
        ThemeTextureKind.CLAY, ThemeTextureKind.VINYL -> {
            // Moulded clay: soft blobs with one light from the top-left, and
            // the grain already laid above them.
            val light = androidx.compose.ui.geometry.Offset(size.width * 0.24f, size.height * 0.18f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
                    center = light,
                    radius = size.maxDimension * 0.85f,
                ),
            )
            repeat(5) { index ->
                val cx = size.width * ((index * 0.23f + 0.12f) % 1f)
                val cy = size.height * ((index * 0.37f + 0.16f) % 1f)
                val r = size.minDimension * (0.13f + (index % 3) * 0.035f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(cx - r * 0.35f, cy - r * 0.35f),
                        radius = r,
                    ),
                    radius = r,
                    center = androidx.compose.ui.geometry.Offset(cx, cy),
                )
                drawCircle(
                    color = Color.Black.copy(alpha = 0.06f),
                    radius = r * 0.94f,
                    center = androidx.compose.ui.geometry.Offset(cx + r * 0.08f, cy + r * 0.10f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
                )
            }
        }
    }
}

/** Deterministic rune strokes, shared by the backdrop and the Doom overlay. */
internal fun rememberRunesPattern(): List<List<androidx.compose.ui.geometry.Offset>> = List(8) { index ->
    val a = index * 0.7853982f
    listOf(
        androidx.compose.ui.geometry.Offset(cos(a), sin(a)),
        androidx.compose.ui.geometry.Offset(-sin(a) * 0.6f, cos(a) * 0.6f),
        androidx.compose.ui.geometry.Offset(cos(a + 0.4f) * 0.5f, sin(a + 0.4f) * 0.5f),
    )
}

/** Draws a rotating arcane ring with rune ticks around it. Pure paint. */
internal fun DrawScope.drawRuneRing(
    color: Color,
    center: androidx.compose.ui.geometry.Offset,
    radius: Float,
    shimmer: Float,
    runes: List<List<androidx.compose.ui.geometry.Offset>>,
) {
    val stroke = 1.4.dp.toPx()
    drawCircle(color = color, radius = radius, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
    drawCircle(color = color.copy(alpha = color.alpha * 0.6f), radius = radius * 0.82f, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 0.6f))
    drawCircle(color = color.copy(alpha = color.alpha * 0.35f), radius = radius * 1.14f, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 0.5f))
    runes.forEachIndexed { index, rune ->
        val angle = index * 0.7853982f + shimmer
        val base = androidx.compose.ui.geometry.Offset(center.x + cos(angle) * radius, center.y + sin(angle) * radius)
        val runeColor = color.copy(alpha = (color.alpha * (0.6f + 0.4f * sin(shimmer * 2f + index))).coerceIn(0f, 1f))
        rune.forEach { point ->
            drawLine(
                color = runeColor,
                start = base,
                end = androidx.compose.ui.geometry.Offset(base.x + point.x * radius * 0.09f, base.y + point.y * radius * 0.09f),
                strokeWidth = stroke,
            )
        }
    }
}

private fun cos(v: Float): Float = kotlin.math.cos(v.toDouble()).toFloat()
private fun sin(v: Float): Float = kotlin.math.sin(v.toDouble()).toFloat()

/**
 * The picture for [kind], decoded off the main thread and held while the
 * theme and the resolved source stay the same. Null until decoded, and null
 * when no picture exists — the caller then draws its flat layer.
 */
@Composable
fun rememberThemeTexture(kind: ThemeTextureKind, tokens: MobileThemeTokens): ImageBitmap? {
    val context = LocalContext.current
    val cache = remember(context) { ThemeTextures.cacheDir(context) }
    val source = remember(tokens.id, tokens.textures, kind) {
        ThemeTextures.sourceFor(kind, tokens, cache)
    }
    return produceState<ImageBitmap?>(initialValue = null, key1 = source) {
        value = ThemeTextures.load(context, source)
    }.value
}

/**
 * The theme's page surface, drawn behind the content: the background colour,
 * the theme's picture (wood, runes or clay grain) and, for Doctor Doom, a soft
 * emerald edge. The modifier only paints — it adds no pointer handler — so
 * every row and button on the page keeps its own touch behaviour.
 *
 * The picture is skipped entirely when the theme's own text would not clear
 * its WCAG ratio over it, which leaves the flat colour in place.
 */
@Composable
fun Modifier.themeBackdrop(tokens: MobileThemeTokens?): Modifier {
    if (tokens == null) return this
    val kind = ThemeTextures.impliedKind(tokens) ?: return this
    val image = rememberThemeTexture(kind, tokens)
    if (!ThemeTextures.textStaysReadable(tokens, kind)) return this
    return this.drawBehind { drawThemeBackdrop(tokens, kind, image) }
}
