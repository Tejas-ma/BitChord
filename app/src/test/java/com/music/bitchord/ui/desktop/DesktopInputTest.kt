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

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopInputTest {

    @Test
    fun ctrlAndANumberChooseATab() {
        assertEquals(DesktopAction.TabHome, shortcutAction(KeyEvent.KEYCODE_1, true, false, false))
        assertEquals(DesktopAction.TabRadio, shortcutAction(KeyEvent.KEYCODE_2, true, false, false))
        assertEquals(DesktopAction.TabLibrary, shortcutAction(KeyEvent.KEYCODE_3, true, false, false))
        assertEquals(DesktopAction.TabSearch, shortcutAction(KeyEvent.KEYCODE_4, true, false, false))
        assertEquals(0, DesktopAction.TabHome.tabIndex())
        assertEquals(3, DesktopAction.TabSearch.tabIndex())
        assertNull(DesktopAction.PlayPause.tabIndex())
    }

    @Test
    fun theMediaKeysNeedCtrl() {
        assertEquals(DesktopAction.PlayPause, shortcutAction(KeyEvent.KEYCODE_SPACE, true, false, false))
        assertEquals(DesktopAction.Next, shortcutAction(KeyEvent.KEYCODE_DPAD_RIGHT, true, false, false))
        assertEquals(DesktopAction.Previous, shortcutAction(KeyEvent.KEYCODE_DPAD_LEFT, true, false, false))
        assertEquals(DesktopAction.None, shortcutAction(KeyEvent.KEYCODE_SPACE, false, false, false))
        assertEquals(DesktopAction.None, shortcutAction(KeyEvent.KEYCODE_DPAD_RIGHT, false, false, false))
    }

    @Test
    fun escapeGoesBack() {
        assertEquals(DesktopAction.Back, shortcutAction(KeyEvent.KEYCODE_ESCAPE, false, false, false))
        assertEquals(DesktopAction.Back, shortcutAction(KeyEvent.KEYCODE_BACK, false, false, false))
    }

    @Test
    fun ctrlFindOpensSearch() {
        assertEquals(DesktopAction.Search, shortcutAction(KeyEvent.KEYCODE_F, true, false, false))
    }

    @Test
    fun aTypedLetterIsNeverAShortcut() {
        for (code in listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_Z)) {
            assertEquals(DesktopAction.None, shortcutAction(code, false, false, false))
        }
        // Shift and Alt belong to text and to the system.
        assertEquals(DesktopAction.None, shortcutAction(KeyEvent.KEYCODE_1, true, true, false))
        assertEquals(DesktopAction.None, shortcutAction(KeyEvent.KEYCODE_F, true, false, true))
    }

    @Test
    fun noHandlerMeansNoTakeover() {
        DesktopKeys.handler = null
        val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_F)
        assertFalse(DesktopKeys.handle(down))
    }
}
