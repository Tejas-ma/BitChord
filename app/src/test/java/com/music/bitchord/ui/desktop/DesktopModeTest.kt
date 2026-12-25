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
    fun theStoredSettingIsWhatDecidesTheShell() {
        // The shell reads the saved preference through userShellOf, so these
        // walk the same path a window takes: stored name in, shell out.
        for (width in listOf(0, 200, 839, 840, 879, 880, 2000)) {
            for (desktopLike in listOf(true, false)) {
                for (previous in listOf(true, false)) {
                    assertTrue(
                        "Always must draw the desktop shell at ${width}dp",
                        shellMode(previous, desktopLike, width, userShellOf("Desktop")),
                    )
                    assertFalse(
                        "Never must draw the phone shell at ${width}dp",
                        shellMode(previous, desktopLike, width, userShellOf("Phone")),
                    )
                }
            }
        }
    }

    @Test
    fun autoIsTheDefaultAndWhatAnUnknownValueFallsBackTo() {
        // Nothing stored is what a device that never opened the row has, and
        // it must behave exactly as the shell did before the setting existed.
        assertEquals(UserShell.Auto, userShellOf(null))
        assertEquals(UserShell.Auto, userShellOf(""))
        assertEquals(UserShell.Auto, userShellOf("SomethingElse"))
        assertEquals(UserShell.Auto, userShellOf("Auto"))
        assertEquals(UserShell.Desktop, userShellOf("Desktop"))
        assertEquals(UserShell.Phone, userShellOf("Phone"))
        for (width in listOf(0, 839, 880, 2000)) {
            for (desktopLike in listOf(true, false)) {
                assertEquals(
                    shellMode(true, desktopLike, width, UserShell.Auto),
                    shellMode(true, desktopLike, width, userShellOf(null)),
                )
            }
        }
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
    fun aDeskToggleGoesBothWaysAndNeverSticks() {
        // DeX on: the monitor window, desk UI type, wide.
        val dexWidth = 1000
        var shell = shellMode(
            previous = false,
            desktopLike = isDesktopLike(desk, dexWidth),
            widthDp = dexWidth,
        )
        assertTrue(shell)
        // DeX off: the app is back on the phone, narrow, no desk bit. The
        // shell must come back even though it was told "previous = desktop".
        val phoneWidth = 412
        shell = shellMode(
            previous = shell,
            desktopLike = isDesktopLike(normal, phoneWidth),
            widthDp = phoneWidth,
        )
        assertFalse(shell)
        // Rapid toggles in one session: on, off, on, off — no latch either way.
        repeat(3) {
            shell = shellMode(previous = shell, desktopLike = isDesktopLike(desk, dexWidth), widthDp = dexWidth)
            assertTrue("DeX on must draw the rail, run $it", shell)
            shell = shellMode(previous = shell, desktopLike = isDesktopLike(normal, phoneWidth), widthDp = phoneWidth)
            assertFalse("DeX off must drop the rail, run $it", shell)
        }
    }

    @Test
    fun aNarrowDeskWindowKeepsThePhoneShell() {
        // A small free-form DeX window is still a window, not a monitor: the
        // width rule decides, exactly as it does for any other window.
        assertTrue(isDesktopLike(desk, 412))
        assertFalse(shellMode(previous = false, desktopLike = true, widthDp = 412))
        assertTrue(shellMode(previous = false, desktopLike = true, widthDp = 1000))
    }

    @Test
    fun aDeskToggleNeverRecreatesTheActivity() {
        val deskDark = desk or Configuration.UI_MODE_NIGHT_YES
        val normalDark = normal or Configuration.UI_MODE_NIGHT_YES
        val normalLight = normal or Configuration.UI_MODE_NIGHT_NO
        // The type changed with the night bit (or without it): the shell
        // follows live, and recreating here is what looked like a close.
        assertFalse(shouldRecreateForNightMode(normalDark, deskDark))
        assertFalse(shouldRecreateForNightMode(deskDark, normalDark))
        assertFalse(shouldRecreateForNightMode(normalLight, deskDark))
        // A pure day/night switch still rebuilds, exactly as before.
        assertTrue(shouldRecreateForNightMode(normalLight, normalDark))
        assertTrue(shouldRecreateForNightMode(normalDark, normalLight))
        assertFalse(shouldRecreateForNightMode(normalDark, normalDark))
    }

    @Test
    fun dialogsAreCappedOnlyOnDesktop() {
        assertEquals(640f, dialogMaxWidth(desktopShell = true).value, 0f)
        assertEquals(Dp.Unspecified, dialogMaxWidth(desktopShell = false))
    }
}
