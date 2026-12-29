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

import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.hoverable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.music.bitchord.R

/**
 * One destination in the rail: the glyph, the label, and where it goes.
 *
 * The rail carries its own order rather than the phone bar's, because the two
 * list the same four pages in different sequences — see
 * `docs/DEX_DESIGN_TOKENS.md`.
 */
data class DesktopRailItem(
    val label: String,
    val icon: ImageVector,
)

/**
 * The values the rail is drawn with, taken from desktopUi's sidebar. Each one
 * names the file it comes from; `docs/DEX_DESIGN_TOKENS.md` has the full table.
 *
 * They are literals of the desktop's own spacing rhythm, not Compose defaults:
 * tight rows, small glyphs, a shallow corner on each row. Only the heights
 * differ, because a 32dp desktop row is below what a finger can hit.
 */
private object RailTokens {
    /** `DesktopSidebarExpandedWidth`, `DesktopNavigationSidebar.kt:82`. */
    val PaddingExpanded = 12.dp

    /** `DesktopNavigationSidebar.kt:164-171`. */
    val PaddingCollapsed = 8.dp

    /** `SidebarDestination`, `DesktopNavigationSidebar.kt:470`. */
    val RowShapeExpanded = RoundedCornerShape(7.dp)

    /** `SidebarBrandRow`, `DesktopNavigationSidebar.kt:423`. */
    val BrandShape = RoundedCornerShape(8.dp)

    /** `DesktopNavigationSidebar.kt:487`. */
    val RowPaddingHorizontal = 9.dp

    /** `DesktopNavigationSidebar.kt:487`. */
    val RowPaddingVertical = 7.dp

    /** `DesktopNavigationSidebar.kt:495`. */
    val IconSize = 18.dp

    /** `DesktopNavigationSidebar.kt:498`. */
    val IconLabelGap = 10.dp

    /** `DesktopNavigationSidebar.kt:436`. */
    val BrandLabelGap = 9.dp

    /** `DesktopNavigationSidebar.kt:440`. */
    val BrandMarkWidth = 26.dp

    /** `DesktopNavigationSidebar.kt:440`. */
    val BrandMarkHeight = 17.dp

    /** `DesktopNavigationSidebar.kt:449`. */
    val BrandChevron = 17.dp

    /** `DesktopNavigationSidebar.kt:175`, `:183`. */
    val SectionGap = 10.dp

    /** `DesktopNavigationSidebar.kt:290`, `:312`. */
    val FootGap = 8.dp

    /** The selected row's wash, `DesktopNavigationSidebar.kt:471`. */
    const val SELECTED_WASH = 0.12f

    /** Android's minimum touch target; the desktop row is 32dp tall. */
    val MinTouchTarget = 48.dp

    /**
     * How long the rail takes to open or fold. A desktop panel slides over a
     * quarter of a second or so; anything shorter reads as a snap, anything
     * longer as a wait. The width, the row padding and the label's opacity all
     * run off this one number so they cannot drift apart.
     */
    const val EXPAND_MS = 280

    /** The least contrast the chosen glyph needs against its row. */
    const val MIN_ICON_CONTRAST = 3f
}

/**
 * The sidebar colour of the look the app is drawing.
 *
 * The desktop reads this from the `.bitlook` file. The app's dark scheme has no
 * sidebar role of its own, so the default look's own value is used; in the
 * light scheme the app's surfaceVariant (`#F2F2F7`) is already within three
 * steps of the neutral light look's sidebar (`#F2F2F4`), so it is left alone.
 */
@Composable
private fun railBackground(): Color {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    return if (dark) Color(0xFF141416) else scheme.surfaceVariant
}

/** The hairline round the rail: `hairlineBorder` in both the app's schemes. */
@Composable
private fun railDivider(): Color = MaterialTheme.colorScheme.outline

