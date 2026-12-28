package com.music.bitchord.desktop

import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Radio
import bitchord.desktopapp.generated.resources.Res
import bitchord.desktopapp.generated.resources.logo_mark
import org.jetbrains.compose.resources.painterResource
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.security.CollectionLocks
import com.music.bitchord.ui.icons.BitChordIcons
import java.nio.file.Path

/** The window width at which the desktop shell takes over from the compact layout. */
internal val DesktopSidebarBreakpoint = 840.dp

internal val DesktopSidebarExpandedWidth = 220.dp
internal val DesktopSidebarCollapsedWidth = 64.dp

/** The drag strip along the top of the sidebar when it carries the caption buttons. */
private val SIDEBAR_CAPTION_HEIGHT = 34.dp

/**
 * The wide desktop's primary navigation.
 *
 * Collapsed it is a rail of glyphs; expanded it carries the account card, the
 * primary destinations, the listener's playlists with their custom covers and
 * lock badges, and a compact strip of the app's background services at the
 * foot. It is the same frosted pane as the rest of the window chrome, so it
 * follows Mica/Acrylic and the in-app glass the way the top bar does.
 *
 * Below [DesktopSidebarBreakpoint] this is not composed at all: the compact
 * layout keeps its floating bottom navigation.
 */
@Composable
internal fun DesktopNavigationSidebar(
    collapsed: Boolean,
    onToggleCollapsed: () -> Unit,
    destination: DesktopDestination,
    settingsOpen: Boolean,
    accountPlaylists: List<ShelfItem>,
    localPlaylists: List<DesktopPlaylist>,
    openedCollectionId: String?,
    accountAvatar: String?,
    accountName: String,
    accountSignedIn: Boolean,
    onOpenAccounts: () -> Unit,
    onDestinationSelected: (DesktopDestination) -> Unit,
    onOpenAccountPlaylist: (ShelfItem) -> Unit,
    onOpenLocalPlaylist: (DesktopPlaylist) -> Unit,
    onOpenSettings: () -> Unit,
    onVoiceSearch: () -> Unit,
    onIdentifySong: () -> Unit,
    lanSyncEnabled: Boolean,
    onLanSyncToggle: (Boolean) -> Unit,
    miniWidgetVisible: Boolean,
    onToggleMiniWidget: () -> Unit,
) {
    val width by animateDpAsState(
        targetValue = if (collapsed) DesktopSidebarCollapsedWidth else DesktopSidebarExpandedWidth,
        animationSpec = tween(180),
        label = "sidebarWidth",
    )
    val titleBarEnabled by DesktopTitleBarSetting.enabled.collectAsState()
    val inlineCaption = DesktopPlatform.drawsOwnWindowFrame && !titleBarEnabled
    val hiddenSidebar by DesktopSidebarVisibility.hidden.collectAsState()
    val lockedIds by CollectionLocks.locked.collectAsState()

    val compactDensity = DesktopThemeEngine.theme.compactDensity
    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            // The look's sidebar tint sits under the frosted edge, so Paper or Midnight reads
            // as itself rather than as the window material showing through.
            .background(DesktopThemeEngine.theme.palette.sidebarBackground.copy(alpha = 0.55f))
            .desktopWindowGlass(DesktopChromeEdge.END, fade = 0.07f),
    ) {
        Column(Modifier.fillMaxSize()) {
            // The window's caption now sits at the far end of the top bar, in the window's own
            // top-right corner, so the rail starts with its mark and keeps the whole strip free to
            // drag the window by.
            if (inlineCaption) {
                DesktopTitleBarDragArea(Modifier.fillMaxWidth().height(SIDEBAR_CAPTION_HEIGHT)) {
                    // Windows' caption controls live in the rail's head now that the
                    // floating header strip is gone, matching the window's top-right
                    // corner; macOS keeps its traffic lights where its users expect them.
                    if (DesktopPlatform.isWindows) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                            DesktopWindowButtons()
                        }
                    }
                }
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(
                        start = if (collapsed) 8.dp else 12.dp,
                        end = if (collapsed) 8.dp else 12.dp,
                        top = when {
                            inlineCaption -> 8.dp
                            compactDensity -> 10.dp
                            else -> 16.dp
                        },
                        bottom = if (compactDensity) 8.dp else 12.dp,
                    ),
            ) {
                SidebarBrandRow(collapsed, onToggleCollapsed)
                Spacer(Modifier.height(10.dp))
                SidebarAccountCard(
                    avatar = accountAvatar,
                    name = accountName,
                    signedIn = accountSignedIn,
                    collapsed = collapsed,
                    onClick = onOpenAccounts,
                )
                Spacer(Modifier.height(12.dp))
                SidebarDestination(BitChordIcons.Home, DesktopStrings["home", "Home"], destination == DesktopDestination.LISTEN_NOW, collapsed) {
                    onDestinationSelected(DesktopDestination.LISTEN_NOW)
                }
                SidebarDestination(Icons.Rounded.NewReleases, DesktopStrings["new", "New"], destination == DesktopDestination.NEW, collapsed) {
                    onDestinationSelected(DesktopDestination.NEW)
                }
                SidebarDestination(BitChordIcons.Search, DesktopStrings["search", "Search"], destination == DesktopDestination.SEARCH, collapsed) {
                    onDestinationSelected(DesktopDestination.SEARCH)
                }
                SidebarDestination(Icons.Rounded.Radio, DesktopStrings["radio", "Radio"], destination == DesktopDestination.RADIO, collapsed) {
                    onDestinationSelected(DesktopDestination.RADIO)
                }
                SidebarDestination(BitChordIcons.Library, DesktopStrings["library", "Library"], destination == DesktopDestination.LIBRARY, collapsed) {
                    onDestinationSelected(DesktopDestination.LIBRARY)
                }
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = desktopChromeDivider())
                Spacer(Modifier.height(10.dp))
                if (HISTORY_KEY !in hiddenSidebar) {
                    SidebarDestination(
                        BitChordIcons.Clock,
                        "History",
                        destination == DesktopDestination.HISTORY,
                        collapsed,
                        onHide = { DesktopSidebarVisibility.hide(HISTORY_KEY, "History") },
                    ) { onDestinationSelected(DesktopDestination.HISTORY) }
                }
                val queued by DesktopDownloadQueue.active.collectAsState()
                if (DOWNLOADS_KEY !in hiddenSidebar) {
                    SidebarDestination(
                        BitChordIcons.Download,
                        if (queued.isEmpty()) "Downloads" else "Downloads · ${queued.size}",
                        destination == DesktopDestination.DOWNLOADS,
                        collapsed,
                        onHide = { DesktopSidebarVisibility.hide(DOWNLOADS_KEY, "Downloads") },
                    ) { onDestinationSelected(DesktopDestination.DOWNLOADS) }
                }
                if (LOCAL_MUSIC_KEY !in hiddenSidebar) {
                    SidebarDestination(
                        BitChordIcons.Library,
                        "Local Music",
                        destination == DesktopDestination.LOCAL_MUSIC,
                        collapsed,
                        onHide = { DesktopSidebarVisibility.hide(LOCAL_MUSIC_KEY, "Local Music") },
                    ) { onDestinationSelected(DesktopDestination.LOCAL_MUSIC) }
                }
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = desktopChromeDivider())
                Spacer(Modifier.height(10.dp))

                val visibleAccount = accountPlaylists.filterNot { "account:${it.browseId}" in hiddenSidebar }
                val visibleLocal = localPlaylists.filterNot { "local:${it.id}" in hiddenSidebar }
                if (!collapsed && (visibleAccount.isNotEmpty() || visibleLocal.isNotEmpty())) {
                    Text(
                        "Playlists",
                        color = DesktopSecondary.copy(alpha = 0.72f),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 9.dp, bottom = 4.dp),
                    )
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = 8.dp),
                ) {
                    items(visibleAccount, key = { "account:${it.browseId}" }) { playlist ->
                        SidebarPlaylist(
                            title = playlist.title,
                            artworkUrl = DesktopPlaylistCovers.coverUrlFor(playlist.browseId)
                                ?: playlist.thumbnailUrl,
                            locked = CollectionLocks.normalize(playlist.browseId) in lockedIds,
                            selected = openedCollectionId == playlist.browseId,
                            collapsed = collapsed,
                            onClick = { onOpenAccountPlaylist(playlist) },
                            onHide = {
                                DesktopSidebarVisibility.hide("account:${playlist.browseId}", playlist.title)
                            },
                        )
                    }
                    items(visibleLocal, key = { "local:${it.id}" }) { playlist ->
                        val cover = playlist.customCoverPath
                            ?.let { path -> runCatching { DesktopPlaylistCovers.fileUrlFor(Path.of(path)) }.getOrNull() }
                            ?: playlist.songs.firstOrNull()?.thumbnailUrl
                        SidebarPlaylist(
                            title = playlist.title,
                            artworkUrl = cover,
                            locked = CollectionLocks.normalize(playlist.id) in lockedIds,
                            selected = openedCollectionId == playlist.id,
                            collapsed = collapsed,
                            onClick = { onOpenLocalPlaylist(playlist) },
                            onHide = { DesktopSidebarVisibility.hide("local:${playlist.id}", playlist.title) },
                        )
                    }
                    if (!collapsed && visibleAccount.isEmpty() && visibleLocal.isEmpty()) {
                        item {
                            Text(
                                "Your playlists will appear here",
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                                color = DesktopSecondary.copy(alpha = 0.68f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                HorizontalDivider(color = desktopChromeDivider())
                Spacer(Modifier.height(8.dp))
                if (!collapsed && hiddenSidebar.isNotEmpty()) {
                    DesktopSidebarRestoreRow(hiddenSidebar)
                }
                SidebarStatusStrip(
                    collapsed = collapsed,
                    lanSyncEnabled = lanSyncEnabled,
                    onLanSyncToggle = onLanSyncToggle,
                    onVoiceSearch = onVoiceSearch,
                    onIdentifySong = onIdentifySong,
                    miniWidgetVisible = miniWidgetVisible,
                    onToggleMiniWidget = onToggleMiniWidget,
                )
                Spacer(Modifier.height(4.dp))
                SidebarDestination(
                    Icons.Rounded.Settings,
                    "Settings",
                    settingsOpen,
                    collapsed,
                ) { onOpenSettings() }
                // Keeps the last row off the window's bottom edge, where a rounded window and a
                // docked player bar both cut close.
                Spacer(Modifier.height(8.dp))
            }
        }
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(1.dp)
                .fillMaxHeight()
                .background(desktopChromeDivider()),
        )
    }
}

