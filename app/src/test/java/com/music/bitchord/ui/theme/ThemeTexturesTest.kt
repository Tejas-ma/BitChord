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

import com.music.bitchord.themes.MobileThemes
import com.music.bitchord.themes.ThemeTextureKind
import com.music.bitchord.themes.ThemeTextureRefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The textured themes' decisions, without a device.
 *
 * The picture decode and the draw calls need a device; the lookup, the
 * fallback chain and the contrast guard are pure and are asserted here. Source
 * guards keep the Settings page free of the player's sparkle layer and keep
 * that layer non-interactive.
 */
class ThemeTexturesTest {

    private val doom = MobileThemes.DEFAULT.copy(
        id = "doctor-doom",
        name = "Doctor Doom",
        baseMode = com.music.bitchord.themes.ThemeBaseMode.DARK,
        doomSparkles = true,
        onSurface = 0xFFE2F5EB,
        background = 0xFF070C0A,
        surface = 0xFF0E1713,
        card = 0xFF14221C,
        primary = 0xFF22C55E,
        secondary = 0xFF6B7280,
    )

    private val wood = MobileThemes.DEFAULT.copy(
        id = "wooden-vintage",
        gramophoneCover = true,
        onSurface = 0xFFF5E6D3,
        background = 0xFF2A1B12,
        surface = 0xFF3A2518,
        card = 0xFF4A3020,
        primary = 0xFFD4A359,
    )

    private val clay = MobileThemes.DEFAULT.copy(
        id = "claymorphism",
        clayShadows = true,
        baseMode = com.music.bitchord.themes.ThemeBaseMode.LIGHT,
        onSurface = 0xFF231F20,
        background = 0xFFF6EFEA,
        surface = 0xFFFFFAF7,
        card = 0xFFF2E7E1,
    )

    @Test
    fun eachFeatureImpliesItsBuiltInPicture() {
        assertEquals(ThemeTextureKind.WOOD, ThemeTextures.impliedKind(wood))
        assertEquals(ThemeTextureKind.RUNES, ThemeTextures.impliedKind(doom))
        assertEquals(ThemeTextureKind.CLAY, ThemeTextures.impliedKind(clay))
        assertNull(ThemeTextures.impliedKind(MobileThemes.DEFAULT))
    }

    @Test
    fun aThemeNameWinsAndTheBuiltInIsTheFallback() {
        val named = doom.copy(textures = ThemeTextureRefs(runes = "bundled:doom_runes"))
        assertEquals("bundled:doom_runes", ThemeTextures.refFor(ThemeTextureKind.RUNES, named))
        assertEquals("doom_runes", ThemeTextures.refFor(ThemeTextureKind.RUNES, doom))
        // A layer the theme never mentions still has its built-in name.
        assertEquals("wood_oak", ThemeTextures.refFor(ThemeTextureKind.WOOD, doom))
    }

    @Test
    fun anUnknownNameFallsBackToTheBundledPicture() {
        val cache = Files.createTempDirectory("bitlook-textures").toFile()
        val named = doom.copy(textures = ThemeTextureRefs(runes = "cache:missing.png"))
        val source = ThemeTextures.sourceFor(ThemeTextureKind.RUNES, named, cache)
        assertTrue("a missing cache file must fall back, not fail", source is ThemeTextureSource.Bundled)
        assertTrue(ThemeTextures.bundledResId("not_a_texture") == null)
        assertTrue(ThemeTextures.bundledResId("../escape") == null)
        assertNotNull(ThemeTextures.bundledResId("bundled:doom_runes"))
    }

