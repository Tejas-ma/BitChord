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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.screens.HistoryScreen
import com.music.bitchord.ui.theme.BitChordTheme

/*
 * The desktop rail in the two shapes its toggle gives it, and the rail beside a
 * page, on both themes.
 *
 * A preview is how the rail gets looked at without a DeX window: the layout
 * shown here is the same composable the desktop shell draws, at the two widths
 * railWidth() returns. The project has no preview rendering check — no
 * screenshot test, no Paparazzi and no Robolectric — so these are compiled but
 * never drawn by the build.
 */

private val PreviewItems = listOf(
    DesktopRailItem("Home", BitChordIcons.Home),
    DesktopRailItem("Search", BitChordIcons.Search),
    DesktopRailItem("Radio", Icons.Rounded.Radio),
    DesktopRailItem("Library", BitChordIcons.Library),
)

private val PreviewSongs = listOf(
    Song("a", "Nightcall", "Kavinsky", null, "4:18"),
    Song("b", "Breathe", "The Prodigy", null, "5:36"),
    Song("c", "Teardrop", "Massive Attack", null, "5:29"),
    Song("d", "Windowlicker", "Aphex Twin", null, "6:07"),
)

@Composable
private fun RailPreview(expanded: Boolean, dark: Boolean, withPage: Boolean) {
    BitChordTheme(darkTheme = dark) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(Modifier.fillMaxSize()) {
                DesktopRail(
                    items = PreviewItems,
                    selectedIndex = 0,
                    onSelected = {},
                    onActiveItemTap = {},
                    expanded = expanded,
                    onToggleExpanded = {},
                    onOpenSettings = {},
                )
                if (withPage) {
                    HistoryScreen(
                        state = UiState.Success(PreviewSongs),
                        listState = rememberLazyListState(),
                        onSongClick = { _, _ -> },
                        onSongLongPress = {},
                        onSongSwipe = {},
                        onRetry = {},
                        contentPadding = PaddingValues(vertical = 8.dp),
                        modifier = Modifier.fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Preview(name = "Rail expanded, light", widthDp = 240, heightDp = 480, showBackground = true)
@Composable
private fun RailExpandedLightPreview() {
    RailPreview(expanded = true, dark = false, withPage = false)
}

@Preview(name = "Rail expanded, dark", widthDp = 240, heightDp = 480, showBackground = true)
@Composable
private fun RailExpandedDarkPreview() {
    RailPreview(expanded = true, dark = true, withPage = false)
}

@Preview(name = "Rail collapsed, light", widthDp = 72, heightDp = 480, showBackground = true)
@Composable
private fun RailCollapsedLightPreview() {
    RailPreview(expanded = false, dark = false, withPage = false)
}

@Preview(name = "Rail collapsed, dark", widthDp = 72, heightDp = 480, showBackground = true)
@Composable
private fun RailCollapsedDarkPreview() {
    RailPreview(expanded = false, dark = true, withPage = false)
}

@Preview(name = "Rail expanded, selected row with a low-contrast accent, dark", widthDp = 240, heightDp = 480, showBackground = true)
@Composable
private fun RailExpandedLowContrastAccentPreview() {
    // The selected row's glyph must stay visible even when the theme's accent
    // is see-through or close to the row's wash: the tint falls back to the
    // theme's text colour instead of vanishing.
    val hostile = com.music.bitchord.themes.MobileThemes.DEFAULT.copy(primary = 0x00FFFFFFL)
    BitChordTheme(darkTheme = true, mobileTheme = hostile) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(Modifier.fillMaxSize()) {
                DesktopRail(
                    items = PreviewItems,
                    selectedIndex = 0,
                    onSelected = {},
                    onActiveItemTap = {},
                    expanded = true,
                    onToggleExpanded = {},
                    onOpenSettings = {},
                    animateTransitions = false,
                )
            }
        }
    }
}

@Preview(name = "DeX shell, light", widthDp = 1000, heightDp = 640, showBackground = true)
@Composable
private fun DexShellLightPreview() {
    RailPreview(expanded = true, dark = false, withPage = true)
}

@Preview(name = "DeX shell, dark", widthDp = 1000, heightDp = 640, showBackground = true)
@Composable
private fun DexShellDarkPreview() {
    RailPreview(expanded = true, dark = true, withPage = true)
}
