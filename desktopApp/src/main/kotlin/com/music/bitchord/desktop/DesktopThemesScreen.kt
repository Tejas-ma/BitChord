package com.music.bitchord.desktop

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Settings → App → Themes.
 *
 * Every card draws a small live preview from the theme's own tokens, so a look can be
 * judged before it is applied. Sync is explicit (opening the page and Refresh both ask the
 * public repository); a failure leaves the cache in place and says so above the grid.
 */
@Composable
internal fun DesktopThemesScreen(onDismiss: () -> Unit) {
    val catalogue by DesktopThemeEngine.catalogue.collectAsState()
    val active by DesktopThemeEngine.active.collectAsState()
    val status by DesktopThemeEngine.status.collectAsState()
    val syncing by DesktopThemeEngine.syncing.collectAsState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    // Opening the page syncs once. The local folders are also polled while it is open, so a
    // .bitlook edited in another window appears without a restart.
    LaunchedEffect(Unit) {
        launch { DesktopThemeEngine.refreshFromGithub() }
        while (isActive) {
            delay(2_000)
            DesktopThemeEngine.reloadImportedIfChanged()
        }
    }
    val needle = query.trim().lowercase()
    val shown = remember(catalogue, needle) {
        if (needle.isBlank()) {
            catalogue
        } else {
            catalogue.filter { theme ->
                theme.name.lowercase().contains(needle) ||
                    theme.description.lowercase().contains(needle) ||
                    theme.author.lowercase().contains(needle) ||
                    theme.tags.any { it.lowercase().contains(needle) } ||
                    (needle in setOf("live", "animated") && theme.isLive)
            }
        }
    }

    DesktopSettingsPageFrame(maxWidth = 1040.dp) {
        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.ArrowBack, DesktopStrings["back", "Back"], tint = DesktopSecondary)
            }
            Text(
                DesktopStrings["themes", "Themes"],
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            DesktopSearchField(
                query = query,
                onQueryChange = { query = it },
                onSearch = {},
                placeholder = DesktopStrings["themes_search_hint", "Search themes"],
                modifier = Modifier.width(260.dp),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(
                onClick = { scope.launch { DesktopThemeEngine.refreshFromGithub() } },
                enabled = !syncing,
            ) {
                Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (syncing) {
                        DesktopStrings["themes_syncing", "Syncing…"]
                    } else {
                        DesktopStrings["refresh", "Refresh"]
                    },
                )
            }
            TextButton(onClick = { DesktopThemeEngine.importWithDialog() }) {
                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(DesktopStrings["themes_import", "Import .bitlook"])
            }
        }
        status?.let { line ->
            Text(
                line,
                color = DesktopSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(shown, key = { it.id }) { theme ->
                ThemeCard(
                    theme = theme,
                    active = theme.id == active.id,
                    onApply = { DesktopThemeEngine.apply(theme) },
                    onExport = { DesktopThemeEngine.exportWithDialog(theme) },
                    onDelete = {
                        DesktopThemeEngine.delete(theme)
                        Unit
                    }.takeIf { theme.source == BitLookSource.IMPORTED },
                )
            }
        }
    }
}

