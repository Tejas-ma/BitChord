/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.themes

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The mobile `.bitlook` theme format, as the `Tejas-ma/BitChordThemes--Mobile`
 * repository publishes it.
 *
 * A theme is one JSON document: a `platform`, a `baseMode`, the three feature
 * switches, a handful of surfaces, two accents and the two system-bar flags.
 * Everything here is platform-free — a colour is a packed `0xAARRGGBB` Long,
 * not a Compose `Color` — so the parser and its contrast rules are testable on
 * the JVM and can be shared by every target.
 *
 * A theme that is not `platform == "mobile"`, is not valid JSON, or names a
 * colour that cannot be read falls back to [MobileThemes.DEFAULT], the app's
 * own dark look. A theme is never half applied.
 */
/** The four picture layers a textured theme can name. */
enum class ThemeTextureKind { WOOD, VINYL, RUNES, CLAY }

/**
 * Optional raster textures a theme can point at, one reference per layer.
 *
 * A reference is a short, safe name, optionally prefixed `bundled:` or
 * `cache:`. It is never a URL and never a path: the app resolves it against
 * its own bundled drawables and its theme cache folder, and falls back to the
 * built-in procedural layer when the name is missing or unsafe. A theme that
 * names no textures still gets the layer its feature flags imply.
 */
data class ThemeTextureRefs(
    val wood: String? = null,
    val vinyl: String? = null,
    val runes: String? = null,
    val clay: String? = null,
) {
    fun refFor(kind: ThemeTextureKind): String? = when (kind) {
        ThemeTextureKind.WOOD -> wood
        ThemeTextureKind.VINYL -> vinyl
        ThemeTextureKind.RUNES -> runes
        ThemeTextureKind.CLAY -> clay
    }

    val isEmpty: Boolean get() = wood == null && vinyl == null && runes == null && clay == null
}

data class MobileThemeTokens(
    val id: String,
    val name: String,
    val baseMode: ThemeBaseMode,
    val cornerRadiusDp: Float,
    /** Soft clay elevation, gradient and border on cards and containers. */
    val clayShadows: Boolean,
    /** The wooden gramophone platter in place of a square cover. */
    val gramophoneCover: Boolean,
    /** Doctor Doom's sparkles over the player. */
    val doomSparkles: Boolean,
    val background: Long,
    val surface: Long,
    val card: Long,
    val onSurface: Long,
    val sheetScrimAlpha: Float,
    val glassAlpha: Float,
    val borderColor: Long,
    val borderAlpha: Float,
    val primary: Long,
    val secondary: Long,
    val waveformStart: Long,
    val waveformEnd: Long,
    val lightStatusBarIcons: Boolean,
    val lightNavBarIcons: Boolean,
    /** Picture layers the theme names; empty means the feature defaults. */
    val textures: ThemeTextureRefs = ThemeTextureRefs(),
)

/** Whether a theme is a dark or a light look. Pinned; the OS setting cannot change it. */
enum class ThemeBaseMode { DARK, LIGHT }

/** One entry of `catalog.json`: what a theme is called and where its file lives. */
data class ThemeCatalogEntry(
    val id: String,
    val name: String,
    val path: String,
)

object MobileThemes {

    /**
     * The app's own dark obsidian glassmorphism, used whenever a file is
     * missing, invalid, or for another platform.
     */
    val DEFAULT = MobileThemeTokens(
        id = "default",
        name = "Obsidian",
        baseMode = ThemeBaseMode.DARK,
        cornerRadiusDp = 14f,
        clayShadows = false,
        gramophoneCover = false,
        doomSparkles = false,
        background = 0xFF0B0D12,
        surface = 0xFF09090D,
        card = 0xFF14161C,
        onSurface = 0xFFF5F7FA,
        sheetScrimAlpha = 0.70f,
        glassAlpha = 0.80f,
        borderColor = 0xFFFFFFFF,
        borderAlpha = 0.10f,
        primary = 0xFFFFFFFF,
        secondary = 0xFF8E8E93,
        waveformStart = 0xFFFFFFFF,
        waveformEnd = 0xFF8E8E93,
        lightStatusBarIcons = false,
        lightNavBarIcons = false,
    )

    /**
     * The colours text snaps to when a theme's own pair cannot be read.
     * Chosen against the darkest and lightest surfaces the format allows.
     */
    const val READABLE_ON_DARK = 0xFFF5F7FAL
    const val READABLE_ON_LIGHT = 0xFF14161AL

    /** The contrast a body line needs, and the one a large heading needs (WCAG AA). */
    const val BODY_CONTRAST = 4.5
    const val HEADING_CONTRAST = 3.0

    /** The longest texture reference a theme may carry. */
    const val MAX_TEXTURE_REF_LENGTH = 80