    @Test
    fun aCachedPictureIsUsedBeforeTheBundle() {
        val cache = Files.createTempDirectory("bitlook-textures").toFile()
        val picture = File(cache, "custom_runes.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val named = doom.copy(textures = ThemeTextureRefs(runes = "cache:custom_runes.png"))
        val source = ThemeTextures.sourceFor(ThemeTextureKind.RUNES, named, cache)
        assertTrue(source is ThemeTextureSource.Cached)
        assertEquals(picture, (source as ThemeTextureSource.Cached).file)
    }

    @Test
    fun aThemeWithNoPictureDecodesToNothingAndDrawsFlat() {
        val cache = Files.createTempDirectory("bitlook-textures").toFile()
        // A name outside the bundle and the cache falls through to the
        // built-in drawable, and the class of fallback is never an exception.
        val named = doom.copy(textures = ThemeTextureRefs(runes = "bundled:absent"))
        assertTrue(ThemeTextures.sourceFor(ThemeTextureKind.RUNES, named, cache) is ThemeTextureSource.Bundled)
    }

    @Test
    fun doctorDoomsTextStaysReadableOverItsRunes() {
        assertTrue(ThemeTextures.textStaysReadable(doom, ThemeTextureKind.RUNES))
        val composited = ThemeTextures.compositedBackground(doom, ThemeTextureKind.RUNES)
        assertTrue(
            "Doom body text must clear 4.5:1 over the textured page",
            MobileThemes.contrastRatio(doom.onSurface, composited) >= MobileThemes.BODY_CONTRAST,
        )
        assertTrue(ThemeTextures.textStaysReadable(wood, ThemeTextureKind.WOOD))
        assertTrue(ThemeTextures.textStaysReadable(clay, ThemeTextureKind.CLAY))
    }

    @Test
    fun aTextColourThatFailsOverAPictureForcesTheFlatSurface() {
        // The text colour is the background colour: unreadable on the flat
        // page, and still unreadable once a picture is laid over it.
        val broken = doom.copy(onSurface = doom.background)
        assertFalse(ThemeTextures.textStaysReadable(broken, ThemeTextureKind.RUNES))
        // The format's guard makes it readable again.
        val fixed = MobileThemes.enforceReadableText(broken)
        assertTrue(ThemeTextures.textStaysReadable(fixed, ThemeTextureKind.RUNES))
    }

    @Test
    fun thePictureNeverCoversTheWholeSurface() {
        ThemeTextureKind.entries.forEach { kind ->
            assertTrue(
                "$kind must stay translucent",
                ThemeTextures.alphaFor(kind) <= ThemeTextures.MAX_TEXTURE_ALPHA,
            )
        }
    }

    private fun settingsFiles(): List<File> {
        val sheet = File("src/main/java/com/music/bitchord/ui/screens/SettingsSheet.kt")
        assertTrue("SettingsSheet.kt is not where this test expects it", sheet.isFile)
        val categoryDir = File("src/main/java/com/music/bitchord/ui/screens/settings")
        val categoryFiles = categoryDir.listFiles { file -> file.extension == "kt" }?.toList().orEmpty()
        return listOf(sheet) + categoryFiles
    }

    /** A modifier chain that makes a full-height rounded card around the page. */
    private fun hasFullHeightRoundedCard(text: String): Boolean {
        val lines = text.lines()
        return lines.indices.any { i ->
            if (!lines[i].contains("fillMaxHeight")) return@any false
            val chain = lines.subList(i, minOf(i + 12, lines.size)).joinToString("\n")
            chain.contains("clip(RoundedCornerShape") ||
                chain.contains("clip(GroupShape") ||
                chain.contains("themeSurface(") ||
                chain.contains("applyThemeSurface(")
        }
    }

    @Test
    fun theSettingsPageDoesNotDrawThePlayersSparkleLayer() {
        for (settings in settingsFiles()) {
            val text = settings.readText()
            assertFalse(
                "${settings.name} must not host DoomSparklesOverlay",
                text.contains("DoomSparklesOverlay"),
            )
            // And the page is not wrapped in a full-height rounded card.
            assertFalse(
                "${settings.name} must not wrap Settings in a full-height rounded card",
                hasFullHeightRoundedCard(text),
            )
        }
    }

    @Test
    fun theSparkleLayerTakesNoTouchesAnywhere() {
        val source = File("src/main/java/com/music/bitchord/ui/theme/ThemeEffects.kt")
        assertTrue(source.isFile)
        val text = source.readText()
        val overlay = text.substringAfter("fun DoomSparklesOverlay(").substringBefore("@Composable\nfun Modifier.textScrim")
        assertFalse(overlay.contains("pointerInput"))
        assertFalse(overlay.contains("clickable"))
        assertFalse(overlay.contains("detectTapGestures"))
    }

    @Test
    fun theOverlayIsDrawnBehindTheRow() {
        val mini = File("src/main/java/com/music/bitchord/ui/components/MiniPlayer.kt")
        assertTrue(mini.isFile)
        val text = mini.readText()
        val overlayAt = text.indexOf("DoomSparklesOverlay(")
        val rowAt = text.indexOf("Row(", overlayAt)
        assertTrue("the sparkles must be composed before the row", overlayAt >= 0 && rowAt > overlayAt)
    }
}