/**
 * The listener's account, where the search field used to sit.
 *
 * Search has its own destination in the rail, so that slot is better spent on who is signed in:
 * the avatar, the channel name and its state, and one tap into the same switcher the toolbar's
 * account button opens — which is also where signing in, adding a channel and signing out live.
 */
@Composable
private fun SidebarAccountCard(
    avatar: String?,
    name: String,
    signedIn: Boolean,
    collapsed: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .desktopHoverFill(corner = 10.dp)
            .clickable(onClick = onClick)
            .padding(
                horizontal = if (collapsed) 0.dp else 8.dp,
                vertical = if (collapsed) 6.dp else 7.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
    ) {
        if (avatar != null) {
            DesktopArtwork(
                avatar,
                Modifier
                    .size(if (collapsed) 32.dp else 28.dp)
                    .clip(CircleShape)
                    .border(1.dp, DesktopThemeEngine.theme.palette.onSurface.copy(alpha = 0.16f), CircleShape),
                contentScale = ContentScale.Crop,
                px = 96,
            )
        } else {
            Box(
                Modifier
                    .size(if (collapsed) 32.dp else 28.dp)
                    .clip(CircleShape)
                    .background(DesktopThemeEngine.theme.palette.onSurface.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Person,
                    DesktopStrings["accounts", "Accounts"],
                    tint = DesktopSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        if (!collapsed) {
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    color = DesktopThemeEngine.theme.palette.onSurface,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (signedIn) {
                        DesktopStrings["signed_in", "Signed in"]
                    } else {
                        DesktopStrings["not_signed_in", "Not signed in"]
                    },
                    color = DesktopSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.Rounded.ManageAccounts,
                DesktopStrings["accounts", "Accounts"],
                tint = DesktopSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * The mark and the rail's own expand/collapse control. Clicking the mark opens Home; the chevron
 * beside it widens the rail to 220dp or folds it back to 64dp.
 */
@Composable
private fun SidebarBrandRow(collapsed: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .desktopHoverFill()
            .clickable(onClick = onToggle)
            .padding(horizontal = if (collapsed) 0.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
    ) {
        Image(
            painter = painterResource(Res.drawable.logo_mark),
            contentDescription = "BitChord",
            modifier = Modifier.size(width = 26.dp, height = 17.dp),
        )
        if (!collapsed) {
            Spacer(Modifier.width(9.dp))
            Text(
                "BitChord",
                color = DesktopThemeEngine.theme.palette.onSurface.copy(alpha = 0.9f),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = Icons.Rounded.ChevronLeft,
                contentDescription = "Collapse sidebar",
                tint = DesktopSecondary,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun SidebarDestination(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    collapsed: Boolean,
    onHide: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .desktopHoverFill()
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) DesktopThemeEngine.theme.palette.onSurface.copy(alpha = 0.12f) else Color.Transparent)
                .clickable(onClick = onClick)
                .then(
                    if (onHide == null) Modifier
                    else Modifier.pointerInput(onHide) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                    menuOpen = true
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    },
                )
                .padding(horizontal = if (collapsed) 0.dp else 9.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
        ) {
            Icon(
                icon,
                label,
                tint = if (selected) DesktopAccent else DesktopSecondary,
                modifier = Modifier.size(18.dp),
            )
            if (!collapsed) {
                Spacer(Modifier.width(10.dp))
                Text(
                    label,
                    color = if (selected) DesktopThemeEngine.theme.palette.onSurface else DesktopSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onHide != null) {
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(DesktopStrings["hide_from_sidebar", "Hide from sidebar"]) },
                    onClick = {
                        menuOpen = false
                        onHide()
                    },
                )
            }
        }
    }
}

@Composable
private fun SidebarPlaylist(
    title: String,
    artworkUrl: String?,
    locked: Boolean,
    selected: Boolean,
    collapsed: Boolean,
    onClick: () -> Unit,
    onHide: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .desktopHoverFill()
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) DesktopThemeEngine.theme.palette.onSurface.copy(alpha = 0.12f) else Color.Transparent)
                .clickable(onClick = onClick)
                .pointerInput(onHide) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                menuOpen = true
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
                .padding(horizontal = if (collapsed) 0.dp else 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
        ) {
            Box(Modifier.size(if (collapsed) 30.dp else 26.dp)) {
                DesktopArtwork(
                    artworkUrl,
                    Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp)),
                    px = ROW_ART_PX,
                )
                if (locked) {
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .size(13.dp)
                            .background(Color.Black.copy(alpha = 0.78f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Lock,
                            DesktopStrings["locked_badge", "Locked"],
                            tint = DesktopThemeEngine.theme.palette.onSurface,
                            modifier = Modifier.size(8.dp),
                        )
                    }
                }
            }
            if (!collapsed) {
                Spacer(Modifier.width(9.dp))
                Text(
                    title,
                    color = if (selected) DesktopThemeEngine.theme.palette.onSurface else DesktopSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(DesktopStrings["hide_from_sidebar", "Hide from sidebar"]) },
                onClick = {
                    menuOpen = false
                    onHide()
                },
            )
        }
    }
}