/**
 * The desktop chrome: the app's destinations down the left of the page instead
 * of under it, drawn the way desktopUi's sidebar draws them — a brand row at
 * the top with the fold control in it, one tight row per destination, and the
 * foot of the rail kept for the things that are not pages.
 *
 * Wide windows show the label, narrower ones only the icon. The window decides
 * until the user presses the fold control; from then on the user's choice wins.
 *
 * Folding is a transition, not a swap: one animated fraction drives the width,
 * the row padding and the label's opacity together, so the labels fade into the
 * room the rail is taking for them. [animateTransitions] false is the reduce
 * animation setting, and makes the same trip in no time at all.
 *
 * A pointer is not assumed: the desktop reveals its rows under a hover, but a
 * finger has no hover, so nothing here waits for one. The selected row is the
 * only row that is filled, and its glyph is always drawn.
 */
@Composable
fun DesktopRail(
    items: List<DesktopRailItem>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    onActiveItemTap: () -> Unit,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onToggleExpanded: () -> Unit = {},
    settingsSelected: Boolean = false,
    onOpenSettings: (() -> Unit)? = null,
    animateTransitions: Boolean = true,
) {
    val background = railBackground()
    val divider = railDivider()
    val fraction by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (animateTransitions) RailTokens.EXPAND_MS else 0,
            easing = FastOutSlowInEasing,
        ),
        label = "railExpandedFraction",
    )
    val width = lerp(DesktopShell.RAIL_COMPACT_WIDTH, DesktopShell.RAIL_WIDTH, fraction)
    val horizontal = lerp(RailTokens.PaddingCollapsed, RailTokens.PaddingExpanded, fraction)
    val topPadding = lerp(10.dp, 16.dp, fraction)
    val bottomPadding = lerp(8.dp, 12.dp, fraction)
    // While the labels are fading the rail still needs their width, so they are
    // drawn until the fade has finished rather than dropped on the first frame.
    val showLabels = fraction > 0.01f

    Box(
        modifier = modifier
            .width(width)
            .fillMaxHeight()
            .clipToBounds()
            .background(background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(
                    start = horizontal,
                    end = horizontal,
                    top = topPadding,
                    bottom = bottomPadding,
                ),
        ) {
            // The mark and the fold control, as one row: the desktop puts the
            // chevron here rather than in a row of its own at the foot, so the
            // rail's last row is a destination like any other.
            RailBrandRow(
                fraction = fraction,
                showLabels = showLabels,
                onToggle = onToggleExpanded,
            )
            Spacer(Modifier.height(RailTokens.SectionGap))

            items.forEachIndexed { index, item ->
                RailRow(
                    icon = item.icon,
                    label = item.label,
                    selected = index == selectedIndex && !settingsSelected,
                    fraction = fraction,
                    showLabels = showLabels,
                    backdrop = background,
                    role = Role.Tab,
                    onClick = {
                        if (index == selectedIndex && !settingsSelected) {
                            onActiveItemTap()
                        } else {
                            onSelected(index)
                        }
                    },
                )
            }

            Spacer(Modifier.weight(1f))
            HorizontalDivider(color = divider)
            Spacer(Modifier.height(RailTokens.FootGap))
            if (onOpenSettings != null) {
                RailRow(
                    icon = Icons.Rounded.Settings,
                    label = stringResource(R.string.settings),
                    selected = settingsSelected,
                    fraction = fraction,
                    showLabels = showLabels,
                    backdrop = background,
                    role = Role.Button,
                    onClick = { if (!settingsSelected) onOpenSettings() },
                )
                Spacer(Modifier.height(RailTokens.FootGap))
            }
        }
        // The edge between the rail and the page, as the desktop draws it.
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(1.dp)
                .fillMaxHeight()
                .background(divider),
        )
    }
}

/**
 * The app's mark, its name, and the control that folds the labels away.
 *
 * Folded, the row is the mark alone and pressing it brings the labels back —
 * the desktop's own arrangement, where the chevron is only drawn while there
 * is something for it to fold.
 */
