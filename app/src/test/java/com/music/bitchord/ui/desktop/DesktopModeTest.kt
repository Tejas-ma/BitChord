/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.ui.desktop

import android.content.res.Configuration
import androidx.compose.ui.unit.Dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopModeTest {

    private val normal = Configuration.UI_MODE_TYPE_NORMAL
    private val desk = Configuration.UI_MODE_TYPE_DESK
    private val tv = Configuration.UI_MODE_TYPE_TELEVISION

    @Test
    fun dexAndDocksAreDesktopLike() {
        assertTrue(isDesktopLike(desk, 400))
        assertFalse(isDesktopLike(normal, 400))
        assertFalse(isDesktopLike(tv, 1920))
    }

    @Test
    fun aWideWindowIsDesktopLike() {
        assertTrue(isDesktopLike(normal, DesktopShell.ENTER_WIDTH_DP))
        assertFalse(isDesktopLike(normal, DesktopShell.ENTER_WIDTH_DP - 1))
    }

    @Test
    fun theNightBitIsItsOwnChange() {
        val dark = Configuration.UI_MODE_NIGHT_YES
        val light = Configuration.UI_MODE_NIGHT_NO
        assertTrue(nightModeChanged(normal or light, normal or dark))
        assertFalse(nightModeChanged(desk or dark, normal or dark))
    }

    @Test
    fun theShellFollowsTheWindowWithFortyDpOfPlay() {
        // Widening: the rail arrives at the enter width, not before.
        assertFalse(shellMode(previous = false, desktopLike = true, widthDp = 879))
        assertTrue(shellMode(previous = false, desktopLike = true, widthDp = 880))

        // Within the gap, nothing changes, whichever way it was set.
        val inside = 860
        assertTrue(shellMode(previous = true, desktopLike = true, widthDp = inside))
        assertFalse(shellMode(previous = false, desktopLike = true, widthDp = inside))

        // Narrowing: the rail stays until the exit width.
        assertTrue(shellMode(previous = true, desktopLike = true, widthDp = 840))
        assertFalse(shellMode(previous = true, desktopLike = true, widthDp = 839))

        assertEquals(40, DesktopShell.HYSTERESIS_DP)
    }

    @Test
    fun aPhoneWindowNeverGetsTheRailWhateverTheWidthInTheGap() {
        assertFalse(shellMode(previous = true, desktopLike = false, widthDp = 2000))
    }

    @Test
    fun theUserSettingWins() {
        assertTrue(shellMode(false, false, 300, UserShell.Desktop))
        assertFalse(shellMode(true, true, 2000, UserShell.Phone))
        assertTrue(shellMode(false, true, 2000, UserShell.Auto))
    }

    @Test
    fun theRailIsWideOnlyWhenTheWindowIs() {
        assertFalse(railExpanded(1199))
        assertTrue(railExpanded(1200))
        assertEquals(DesktopShell.RAIL_WIDTH, railWidth(expanded = true))
        assertEquals(DesktopShell.RAIL_COMPACT_WIDTH, railWidth(expanded = false))
        // The desktop sidebar's own widths, so the rail takes the share of the
        // page it takes there — but never narrower than a finger can hit.
        assertEquals(220f, DesktopShell.RAIL_WIDTH.value, 0f)
        assertEquals(64f, DesktopShell.RAIL_COMPACT_WIDTH.value, 0f)
        assertTrue(DesktopShell.RAIL_COMPACT_WIDTH.value >= 48f)
    }

    @Test
    fun theUserCanPinTheLabels() {
        // A pin from the rail's own toggle beats the window, either way.
        assertTrue(railExpanded(900, userChoice = true))
        assertFalse(railExpanded(1600, userChoice = false))
        // No pin: the window decides, as before.
        assertTrue(railExpanded(1600, userChoice = null))
    }

    @Test
    fun dialogsAreCappedOnlyOnDesktop() {
        assertEquals(640f, dialogMaxWidth(desktopShell = true).value, 0f)
        assertEquals(Dp.Unspecified, dialogMaxWidth(desktopShell = false))
    }
}
