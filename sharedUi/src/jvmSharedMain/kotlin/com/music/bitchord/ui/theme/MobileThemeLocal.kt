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

import androidx.compose.runtime.staticCompositionLocalOf
import com.music.bitchord.themes.MobileThemeTokens

/**
 * The active `.bitlook` theme, when one is in force.
 *
 * The phone app provides this from [com.music.bitchord.ui.theme.BitChordTheme]
 * so shared player and lyric surfaces can paint the same material as the page
 * around them without depending on the Android-only theme store.
 */
val LocalMobileTheme = staticCompositionLocalOf<MobileThemeTokens?> { null }
