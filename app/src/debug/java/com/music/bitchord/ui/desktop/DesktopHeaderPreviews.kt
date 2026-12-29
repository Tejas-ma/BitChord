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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.music.bitchord.ui.components.LocalDesktopContentHeader
import com.music.bitchord.ui.screens.SectionHeader
import com.music.bitchord.ui.screens.settings.SettingsPageTitle
import com.music.bitchord.ui.theme.BitChordTheme

/*
 * The desktop shell's content headings (docs/DEX_DESIGN_TOKENS.md §11): a
 * section heading, two of them with subtitles, and a Settings page title, on
 * both themes. The first block is the same heading with the flag off, so the
 * phone's own type can be compared beside it.
 *
 * There is no preview rendering check in this project — no screenshot test, no
 * Paparazzi, no Robolectric — so these compile but the build never draws them.
 * Open them in Android Studio or look at a DeX window to judge them.
 */

@Composable
private fun HeaderPreview(dark: Boolean) {
    BitChordTheme(darkTheme = dark) {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(vertical = 16.dp),
        ) {
            // The phone's heading, for comparison — the flag left off.
            SectionHeader("Recently played", subtitle = "The phone's type")
            Spacer(Modifier.height(12.dp))
            CompositionLocalProvider(LocalDesktopContentHeader provides true) {
                SectionHeader("Recently played", subtitle = "The desktop's type")
                SectionHeader("Playlists")
                SectionHeader("Albums", subtitle = "Kept on this device")
                Spacer(Modifier.height(12.dp))
                SettingsPageTitle("Settings")
            }
        }
    }
}

@Preview(name = "Desktop headers · dark", widthDp = 900, heightDp = 460)
@Composable
private fun DesktopHeadersDarkPreview() {
    HeaderPreview(dark = true)
}

@Preview(name = "Desktop headers · light", widthDp = 900, heightDp = 460)
@Composable
private fun DesktopHeadersLightPreview() {
    HeaderPreview(dark = false)
}
