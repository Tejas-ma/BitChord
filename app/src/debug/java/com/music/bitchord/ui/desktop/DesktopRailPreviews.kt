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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.music.bitchord.ui.components.BottomTab
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.theme.BitChordTheme

/*
 * The desktop rail in the two shapes the toggle gives it, on both themes.
 *
 * A preview is how the rail gets looked at without a DeX window: the layout
 * shown here is the same composable the desktop shell draws, at the two widths
 * railWidth() returns.
 */

private val PreviewTabs = listOf(
    BottomTab("Play", BitChordIcons.Play),
    BottomTab("Explore", BitChordIcons.TabExplore),
    BottomTab("Radio", BitChordIcons.TabRadio),
    BottomTab("Library", BitChordIcons.TabLibrary),
    BottomTab("Search", BitChordIcons.TabSearch),
)

@Composable
private fun RailPreview(expanded: Boolean, dark: Boolean) {
    BitChordTheme(darkTheme = dark) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            DesktopRail(
                tabs = PreviewTabs,
                selectedIndex = 0,
                onTabSelected = {},
                onActiveTabTap = {},
                expanded = expanded,
                onToggleExpanded = {},
            )
        }
    }
}

@Preview(name = "Rail expanded, light", widthDp = 240, heightDp = 480, showBackground = true)
@Composable
private fun RailExpandedLightPreview() {
    RailPreview(expanded = true, dark = false)
}

@Preview(name = "Rail expanded, dark", widthDp = 240, heightDp = 480, showBackground = true)
@Composable
private fun RailExpandedDarkPreview() {
    RailPreview(expanded = true, dark = true)
}

@Preview(name = "Rail collapsed, light", widthDp = 72, heightDp = 480, showBackground = true)
@Composable
private fun RailCollapsedLightPreview() {
    RailPreview(expanded = false, dark = false)
}

@Preview(name = "Rail collapsed, dark", widthDp = 72, heightDp = 480, showBackground = true)
@Composable
private fun RailCollapsedDarkPreview() {
    RailPreview(expanded = false, dark = true)
}