/** LAN sync, voice search and song recognition, as compact glyphs at the foot. */
@Composable
private fun SidebarStatusStrip(
    collapsed: Boolean,
    lanSyncEnabled: Boolean,
    onLanSyncToggle: (Boolean) -> Unit,
    onVoiceSearch: () -> Unit,
    onIdentifySong: () -> Unit,
    miniWidgetVisible: Boolean,
    onToggleMiniWidget: () -> Unit,
) {
    val lanStatus by DesktopLanSync.status.collectAsState()
    val lanConnected by DesktopLanSync.connected.collectAsState()
    val lanTint = when {
        !lanSyncEnabled || lanStatus == DesktopLanSyncStatus.OFF -> DesktopSecondary
        lanStatus == DesktopLanSyncStatus.FOLLOWING || lanConnected -> Color(0xFF34C759)
        lanStatus == DesktopLanSyncStatus.REFUSED -> Color(0xFFFF453A)
        lanStatus == DesktopLanSyncStatus.PAIRING -> Color(0xFFFF9500)
        lanStatus == DesktopLanSyncStatus.SEARCHING -> Color(0xFFFFCC00)
        else -> DesktopSecondary
    }
    if (collapsed) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            SidebarStatusButton(Icons.Rounded.Cloud, "LAN sync", lanTint) {
                onLanSyncToggle(!lanSyncEnabled)
            }
            SidebarStatusButton(Icons.Rounded.Mic, "Voice search", DesktopSecondary, onVoiceSearch)
            SidebarStatusButton(Icons.Rounded.GraphicEq, "Identify song", DesktopSecondary, onIdentifySong)
            SidebarStatusButton(
                Icons.Rounded.OpenInNew,
                if (miniWidgetVisible) "Close mini player" else "Mini player",
                if (miniWidgetVisible) DesktopAccent else DesktopSecondary,
                onToggleMiniWidget,
            )
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SidebarStatusButton(Icons.Rounded.Cloud, "LAN sync", lanTint) {
                onLanSyncToggle(!lanSyncEnabled)
            }
            SidebarStatusButton(Icons.Rounded.Mic, "Voice search", DesktopSecondary, onVoiceSearch)
            SidebarStatusButton(Icons.Rounded.GraphicEq, "Identify song", DesktopSecondary, onIdentifySong)
            SidebarStatusButton(
                Icons.Rounded.OpenInNew,
                if (miniWidgetVisible) "Close mini player" else "Mini player",
                if (miniWidgetVisible) DesktopAccent else DesktopSecondary,
                onToggleMiniWidget,
            )
            Spacer(Modifier.weight(1f))
            Text(
                when (lanStatus) {
                    DesktopLanSyncStatus.FOLLOWING -> "Synced"
                    DesktopLanSyncStatus.SEARCHING -> "Searching"
                    DesktopLanSyncStatus.REFUSED -> "Refused"
                    DesktopLanSyncStatus.PAIRING -> "Pairing"
                    DesktopLanSyncStatus.SIGNED_OUT -> "Signed out"
                    DesktopLanSyncStatus.OFF -> "LAN off"
                },
                color = lanTint.copy(alpha = 0.9f),
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SidebarStatusButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .desktopHoverWash()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(16.dp))
    }
}
