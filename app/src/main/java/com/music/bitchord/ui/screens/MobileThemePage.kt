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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.themes.MobileThemeStore
import com.music.bitchord.themes.MobileThemes
import com.music.bitchord.ui.icons.SfIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.music.bitchord.ui.screens.settings.SettingsGroup
import com.music.bitchord.ui.screens.settings.SettingsRow

/**
 * The `.bitlook` theme page: the app's own look, the built-in theme, every
 * theme the catalog lists, and two ways to get more — a refresh from the
 * repository and a file picked from the device.
 *
 * The page that hosts this one owns the scroll and the padding, so this is a
 * plain column. A second vertical scroll inside it is what used to end the
 * app the moment this page opened.
 *
 * A theme already downloaded is chosen with no network at all. A refresh on a
 * metered connection is refused by the store rather than by this page, and a
 * failure shows as a banner with a retry — never as a crash.
 */
@Composable
internal fun MobileThemeChoicePage() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val catalog by MobileThemeStore.catalog.collectAsStateWithLifecycle()
    val active by MobileThemeStore.active.collectAsStateWithLifecycle()
    val status by MobileThemeStore.status.collectAsStateWithLifecycle()
    val error by MobileThemeStore.lastError.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    val failureText = stringResource(R.string.mobile_theme_failed)

    /** Applies one theme id; the store reports a failure through [error]. */
    val choose: (String) -> Unit = { id ->
        scope.launch {
            try {
                // Tapping a theme is a manual request: allowed on metered data.
                val tokens = MobileThemeStore.select(id, allowMetered = true)
                message = when {
                    id.isBlank() -> null
                    else -> tokens?.name ?: context.getString(R.string.mobile_theme_import_failed)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                message = context.getString(R.string.mobile_theme_import_failed)
            }
        }
    }

    /** Fetches the catalog and its themes; the banner says what went wrong. */
    val retry: () -> Unit = {
        scope.launch {
            try {
                // "Check for new themes" is manual, so it is allowed on metered data.
                MobileThemeStore.refresh(allowMetered = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                // Already recorded by the store; the banner reads it.
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = try {
                MobileThemeStore.importFrom(uri).fold(
                    onSuccess = { tokens -> tokens.name },
                    onFailure = { context.getString(R.string.mobile_theme_import_failed) },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                context.getString(R.string.mobile_theme_import_failed)
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        if (error != null) {
            ThemeErrorBanner(
                detail = error,
                onRetry = retry,
                onCopy = {
                    clipboard.setText(AnnotatedString(error ?: failureText))
                    MobileThemeStore.clearError()
                },
            )
        }
        SettingsGroup(footer = stringResource(R.string.mobile_theme_footer)) {
            SettingsRow(
                icon = SfIcons.Appearance,
                title = stringResource(R.string.mobile_theme_none),
                trailing = {
                    if (active == null) Icon(Icons.Rounded.Check, contentDescription = null)
                },
                onClick = { choose("") },
            )
            ThemeRowDivider()
            SettingsRow(
                icon = SfIcons.Appearance,
                title = MobileThemes.DEFAULT.name,
                subtitle = if (catalog.isEmpty()) {
                    stringResource(R.string.mobile_theme_offline_ready)
                } else {
                    null
                },
                trailing = {
                    if (active?.id == MobileThemes.DEFAULT.id) {
                        Icon(Icons.Rounded.Check, contentDescription = null)
                    }
                },
                onClick = { choose(MobileThemeStore.BUILT_IN_ID) },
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
                    onClick = { choose(entry.id) },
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
                onClick = retry,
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

/**
 * A short, readable failure notice: what went wrong, a retry, and a copy of
 * the detail for a bug report. The app keeps working underneath it.
 */
@Composable
private fun ThemeErrorBanner(
    detail: String?,
    onRetry: () -> Unit,
    onCopy: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.mobile_theme_failed),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = detail.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                maxLines = 3,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                TextButton(onClick = onCopy) { Text(stringResource(R.string.mobile_theme_copy_error)) }
            }
        }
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
