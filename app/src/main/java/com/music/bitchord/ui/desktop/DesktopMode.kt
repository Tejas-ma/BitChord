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
import androidx.compose.ui.unit.dp

/** What the user asked for in Settings. AUTO is the default. */
enum class UserShell {
    /** Follow the window: a desktop window gets the rail, a phone does not. */
    Auto,

    /** Always the phone shell. */
    Phone,

    /** Always the desktop shell. */
    Desktop,
}

/**
 * The [UserShell] a stored preference names.
 *
 * Absent reads as [UserShell.Auto], which is what a device that has never
 * opened the setting has, and is also where an unknown name lands: a value
 * written by a build this one does not know about must not leave the user
 * with a shell they cannot change.
 */
fun userShellOf(stored: String?): UserShell = runCatching {
    UserShell.valueOf(stored ?: UserShell.Auto.name)
}.getOrDefault(UserShell.Auto)

/** The rail is wide enough for a label at this width, and narrow below it. */
object DesktopShell {
    /** The window must be this wide to show the rail. */
    const val ENTER_WIDTH_DP = 880

    /** The rail stays while the window is at least this wide. */
    const val EXIT_WIDTH_DP = 840

    /** A dialog is never wider than this on a desktop window. */
    const val DIALOG_MAX_WIDTH_DP = 640

    /** Wide enough to show the labels beside the rail icons. */
    const val RAIL_EXPANDED_WIDTH_DP = 1200

    /** The gap between enter and exit. Below it, the mode does not change. */
    const val HYSTERESIS_DP = ENTER_WIDTH_DP - EXIT_WIDTH_DP

    // The desktop sidebar's own two widths (DesktopNavigationSidebar.kt:82-83),
    // so the rail takes the same share of the page it takes there.
    val RAIL_WIDTH: Dp = 220.dp
    val RAIL_COMPACT_WIDTH: Dp = 64.dp

    // The docked player bar's cap (DesktopDockedPlayerBar.kt:91), so the bar
    // stops growing once the content column is wider than it (doc §10).
    val PLAYER_BAR_MAX_WIDTH: Dp = 1240.dp
}

/**
 * True on a desktop-like window: Samsung DeX and a desk dock report the desk
 * UI type, and any window wide enough for a rail qualifies as well.
 * A television is never desk-like, whatever its width.
 */
fun isDesktopLike(uiMode: Int, widthDp: Int): Boolean {
    val type = uiMode and Configuration.UI_MODE_TYPE_MASK
    if (type == Configuration.UI_MODE_TYPE_TELEVISION) return false
    if (type == Configuration.UI_MODE_TYPE_DESK) return true
    return widthDp >= DesktopShell.ENTER_WIDTH_DP
}

/**
 * Whether to draw the desktop shell.
 *
 * The width rule has 40 dp of play, so a window dragged across the boundary
 * does not flicker between the two shells. [previous] is what was drawn last
 * time; a fresh decision starts from the narrow side of the gap.
 */
fun shellMode(
    previous: Boolean,
    desktopLike: Boolean,
    widthDp: Int,
    userSetting: UserShell = UserShell.Auto,
): Boolean = when (userSetting) {
    UserShell.Phone -> false
    UserShell.Desktop -> true
    UserShell.Auto -> when {
        !desktopLike -> false
        previous -> widthDp >= DesktopShell.EXIT_WIDTH_DP
        else -> widthDp >= DesktopShell.ENTER_WIDTH_DP
    }
}

/**
 * Labels beside the rail icons, or icons alone on a narrow desktop window.
 *
 * The window decides until the user presses the rail's own toggle; from then
 * on [userChoice] wins, whatever the window is doing.
 */
fun railExpanded(widthDp: Int, userChoice: Boolean? = null): Boolean =
    userChoice ?: (widthDp >= DesktopShell.RAIL_EXPANDED_WIDTH_DP)

/** The width the rail takes from the page. */
fun railWidth(expanded: Boolean): Dp =
    if (expanded) DesktopShell.RAIL_WIDTH else DesktopShell.RAIL_COMPACT_WIDTH

/** A dialog on a desktop window is capped; on a phone it fills the width. */
fun dialogMaxWidth(desktopShell: Boolean): Dp =
    if (desktopShell) DesktopShell.DIALOG_MAX_WIDTH_DP.dp else Dp.Unspecified

/**
 * True when the night bit changed, which is the only configuration change the
 * activity must rebuild for. Density and window size are handled in place.
 */
fun nightModeChanged(uiModeBefore: Int, uiModeAfter: Int): Boolean {
    val before = uiModeBefore and Configuration.UI_MODE_NIGHT_MASK
    val after = uiModeAfter and Configuration.UI_MODE_NIGHT_MASK
    return before != after
}

/**
 * True only for a pure day/night switch, which is the one change the activity
 * still rebuilds for.
 *
 * A DeX or dock switch changes the UI *type* as well, and the shell follows
 * that live. Calling `recreate()` there restarted the whole app on every DeX
 * toggle — the entrance clip played again, and it looked like the app closing.
 * A night change with the type unchanged keeps the old rebuild.
 */
fun shouldRecreateForNightMode(uiModeBefore: Int, uiModeAfter: Int): Boolean =
    nightModeChanged(uiModeBefore, uiModeAfter) &&
        (uiModeBefore and Configuration.UI_MODE_TYPE_MASK) ==
        (uiModeAfter and Configuration.UI_MODE_TYPE_MASK)