@Composable
private fun ThemeCard(
    theme: BitLookTheme,
    active: Boolean,
    onApply: () -> Unit,
    onExport: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val palette = theme.palette
    var menuOpen by remember(theme.id) { mutableStateOf(false) }
    val shape = RoundedCornerShape(theme.cornerRadius)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.surface)
            .border(0.5.dp, if (active) palette.primaryAccent else palette.hairlineBorder, shape)
            .clickable(onClick = onApply)
            .padding(10.dp),
    ) {
        Box(Modifier.fillMaxWidth()) {
            ThemePreview(theme, Modifier.fillMaxWidth().height(156.dp))
            if (theme.isLive) {
                LivePill(
                    Modifier.align(Alignment.TopStart).padding(8.dp),
                    accent = palette.primaryAccent,
                    onAccent = palette.onAccent,
                )
            }
            if (active) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(palette.primaryAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Check, null, tint = palette.onAccent, modifier = Modifier.size(14.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    theme.name,
                    color = palette.onSurface,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    theme.description.ifBlank { theme.author.ifBlank { "Custom look" } },
                    color = palette.onSurfaceMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Rounded.MoreHoriz,
                        DesktopStrings["more", "More"],
                        tint = palette.onSurfaceMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (active) "Applied" else DesktopStrings["themes_apply", "Apply"]) },
                        onClick = {
                            menuOpen = false
                            onApply()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(DesktopStrings["themes_export", "Export .bitlook"]) },
                        leadingIcon = { Icon(Icons.Rounded.FileDownload, null) },
                        onClick = {
                            menuOpen = false
                            onExport()
                        },
                    )
                    onDelete?.let { delete ->
                        DropdownMenuItem(
                            text = { Text(DesktopStrings["delete", "Delete"]) },
                            leadingIcon = { Icon(Icons.Rounded.RemoveCircleOutline, null) },
                            onClick = {
                                menuOpen = false
                                delete()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LivePill(modifier: Modifier = Modifier, accent: Color, onAccent: Color) {
    Box(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(accent)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            "LIVE",
            color = onAccent,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )
    }
}

/**
 * The two-pane miniature: a sidebar and home cards on the left, artwork and transport on
 * the right. Live themes animate the same layer the real backdrop draws.
 */
@Composable
private fun ThemePreview(theme: BitLookTheme, modifier: Modifier = Modifier) {
    val palette = theme.palette
    val shape = RoundedCornerShape(theme.cornerRadius.coerceAtMost(16.dp))
    val phase = if (theme.isLive) {
        val transition = rememberInfiniteTransition(label = "theme-preview")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = (10_000f / theme.live.safeSpeed).toInt().coerceAtLeast(2_000),
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Restart,
            ),
            label = "preview-phase",
        )
        value
    } else {
        0f
    }
    val liveColors = remember(theme.id, theme.live) { theme.livePalette() }
    Box(
        modifier
            .clip(shape)
            .background(palette.background)
            .border(0.5.dp, palette.hairlineBorder, shape),
    ) {
        if (theme.isLive) {
            val glow = liveColors.firstOrNull() ?: palette.primaryAccent
            val shift = 0.5f + 0.5f * sin(phase * 2f * PI.toFloat())
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                glow.copy(alpha = 0.30f),
                                (liveColors.getOrNull(1) ?: palette.secondaryAccent).copy(alpha = 0.24f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            listOf(palette.primaryAccent.copy(alpha = 0.10f + 0.14f * shift), Color.Transparent),
                            radius = 260f + 40f * shift,
                        ),
                    ),
            )
        }
        Row(Modifier.fillMaxSize().padding(8.dp)) {
            // Sidebar and home cards.
            Column(
                Modifier
                    .width(78.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(theme.cornerRadius.coerceAtMost(10.dp)))
                    .background(palette.sidebarBackground)
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(3) { index ->
                        Box(
                            Modifier
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(if (index == 0) palette.primaryAccent else palette.onSurfaceMuted.copy(alpha = 0.45f)),
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                repeat(4) { index ->
                    Box(
                        Modifier
                            .fillMaxWidth(if (index == 0) 0.9f else 0.68f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                if (index == 0) palette.primaryAccent.copy(alpha = 0.75f)
                                else palette.onSurfaceMuted.copy(alpha = 0.30f),
                            ),
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(palette.surfaceVariant),
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(2) { index ->
                        Box(
                            Modifier
                                .weight(1f)
                                .height(46.dp)
                                .clip(RoundedCornerShape(theme.cornerRadius.coerceAtMost(8.dp)))
                                .background(
                                    if (index == 0) {
                                        Brush.linearGradient(
                                            listOf(
                                                palette.primaryAccent.copy(alpha = 0.55f),
                                                palette.secondaryAccent.copy(alpha = 0.35f),
                                            ),
                                        )
                                    } else {
                                        Brush.linearGradient(
                                            listOf(palette.surfaceVariant, palette.surfaceVariant),
                                        )
                                    },
                                ),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(theme.cornerRadius.coerceAtMost(8.dp)))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        palette.secondaryAccent.copy(alpha = 0.85f),
                                        palette.primaryAccent.copy(alpha = 0.65f),
                                    ),
                                ),
                            ),
                    )
                    Spacer(Modifier.width(7.dp))
                    Column(Modifier.weight(1f)) {
                        Box(
                            Modifier.fillMaxWidth(0.8f).height(4.dp).clip(RoundedCornerShape(2.dp))
                                .background(palette.onSurface.copy(alpha = 0.65f)),
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            Modifier.fillMaxWidth(0.55f).height(3.dp).clip(RoundedCornerShape(2.dp))
                                .background(palette.onSurfaceMuted.copy(alpha = 0.55f)),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(palette.onSurfaceMuted))
                        Box(Modifier.size(9.dp).clip(CircleShape).background(palette.primaryAccent))
                        Box(Modifier.size(5.dp).clip(CircleShape).background(palette.onSurfaceMuted))
                    }
                }
                Spacer(Modifier.height(7.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(palette.surfaceVariant),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(0.45f)
                            .fillMaxHeight()
                            .background(palette.primaryAccent),
                    )
                }
            }
        }
    }
}
