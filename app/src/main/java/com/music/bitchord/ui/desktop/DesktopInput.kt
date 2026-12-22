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

/** What a key press means on a desktop window. */
enum class DesktopAction {
    None,

    PlayPause,
    Next,
    Previous,
    Search,
    Back,
    TabHome,
    TabRadio,
    TabLibrary,
    TabSearch,
}

/**
 * The keyboard shortcuts of a desktop window. Every one needs Ctrl, or is a key
 * nobody types into a text field (Escape), so nothing here can take a letter
 * away from a search box.
 */
fun shortcutAction(keyCode: Int, ctrl: Boolean, shift: Boolean, alt: Boolean): DesktopAction {
    if (alt || shift) return DesktopAction.None
    if (!ctrl) {
        return when (keyCode) {
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK -> DesktopAction.Back
            else -> DesktopAction.None
        }
    }
    return when (keyCode) {
        KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> DesktopAction.TabHome
        KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> DesktopAction.TabRadio
        KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> DesktopAction.TabLibrary
        KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> DesktopAction.TabSearch
        KeyEvent.KEYCODE_F -> DesktopAction.Search
        KeyEvent.KEYCODE_SPACE -> DesktopAction.PlayPause
        KeyEvent.KEYCODE_DPAD_RIGHT -> DesktopAction.Next
        KeyEvent.KEYCODE_DPAD_LEFT -> DesktopAction.Previous
        else -> DesktopAction.None
    }
}

/** The tab index a shortcut asks for, or null. */
fun DesktopAction.tabIndex(): Int? = when (this) {
    DesktopAction.TabHome -> 0
    DesktopAction.TabRadio -> 1
    DesktopAction.TabLibrary -> 2
    DesktopAction.TabSearch -> 3
    else -> null
}

/**
 * Where the drawn shell puts the keys. The Activity asks, because a key that
 * arrives before Compose has focus still belongs to the window; the handler is
 * set only while the desktop shell is drawn, and cleared with it.
 */
object DesktopKeys {
    @Volatile
    var handler: ((DesktopAction) -> Unit)? = null

    /** True when this event was a desktop shortcut and the app took it. */
    fun handle(event: KeyEvent): Boolean {
        val handle = handler ?: return false
        val action = shortcutAction(
            keyCode = event.keyCode,
            ctrl = event.isCtrlPressed,
            shift = event.isShiftPressed,
            alt = event.isAltPressed,
        )
        if (action == DesktopAction.None) return false
        handle(action)
        return true
    }
}
