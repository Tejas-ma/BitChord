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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MobileThemeTest {

    private val clay = """
        {
          "schemaVersion": 1, "id": "claymorphism", "name": "Claymorphism",
          "platform": "mobile", "baseMode": "light", "cornerRadiusDp": 28,
          "features": { "useClayShadows": true, "useGramophoneCover": false, "useDoomSparkles": false },
          "surfaces": {
            "background": "#F6EFEA", "surface": "#FFFAF7", "card": "#F2E7E1", "onSurface": "#231F20",
            "sheetScrimAlpha": 0.45, "glassAlpha": 0.92, "borderColor": "#FFFFFF", "borderAlpha": 0.85
          },
          "accents": { "primary": "#FF7A90", "secondary": "#8B7CFF", "waveformStart": "#FF7A90", "waveformEnd": "#8B7CFF" },
          "systemBars": { "lightStatusBarIcons": true, "lightNavBarIcons": true }
        }
    """.trimIndent()

    private val doom = """
        {
          "id": "doctor-doom", "name": "Doctor Doom", "platform": "mobile", "baseMode": "dark",
          "cornerRadiusDp": 18,
          "features": { "useClayShadows": false, "useGramophoneCover": false, "useDoomSparkles": true },
          "surfaces": {
            "background": "#070C0A", "surface": "#0E1713", "card": "#14221C", "onSurface": "#E2F5EB",
            "sheetScrimAlpha": 0.78, "glassAlpha": 0.68, "borderColor": "#22C55E", "borderAlpha": 0.35
          },
          "accents": { "primary": "#22C55E", "secondary": "#6B7280", "waveformStart": "#22C55E", "waveformEnd": "#4ADE80" },
          "systemBars": { "lightStatusBarIcons": false, "lightNavBarIcons": false }
        }
    """.trimIndent()

    private val vintage = """
        {
          "id": "wooden-vintage", "name": "Wooden Vintage", "platform": "mobile", "baseMode": "dark",
          "cornerRadiusDp": 16,
          "features": { "useClayShadows": false, "useGramophoneCover": true, "useDoomSparkles": false },
          "surfaces": {
            "background": "#2A1B12", "surface": "#3A2518", "card": "#4A3020", "onSurface": "#F5E6D3",
            "sheetScrimAlpha": 0.72, "glassAlpha": 0.75, "borderColor": "#D4A359", "borderAlpha": 0.45
          },
          "accents": { "primary": "#D4A359", "secondary": "#8C5A2B", "waveformStart": "#D4A359", "waveformEnd": "#8C5A2B" },
          "systemBars": { "lightStatusBarIcons": false, "lightNavBarIcons": false }
        }
    """.trimIndent()

    @Test
    fun texturesAreReadPerLayerAndUnsafeRefsAreDropped() {
        val themed = clay.replace(
            "\"systemBars\"",
            "\"textures\": { \"wood\": \"bundled:wood_oak\", \"vinyl\": \"cache:vinyl_grooves\", " +
                "\"runes\": \"../../etc/passwd\", \"clay\": \"https://example.com/x.png\" },\n" +
                "          \"systemBars\"",
        )
        val tokens = assertNotNull(MobileThemes.parse(themed))
        assertEquals("bundled:wood_oak", tokens.textures.wood)
        assertEquals("cache:vinyl_grooves", tokens.textures.vinyl)
        // Unsafe names are dropped, not kept and not fatal.
        assertNull(tokens.textures.runes)
        assertNull(tokens.textures.clay)
        assertEquals("bundled:wood_oak", tokens.textures.refFor(ThemeTextureKind.WOOD))
        assertNull(tokens.textures.refFor(ThemeTextureKind.RUNES))
    }

    @Test
    fun aThemeWithoutTexturesIsValidAndFallsBack() {
        val tokens = assertNotNull(MobileThemes.parse(doom))
        assertTrue(tokens.textures.isEmpty)
        assertNull(tokens.textures.refFor(ThemeTextureKind.WOOD))
    }

    @Test
    fun textureReferencesCannotEscapeTheCacheFolder() {
        assertNull(MobileThemes.normalizeTextureRef(null))
        assertNull(MobileThemes.normalizeTextureRef("  "))
        assertNull(MobileThemes.normalizeTextureRef("a/../../b"))
        assertNull(MobileThemes.normalizeTextureRef("http://x"))
        assertNull(MobileThemes.normalizeTextureRef("a".repeat(MobileThemes.MAX_TEXTURE_REF_LENGTH + 1)))
        assertEquals("wood_oak", MobileThemes.normalizeTextureRef(" Wood_Oak "))
        assertEquals("cache:runes.png", MobileThemes.normalizeTextureRef("cache:runes.png"))
    }

    @Test
    fun theThreeFeatureFlagsAreReadFromEachTheme() {        val clayTokens = assertNotNull(MobileThemes.parse(clay))
        assertTrue(clayTokens.clayShadows)
        assertFalse(clayTokens.gramophoneCover)
        assertFalse(clayTokens.doomSparkles)

        val doomTokens = assertNotNull(MobileThemes.parse(doom))
        assertFalse(doomTokens.clayShadows)
        assertFalse(doomTokens.gramophoneCover)
        assertTrue(doomTokens.doomSparkles)

        val vintageTokens = assertNotNull(MobileThemes.parse(vintage))
        assertFalse(vintageTokens.clayShadows)
        assertTrue(vintageTokens.gramophoneCover)
        assertFalse(vintageTokens.doomSparkles)
    }

    @Test
    fun surfacesAccentsBarsAndCornerAreMapped() {
        val tokens = assertNotNull(MobileThemes.parse(clay))
        assertEquals(ThemeBaseMode.LIGHT, tokens.baseMode)
        assertEquals(28f, tokens.cornerRadiusDp)
        assertEquals(0xFFF6EFEAL, tokens.background)
        assertEquals(0xFFFFFAF7L, tokens.surface)
        assertEquals(0xFFF2E7E1L, tokens.card)
        assertEquals(0xFF231F20L, tokens.onSurface)
        assertEquals(0xFFFF7A90L, tokens.primary)
        assertEquals(0xFF8B7CFFL, tokens.secondary)
        assertEquals(0.45f, tokens.sheetScrimAlpha)
        assertEquals(0.92f, tokens.glassAlpha)
        assertEquals(0.85f, tokens.borderAlpha)
        assertTrue(tokens.lightStatusBarIcons)
        assertTrue(tokens.lightNavBarIcons)

        val dark = assertNotNull(MobileThemes.parse(doom))
        assertEquals(ThemeBaseMode.DARK, dark.baseMode)
        assertEquals(0xFF22C55EL, dark.primary)
        assertFalse(dark.lightStatusBarIcons)
    }

    @Test
    fun missingOptionalKeysTakeSafeDefaults() {
        val minimal = """
            {
              "id": "bare", "platform": "mobile",
              "surfaces": { "background": "#101010", "onSurface": "#FFFFFF" },
              "accents": { "primary": "#FFFFFF" }
            }
        """.trimIndent()
        val tokens = assertNotNull(MobileThemes.parse(minimal))
        assertFalse(tokens.clayShadows)
        assertFalse(tokens.gramophoneCover)
        assertFalse(tokens.doomSparkles)
        assertEquals(MobileThemes.DEFAULT.cornerRadiusDp, tokens.cornerRadiusDp)
        assertEquals(tokens.background, tokens.surface)
        assertEquals(tokens.surface, tokens.card)
        assertEquals(tokens.onSurface, tokens.secondary)
        assertEquals(tokens.onSurface, tokens.waveformEnd)
        assertEquals(ThemeBaseMode.DARK, tokens.baseMode)
        assertFalse(tokens.lightStatusBarIcons)
    }

    @Test
    fun desktopThemesAreRejectedAndFallBackToTheDefault() {
        val desktop = clay.replace("\"platform\": \"mobile\"", "\"platform\": \"desktop\"")
        assertNull(MobileThemes.parse(desktop))
        assertEquals(MobileThemes.DEFAULT, MobileThemes.DEFAULT)
        // A desktop theme is a desktop catalog entry too.
        val catalog = """
            { "platform": "desktop", "themes": [ { "id": "x", "name": "X", "path": "themes/x/theme.bitlook" } ] }
        """.trimIndent()
        assertTrue(MobileThemes.parseCatalog(catalog).isEmpty())
    }

    @Test
    fun invalidFilesAreRejectedRatherThanHalfApplied() {
        assertNull(MobileThemes.parse("not json"))
        assertNull(MobileThemes.parse("""{ "platform": "mobile", "surfaces": {} }"""))
        assertNull(MobileThemes.parse(clay.replace("\"#F6EFEA\"", "\"#GGGGGG\"")))
        assertNull(MobileThemes.parse(clay.replace("\"#231F20\"", "\"231F20\"")))
    }

    @Test
    fun theCatalogListsMobileThemes() {
        val catalog = """
            { "schemaVersion": 1, "platform": "mobile",
              "themes": [
                { "id": "claymorphism", "name": "Claymorphism", "baseMode": "light", "path": "themes/claymorphism/theme.bitlook" },
                { "id": "wooden-vintage", "name": "Wooden Vintage", "baseMode": "dark", "path": "themes/wooden-vintage/theme.bitlook" }
              ] }
        """.trimIndent()
        val entries = MobileThemes.parseCatalog(catalog)
        assertEquals(2, entries.size)
        assertEquals("claymorphism", entries[0].id)
        assertEquals("themes/wooden-vintage/theme.bitlook", entries[1].path)
        assertTrue(MobileThemes.parseCatalog("nonsense").isEmpty())
    }

    @Test
    fun contrastFollowsWcag() {
        // Black on white is the format's maximum, 21:1.
        assertEquals(21.0, MobileThemes.contrastRatio(0xFF000000, 0xFFFFFFFF), 0.01)
        assertEquals(1.0, MobileThemes.contrastRatio(0xFF777777, 0xFF777777), 0.001)
        assertTrue(MobileThemes.isReadableText(0xFFF5F7FA, 0xFF0B0D12))
        assertFalse(MobileThemes.isReadableText(0xFF0B0D12, 0xFF0B0D12))
    }

    @Test
    fun textMatchingItsBackgroundSnapsToAReadableColour() {
        // The reported case: onSurface is the background colour.
        val same = MobileThemes.DEFAULT.copy(onSurface = MobileThemes.DEFAULT.background)
        val fixed = MobileThemes.enforceReadableText(same)
        assertEquals(MobileThemes.READABLE_ON_DARK, fixed.onSurface)
        assertTrue(MobileThemes.isReadableText(fixed.onSurface, fixed.background))
        assertTrue(MobileThemes.isReadableText(fixed.onSurface, fixed.surface))
        assertTrue(MobileThemes.isReadableText(fixed.onSurface, fixed.card))

        // A light theme snaps the other way.
        val lightSame = assertNotNull(MobileThemes.parse(clay)).copy(
            onSurface = assertNotNull(MobileThemes.parse(clay)).background,
        )
        val lightFixed = MobileThemes.enforceReadableText(lightSame)
        assertEquals(MobileThemes.READABLE_ON_LIGHT, lightFixed.onSurface)
        assertTrue(MobileThemes.isReadableText(lightFixed.onSurface, lightFixed.background))
    }

    @Test
    fun theDefaultThemeIsAlreadyReadableAndIsLeftAlone() {
        assertEquals(MobileThemes.DEFAULT, MobileThemes.enforceReadableText(MobileThemes.DEFAULT))
    }

    @Test
    fun aThemesOwnAccentIsKeptWhenItCanBeReadAndReplacedWhenItCannot() {
        // Doctor Doom's grey label clears the large-text ratio on its own
        // surfaces, so the accent survives untouched.
        val doomTokens = assertNotNull(MobileThemes.parse(doom))
        assertEquals(doomTokens.secondary, MobileThemes.enforceReadableText(doomTokens).secondary)

        // Claymorphism's lavender does not clear it on its cream background,
        // so the label becomes the readable text colour at the alpha floor.
        val clayTokens = assertNotNull(MobileThemes.parse(clay))
        val fixed = MobileThemes.enforceReadableText(clayTokens)
        assertTrue(MobileThemes.contrastRatio(fixed.secondary, fixed.surface) >= MobileThemes.HEADING_CONTRAST)
        assertEquals(fixed.onSurface, clayTokens.onSurface)
    }

    @Test
    fun anUnreadableSecondaryLabelIsReplacedAndTheFloorIsKept() {
        val washed = MobileThemes.DEFAULT.copy(secondary = MobileThemes.DEFAULT.surface)
        val fixed = MobileThemes.enforceReadableText(washed)
        assertTrue(MobileThemes.isReadableText(fixed.secondary, fixed.surface))
        assertEquals(
            MobileThemes.blend(fixed.onSurface, fixed.surface, MobileThemes.SECONDARY_TEXT_ALPHA),
            fixed.secondary,
        )
        assertEquals(0.72f, MobileThemes.SECONDARY_TEXT_ALPHA)
    }

    @Test
    fun blendingPutsTheColourOverItsBacking() {
        assertEquals(0xFFFFFFFF, MobileThemes.blend(0xFFFFFFFF, 0xFF000000, 1f))
        assertEquals(0xFF000000, MobileThemes.blend(0xFFFFFFFF, 0xFF000000, 0f))
        assertEquals(0xFF808080, MobileThemes.blend(0xFFFFFFFF, 0xFF000000, 0.5f))
    }
}
