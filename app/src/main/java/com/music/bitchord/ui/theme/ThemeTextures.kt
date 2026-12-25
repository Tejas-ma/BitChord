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
import androidx.compose.ui.platform.LocalContext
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

/** Draws a tiled picture, or nothing when there is no picture. */
fun DrawScope.drawTexture(image: ImageBitmap?, kind: ThemeTextureKind) {
    if (image == null) return
    val shader = ImageShader(image, TileMode.Repeated, TileMode.Repeated)
    drawRect(
        brush = ShaderBrush(shader),
        alpha = ThemeTextures.alphaFor(kind).coerceAtMost(ThemeTextures.MAX_TEXTURE_ALPHA),
    )
}

/** Paints the themed page: flat background, wash, picture, and an edge tint. */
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
    if (kind == ThemeTextureKind.RUNES) {
        // Emerald edge accents, under the content and out of the way.
        val accent = Color(tokens.primary).copy(alpha = 0.12f)
        drawRect(
            brush = Brush.verticalGradient(
                0f to accent,
                0.18f to Color.Transparent,
                0.82f to Color.Transparent,
                1f to accent,
            ),
        )
    }
}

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