    /**
     * A texture reference, or null when the text is not one this app will
     * resolve. Only letters, digits, `_`, `-`, `.` and `:` are allowed, `..`
     * is refused, and so is anything longer than [MAX_TEXTURE_REF_LENGTH].
     * This keeps a theme from naming a URL or escaping its cache folder.
     */
    fun normalizeTextureRef(raw: String?): String? {
        val text = raw?.trim()?.lowercase() ?: return null
        if (text.isEmpty() || text.length > MAX_TEXTURE_REF_LENGTH) return null
        if (text.contains("..")) return null
        if (!text.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' || it == ':' }) return null
        return text
    }

    /** Secondary labels never go below this alpha over their surface. */
    const val SECONDARY_ALPHA_FLOOR = 0.72f

    private const val MAX_CORNER_RADIUS_DP = 40f
    private const val MIN_CORNER_RADIUS_DP = 0f

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The catalog's theme list, or an empty list for a file this build cannot
     * read or one that is not the mobile catalog.
     */
    fun parseCatalog(text: String): List<ThemeCatalogEntry> {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyList()
        if (root["platform"].stringOrNull()?.equals("mobile", ignoreCase = true) != true) return emptyList()
        val themes = root["themes"]?.jsonArray ?: return emptyList()
        return themes.mapNotNull { element ->
            val theme = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = theme["id"].stringOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val path = theme["path"].stringOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ThemeCatalogEntry(
                id = id,
                name = theme["name"].stringOrNull() ?: id,
                path = path,
            )
        }
    }

    /**
     * A theme parsed from its file, or null when the file is another
     * platform's, is not JSON, or is missing a colour that cannot be guessed.
     * Missing optional keys take the defaults below rather than failing.
     */
    fun parse(text: String): MobileThemeTokens? {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        if (root["platform"].stringOrNull()?.equals("mobile", ignoreCase = true) != true) return null
        val surfaces = root["surfaces"]?.asObject() ?: return null
        val accents = root["accents"]?.asObject() ?: return null
        val features = root["features"]?.asObject()
        val systemBars = root["systemBars"]?.asObject()

        val background = surfaces["background"].colorOrNull() ?: return null
        val surface = surfaces["surface"].colorOrNull() ?: background
        val card = surfaces["card"].colorOrNull() ?: surface
        val onSurface = surfaces["onSurface"].colorOrNull() ?: return null

        return MobileThemeTokens(
            id = root["id"].stringOrNull()?.takeIf { it.isNotBlank() } ?: "theme",
            name = root["name"].stringOrNull() ?: "Theme",
            baseMode = when (root["baseMode"].stringOrNull()?.lowercase()) {
                "light" -> ThemeBaseMode.LIGHT
                "dark" -> ThemeBaseMode.DARK
                // A surface that is mostly black is a dark look, whatever the
                // file forgot to say.
                else -> if (relativeLuminance(background) < 0.5) ThemeBaseMode.DARK else ThemeBaseMode.LIGHT
            },
            cornerRadiusDp = root["cornerRadiusDp"].floatOrNull()
                ?.coerceIn(MIN_CORNER_RADIUS_DP, MAX_CORNER_RADIUS_DP)
                ?: DEFAULT.cornerRadiusDp,
            clayShadows = features.booleanOrNull("useClayShadows", false),
            gramophoneCover = features.booleanOrNull("useGramophoneCover", false),
            doomSparkles = features.booleanOrNull("useDoomSparkles", false),
            background = background,
            surface = surface,
            card = card,
            onSurface = onSurface,
            sheetScrimAlpha = surfaces["sheetScrimAlpha"].floatOrNull()?.coerceIn(0f, 1f)
                ?: DEFAULT.sheetScrimAlpha,
            glassAlpha = surfaces["glassAlpha"].floatOrNull()?.coerceIn(0f, 1f) ?: DEFAULT.glassAlpha,
            borderColor = surfaces["borderColor"].colorOrNull() ?: DEFAULT.borderColor,
            borderAlpha = surfaces["borderAlpha"].floatOrNull()?.coerceIn(0f, 1f) ?: DEFAULT.borderAlpha,
            primary = accents["primary"].colorOrNull() ?: onSurface,
            secondary = accents["secondary"].colorOrNull() ?: onSurface,
            waveformStart = accents["waveformStart"].colorOrNull() ?: accents["primary"].colorOrNull() ?: onSurface,
            waveformEnd = accents["waveformEnd"].colorOrNull() ?: accents["secondary"].colorOrNull() ?: onSurface,
            // Light-appearance bars mean dark glyphs, so a light theme wants
            // these on and a dark one off unless the file says otherwise.
            lightStatusBarIcons = systemBars.booleanOrNull(
                "lightStatusBarIcons",
                (if (root["baseMode"].stringOrNull()?.lowercase() == "light") true else false),
            ),
            lightNavBarIcons = systemBars.booleanOrNull(
                "lightNavBarIcons",
                (if (root["baseMode"].stringOrNull()?.lowercase() == "light") true else false),
            ),
            textures = parseTextureRefs(root["textures"]?.asObject()),
        )
    }

    /**
     * [tokens] with body text guaranteed readable on the surfaces it sits on.
     *
     * The theme's own `onSurface` is kept when it passes [BODY_CONTRAST]
     * against the background, the surface **and** the card. When it fails on
     * any of them — the reported case is a theme whose text colour is its
     * background colour — the text snaps to [READABLE_ON_DARK] or
     * [READABLE_ON_LIGHT], chosen by the surface it sits on, which are both
     * clear of 4.5:1 on everything the format can express. Secondary labels
     * keep their own colour and are lifted to [SECONDARY_ALPHA_FLOOR] instead.
     */
    fun enforceReadableText(tokens: MobileThemeTokens): MobileThemeTokens {
        val snaps = tokens.baseMode == ThemeBaseMode.DARK
        var result = tokens
        if (!isReadableText(tokens.onSurface, tokens.background) ||
            !isReadableText(tokens.onSurface, tokens.surface) ||
            !isReadableText(tokens.onSurface, tokens.card)
        ) {
            result = result.copy(
                onSurface = if (snaps) READABLE_ON_DARK else READABLE_ON_LIGHT,
            )
        }
        // A secondary tint that cannot be read is replaced by the (now
        // readable) text colour held at [SECONDARY_ALPHA_FLOOR] — the floor is
        // a minimum opacity, so a label is never drawn fainter than that over
        // its surface. Labels are judged at the large-text ratio: they are
        // there to be found, not read a line at a time.
        val secondary = tokens.secondary
        val secondaryReadable = contrastRatio(secondary, tokens.surface) >= HEADING_CONTRAST &&
            contrastRatio(secondary, tokens.background) >= HEADING_CONTRAST
        if (!secondaryReadable) {
            result = result.copy(
                secondary = blend(result.onSurface, tokens.surface, SECONDARY_ALPHA_FLOOR),
            )
        }
        return result
    }

    /** The alpha a secondary label is drawn at, never below the floor. */
    const val SECONDARY_TEXT_ALPHA: Float = SECONDARY_ALPHA_FLOOR

    /** WCAG 2.1 relative luminance of a packed `0xAARRGGBB` colour, 0..1. */
    fun relativeLuminance(color: Long): Double {
        val r = channel(color, 16)
        val g = channel(color, 8)
        val b = channel(color, 0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** WCAG 2.1 contrast ratio between two colours: 1.0 to 21.0. */
    fun contrastRatio(a: Long, b: Long): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /** True when [text] over [background] clears [BODY_CONTRAST]. */
    fun isReadableText(text: Long, background: Long): Boolean =
        contrastRatio(text, background) >= BODY_CONTRAST

    private fun channel(color: Long, shift: Int): Double {
        val value = ((color shr shift) and 0xFF).toDouble() / 255.0
        return if (value <= 0.03928) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }

    /** [color] drawn at [alpha] over [backing], as a fully opaque colour. */
    fun blend(color: Long, backing: Long, alpha: Float): Long {
        val a = alpha.coerceIn(0f, 1f)
        fun channel(shift: Int): Long {
            val fg = (color shr shift) and 0xFF
            val bg = (backing shr shift) and 0xFF
            return (fg * a + bg * (1f - a)).roundToInt().toLong().coerceIn(0L, 255L) shl shift
        }
        return 0xFF000000L or channel(16) or channel(8) or channel(0)
    }

    /**
     * The `textures` object, read safely: an unsafe or missing reference is
     * simply absent, so the app draws the built-in layer instead of failing
     * the whole theme over one optional picture.
     */
    private fun parseTextureRefs(objects: JsonObject?): ThemeTextureRefs =
        ThemeTextureRefs(
            wood = normalizeTextureRef(objects.stringOrNull("wood")),
            vinyl = normalizeTextureRef(objects.stringOrNull("vinyl")),
            runes = normalizeTextureRef(objects.stringOrNull("runes")),
            clay = normalizeTextureRef(objects.stringOrNull("clay")),
        )

    private fun JsonObject?.stringOrNull(key: String): String? =
        runCatching { this?.get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun kotlinx.serialization.json.JsonElement?.asObject(): JsonObject? =
        runCatching { this?.jsonObject }.getOrNull()

    private fun kotlinx.serialization.json.JsonElement?.stringOrNull(): String? =
        runCatching { this?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun kotlinx.serialization.json.JsonElement?.floatOrNull(): Float? =
        runCatching { this?.jsonPrimitive?.doubleOrNull?.toFloat() }.getOrNull()

    private fun kotlinx.serialization.json.JsonElement?.colorOrNull(): Long? {
        val text = this.stringOrNull()?.trim() ?: return null
        if (!text.startsWith("#")) return null
        val hex = text.removePrefix("#")
        if (hex.length != 6 && hex.length != 8) return null
        val value = hex.toLongOrNull(16) ?: return null
        return if (hex.length == 6) 0xFF000000L or value else value
    }

    private fun JsonObject?.booleanOrNull(key: String, fallback: Boolean): Boolean =
        runCatching { this?.get(key)?.jsonPrimitive?.booleanOrNull }.getOrNull() ?: fallback
}