@Composable
private fun RailBrandRow(
    fraction: Float,
    showLabels: Boolean,
    onToggle: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val expanded = showLabels
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RailTokens.MinTouchTarget)
            .clip(RailTokens.BrandShape)
            .clickable(
                onClickLabel = stringResource(
                    if (expanded) R.string.desktop_sidebar_collapse else R.string.desktop_sidebar_expand,
                ),
                role = Role.Button,
                onClick = onToggle,
            )
            .padding(horizontal = lerp(0.dp, 6.dp, fraction)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_logo),
            contentDescription = stringResource(R.string.app_name),
            colorFilter = ColorFilter.tint(ink.copy(alpha = 0.9f)),
            modifier = Modifier.size(RailTokens.BrandMarkWidth, RailTokens.BrandMarkHeight),
        )
        if (showLabels) {
            Spacer(Modifier.width(lerp(0.dp, RailTokens.BrandLabelGap, fraction)))
            Text(
                text = stringResource(R.string.app_name),
                color = ink.copy(alpha = 0.9f),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { alpha = fraction },
            )
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = Icons.Rounded.ChevronLeft,
                contentDescription = stringResource(R.string.desktop_sidebar_collapse),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.graphicsLayer { alpha = fraction }.size(RailTokens.BrandChevron),
            )
        }
    }
}

/**
 * One destination: glyph over label when there is room, glyph alone when there
 * is not. The accent marks the one that is open; everything else is the muted
 * ink, which is how the desktop separates the two without a second colour.
 *
 * The glyph is drawn for every row, selected or not, expanded or folded —
 * selection changes the wash behind it and the tint, never whether it is there.
 * The tint is kept opaque and checked against the row it sits on: a theme whose
 * accent matches the selected wash, or carries its own alpha, falls back to the
 * theme's text colour instead of vanishing into the row.
 */
@Composable
private fun RailRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    fraction: Float,
    showLabels: Boolean,
    backdrop: Color,
    role: Role,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val wash = scheme.onSurface.copy(alpha = RailTokens.SELECTED_WASH)
    val selectedBackdrop = lerp(backdrop, scheme.onSurface, RailTokens.SELECTED_WASH)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val rowWash = when {
        selected -> wash
        hovered -> scheme.onSurface.copy(alpha = RailTokens.SELECTED_WASH * 0.5f)
        else -> Color.Transparent
    }
    val iconTint = if (selected) {
        readableTint(scheme.primary, scheme.onSurface, selectedBackdrop)
    } else {
        scheme.onSurfaceVariant.copy(alpha = 1f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RailTokens.MinTouchTarget)
            .clip(RailTokens.RowShapeExpanded)
            .background(rowWash)
            .hoverable(interactionSource = interaction)
            .clickable(interactionSource = interaction, indication = null, role = role, onClick = onClick)
            .padding(
                horizontal = lerp(0.dp, RailTokens.RowPaddingHorizontal, fraction),
                vertical = RailTokens.RowPaddingVertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (showLabels) Arrangement.Start else Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = if (showLabels) null else label,
            tint = iconTint,
            modifier = Modifier.size(RailTokens.IconSize),
        )
        if (showLabels) {
            Spacer(Modifier.width(lerp(0.dp, RailTokens.IconLabelGap, fraction)))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) scheme.onSurface else scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { alpha = fraction },
            )
        }
    }
}

/**
 * [preferred] kept fully opaque, or [fallback] when it would not stand out
 * from [backdrop]. Never transparent: an accent with a zero alpha in it must
 * not erase the glyph it tints.
 */
private fun readableTint(preferred: Color, fallback: Color, backdrop: Color): Color {
    val accent = preferred.copy(alpha = 1f)
    val contrast = contrastRatio(accent, backdrop)
    return if (contrast >= RailTokens.MIN_ICON_CONTRAST) accent else fallback.copy(alpha = 1f)
}

/** The WCAG contrast ratio of two colours, 1.0 to 21.0. */
private fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}
