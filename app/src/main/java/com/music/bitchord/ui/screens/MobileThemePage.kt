/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.themes.MobileThemeStore
import com.music.bitchord.ui.icons.SfIcons
import kotlinx.coroutines.launch

/**
 * The `.bitlook` theme page: the app's own look, every theme the catalog
 * lists, and two ways to get more — a refresh from the repository and a file
 * picked from the device.
 *
 * A theme already downloaded is chosen with no network at all. A refresh on a
 * metered connection is refused by the store rather than by this page, so the
 * cache and a rule about data are answered in one place.
 */
@Composable
internal fun MobileThemeChoicePage(contentPadding: PaddingValues) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val catalog by MobileThemeStore.catalog.collectAsStateWithLifecycle()
    val active by MobileThemeStore.active.collectAsStateWithLifecycle()
    val status by MobileThemeStore.status.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = MobileThemeStore.importFrom(uri).fold(
                onSuccess = { tokens -> tokens.name },
                onFailure = { it.message ?: context.getString(R.string.mobile_theme_import_failed) },
            )
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
    ) {
        SettingsGroup(footer = stringResource(R.string.mobile_theme_footer)) {
            SettingsRow(
                icon = SfIcons.Appearance,
                title = stringResource(R.string.mobile_theme_none),
                trailing = {
                    if (active == null) Icon(Icons.Rounded.Check, contentDescription = null)
                },
                onClick = { scope.launch { MobileThemeStore.select("", allowMetered = true) } },
            )
            catalog.forEach { entry ->
                ThemeRowDivider()
                SettingsRow(
                    icon = SfIcons.Appearance,
                    title = entry.name,
                    subtitle = if (MobileThemeStore.isCached(entry.id)) {
                        stringResource(R.string.mobile_theme_offline_ready)
                    } else {
                        null
                    },
                    trailing = {
                        if (active?.id == entry.id) Icon(Icons.Rounded.Check, contentDescription = null)
                    },
                    onClick = {
                        scope.launch {
                            val tokens = MobileThemeStore.select(entry.id, allowMetered = true)
                            message = tokens?.name ?: context.getString(R.string.mobile_theme_import_failed)
                        }
                    },
                )
            }
        }
        SettingsGroup {
            SettingsRow(
                icon = SfIcons.Download,
                title = stringResource(R.string.mobile_theme_refresh),
                subtitle = when (val current = status) {
                    is MobileThemeStore.ThemeStatus.Downloaded ->
                        stringResource(R.string.mobile_theme_downloaded, current.count)
                    is MobileThemeStore.ThemeStatus.Offline ->
                        stringResource(R.string.mobile_theme_offline, current.count)
                    is MobileThemeStore.ThemeStatus.Failed -> stringResource(R.string.mobile_theme_failed)
                    MobileThemeStore.ThemeStatus.Idle -> null
                },
                onClick = {
                    scope.launch {
                        MobileThemeStore.refresh(
                            allowMetered = MobileThemeStore.networkAllowed(),
                        )
                    }
                },
            )
            ThemeRowDivider()
            SettingsRow(
                icon = SfIcons.FileUpload,
                title = stringResource(R.string.mobile_theme_import),
                subtitle = message,
                onClick = { picker.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
            )
        }
        Text(
            text = stringResource(R.string.mobile_theme_repo_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        Spacer(Modifier.height(32.dp))
    }
}

/** A hairline between two of the page's rows, the same one [SettingsGroup] draws. */
@Composable
private fun ThemeRowDivider() {
    androidx.compose.material3.HorizontalDivider(
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
        modifier = Modifier.padding(start = 56.dp, end = 16.dp),
    )
}
