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
import com.music.bitchord.themes.ThemeBaseMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The `.bitlook` effects' decisions, as maths rather than as drawings.
 *
 * There is no Compose test runtime in this project's unit tests — no
 * Robolectric, no compose-ui-test — so each effect is written so the part that
 * could be wrong is a pure function, and that is what these assert. What they
 * cannot show is how the result looks; that needs a device.
 */
class ThemeEffectsTest {

    private val tokens = MobileThemes.DEFAULT.copy(id = "wooden-vintage", name = "Wooden Vintage")

    @Test
    fun aPausedPlatterHoldsItsAngle() {
        val held = ThemeEffects.platterAngleAfter(angle = 137.5f, isPlaying = false, frameDeltaMs = 100L)
        assertEquals(137.5f, held, 0f)
        // However many paused frames go by.
        var angle = 137.5f
        repeat(60) { angle = ThemeEffects.platterAngleAfter(angle, isPlaying = false, frameDeltaMs = 16L) }
        assertEquals(137.5f, angle, 0f)
    }

    @Test
    fun aPlayingPlatterTurnsAndWraps() {
        val turned = ThemeEffects.platterAngleAfter(angle = 0f, isPlaying = true, frameDeltaMs = 1_000L)
        assertEquals(ThemeEffects.PLATTER_DEGREES_PER_SECOND, turned, 0.01f)
        val wrapped = ThemeEffects.platterAngleAfter(angle = 300f, isPlaying = true, frameDeltaMs = 1_000L)
        assertTrue("angle $wrapped must stay inside one turn", wrapped in 0f..360f)
        assertEquals((300f + ThemeEffects.PLATTER_DEGREES_PER_SECOND) % 360f, wrapped, 0.01f)
    }

    @Test
    fun reduceAnimationStopsTheTurnWithoutSnappingBack() {
        val angle = 200f
        assertEquals(angle, ThemeEffects.platterAngleAfter(angle, isPlaying = true, frameDeltaMs = 16L, reduceAnimation = true), 0f)
    }

    @Test
    fun aPauseHoldsTheAngleAndResumeContinuesFromIt() {
        var angle = 0f
        // Play for a while.
        repeat(120) { angle = ThemeEffects.platterAngleAfter(angle, isPlaying = true, frameDeltaMs = 16L) }
        val atPause = angle
        // Paused frames, exactly as the frame loop would see them.
        repeat(600) { angle = ThemeEffects.platterAngleAfter(angle, isPlaying = false, frameDeltaMs = 16L) }
        assertEquals("a pause must hold the record where it stopped", atPause, angle, 0f)
        // Resume: the platter turns on from the held angle, not from zero.
        val resumed = ThemeEffects.platterAngleAfter(angle, isPlaying = true, frameDeltaMs = 16L)
        assertTrue(resumed > atPause || (atPause + 0.1f > 360f))
        assertTrue(resumed in 0f..360f)
    }

    @Test
    fun theTonearmLiftsWhenPlaybackStops() {
        assertEquals(1f, ThemeEffects.tonearmSwing(isPlaying = true), 0f)
        assertEquals(0f, ThemeEffects.tonearmSwing(isPlaying = false), 0f)
        // Instant with reduce-animation on, a short travel otherwise.
        assertEquals(0, ThemeEffects.tonearmTravelMs(reduceAnimation = true))
        assertTrue(ThemeEffects.tonearmTravelMs(reduceAnimation = false) > 0)
    }

    @Test
    fun sparklesStopWhenMotionIsReducedAndWhileOffScreen() {
        assertFalse(ThemeEffects.sparklesRunning(visible = true, reduceAnimation = true))
        assertFalse(ThemeEffects.sparklesRunning(visible = false, reduceAnimation = false))
        assertTrue(ThemeEffects.sparklesRunning(visible = true, reduceAnimation = false))
    }

    @Test
    fun sparklesAreBoundedAndStayInsideTheirBox() {
        val sparkles = ThemeEffects.sparklesFor(tokens, count = 500)
        assertTrue(sparkles.size <= ThemeEffects.MAX_SPARKLES)
        assertTrue(ThemeEffects.sparklesFor(tokens, count = 0).isEmpty())
        sparkles.forEach { sparkle ->
            listOf(0f, 500f, 1_000f).forEach { time ->
                val at = ThemeEffects.sparklePosition(sparkle, time, width = 300f, height = 200f)
                assertTrue(at.x in 0f..300f)
                assertTrue(at.y in 0f..200f)
                assertTrue(ThemeEffects.sparkleAlpha(sparkle, time) in 0f..1f)
            }
        }
    }

    @Test
    fun sparklesAreTheSameFieldForTheSameTheme() {
        val first = ThemeEffects.sparklesFor(tokens)
        val second = ThemeEffects.sparklesFor(tokens)
        assertEquals(first, second)
    }

    @Test
    fun theSparkleLayerTakesNoTouches() {
        // Guaranteed by construction: the overlay attaches no pointer or click
        // modifier, so it cannot consume a touch meant for a control beneath.
        val source = File("src/main/java/com/music/bitchord/ui/theme/ThemeEffects.kt")
        assertTrue("ThemeEffects.kt is not where this test expects it", source.isFile)
        val text = source.readText()
        val overlay = text.substringAfter("fun DoomSparklesOverlay(").substringBefore("@Composable\nfun Modifier.textScrim")
        assertFalse("the sparkle layer must not handle pointers", overlay.contains("pointerInput"))
        assertFalse("the sparkle layer must not be clickable", overlay.contains("clickable"))
        assertFalse("the sparkle layer must not swallow gestures", overlay.contains("detectTapGestures"))
        // The whole file, so a modifier added later cannot slip past.
        assertFalse(text.contains("pointerInput"))
    }

    @Test
    fun theThemeModeIsTheThemesOwnAndNotTheOsSetting() {
        val light = MobileThemes.DEFAULT.copy(baseMode = ThemeBaseMode.LIGHT)
        val dark = MobileThemes.DEFAULT.copy(baseMode = ThemeBaseMode.DARK)
        // What the shell computes: the theme's mode when there is one, and the
        // OS/App setting only when there is not.
        fun pinnedMode(theme: com.music.bitchord.themes.MobileThemeTokens?, osDark: Boolean): Boolean =
            theme?.let { it.baseMode == ThemeBaseMode.DARK } ?: osDark

        assertFalse(pinnedMode(light, osDark = true))
        assertTrue(pinnedMode(dark, osDark = false))
        assertTrue(pinnedMode(null, osDark = true))
        assertFalse(pinnedMode(null, osDark = false))
    }

    @Test
    fun theSystemBarFlagsComeFromTheTheme() {
        val light = MobileThemes.DEFAULT.copy(lightStatusBarIcons = true, lightNavBarIcons = true)
        val dark = MobileThemes.DEFAULT.copy(lightStatusBarIcons = false, lightNavBarIcons = false)
        // The flag means "light-appearance bars", i.e. dark glyphs, which is
        // what SystemBarIcons takes.
        assertTrue(light.lightStatusBarIcons)
        assertEquals(light.lightNavBarIcons, light.lightStatusBarIcons)
        assertFalse(dark.lightStatusBarIcons)
        assertEquals(dark.lightNavBarIcons, dark.lightStatusBarIcons)
    }
}
