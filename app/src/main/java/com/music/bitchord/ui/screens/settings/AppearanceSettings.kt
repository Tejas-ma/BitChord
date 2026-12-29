package com.music.bitchord.ui.screens.settings


import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.lansync.LanSyncAndroid
import com.music.bitchord.lansync.LanSyncDevice
import com.music.bitchord.lansync.LanSyncHost
import com.music.bitchord.lansync.LanSyncPending
import com.music.bitchord.lansync.lanSyncLocalHostAddress
import com.music.bitchord.ui.components.QrCode
import com.music.bitchord.wear.WatchInstaller
import android.content.Context
import androidx.annotation.StringRes
import android.content.Intent
import android.media.AudioFormat
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOff
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Gradient
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.MusicOff
import androidx.compose.material.icons.rounded.MotionPhotosOff
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.WebAssetOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.Wifi
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import com.music.bitchord.data.lyrics.translationLanguageName
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import com.music.bitchord.ui.components.BiometricGate
import com.music.bitchord.ui.components.IosSwitch
import com.music.bitchord.data.security.CollectionLocks
import com.music.bitchord.data.security.LockTimeout
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import com.music.bitchord.ui.haptics.HapticsSettings
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import com.music.bitchord.AppIcon
import com.music.bitchord.BuildConfig
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import com.music.bitchord.ui.components.LocalDesktopContentHeader
import com.music.bitchord.ui.components.PillSegmentedControl
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.components.languageDisplayNameRes
import com.music.bitchord.ui.components.MessageState
import com.music.bitchord.ui.components.SearchField
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.performance.resolvePerformanceRefreshRate
import com.music.bitchord.ui.performance.supportedPerformanceRefreshRates
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.DebugLog
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.OutputPcmMode
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.data.settings.AutomixPerformanceMode
import com.music.bitchord.playback.smart.AutomixModels
import com.music.bitchord.R
import com.music.bitchord.data.sources.DeviceCodecs
import com.music.bitchord.data.settings.AudioQuality
import com.music.bitchord.data.settings.DownloadQuality
import com.music.bitchord.data.settings.ThemeMode
import com.music.bitchord.ui.desktop.UserShell
import com.music.bitchord.data.settings.AppFont
import com.music.bitchord.data.settings.PlayerTheme
import com.music.bitchord.data.stats.Backup
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.ui.player.fullBleedArtworkAvailable
import com.music.bitchord.ui.theme.applyThemeSurface
import com.music.bitchord.ui.theme.themeBackdrop
import com.music.bitchord.ui.theme.themeSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.util.Locale
import com.music.bitchord.ui.screens.*

internal data class AppearanceActions(
    val onOpenChoice: (SettingsChoiceKind) -> Unit,
    val onSpotifyCanvasAuth: () -> Unit,
    val onEditM8tecCanvas: () -> Unit,
    val onEditSignatureApi: () -> Unit,
    val onLyricsSources: () -> Unit,
    val onTranslationLanguage: () -> Unit,
    val onAppLanguage: () -> Unit,
)
@Composable
internal fun AppearanceSettings(
    search: SettingsSearch,
    windowWidth: Dp,
    actions: AppearanceActions,
) {
    val context = LocalContext.current
    val theme by AppSettings.themeMode.collectAsStateWithLifecycle()
    val appFont by AppSettings.appFont.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val startupAnimation by AppSettings.startupAnimation.collectAsStateWithLifecycle()
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val disableBlendEffects by AppSettings.disableBlendEffects.collectAsStateWithLifecycle()
    val liquidGlass by AppSettings.liquidGlass.collectAsStateWithLifecycle()
    val glassPerformance by AppSettings.glassPerformance.collectAsStateWithLifecycle()
    val progressiveBlur by AppSettings.progressiveBlur.collectAsStateWithLifecycle()
    val liquidGlassSupported = isGlassSupported()
    val fullBleedArtwork by AppSettings.fullBleedArtwork.collectAsStateWithLifecycle()
    val portraitCoverArt by AppSettings.portraitCoverArt.collectAsStateWithLifecycle()
    val fullBleedDetailArtwork by AppSettings.fullBleedDetailArtwork.collectAsStateWithLifecycle()
    val showTotalDuration by AppSettings.showTotalDuration.collectAsStateWithLifecycle()
    val playerTheme by AppSettings.playerTheme.collectAsStateWithLifecycle()
    val animatedCanvas by AppSettings.animatedCanvas.collectAsStateWithLifecycle()
    val canvasEnabled by AppSettings.canvasEnabled.collectAsStateWithLifecycle()
    val disableArtistVideo by AppSettings.disableArtistVideo.collectAsStateWithLifecycle()
    val canvasOverCellular by AppSettings.canvasOverCellular.collectAsStateWithLifecycle()
    val signatureApiEnabled by AppSettings.signatureApiEnabled.collectAsStateWithLifecycle()
    val signatureApiUrl by AppSettings.signatureApiUrl.collectAsStateWithLifecycle()
    val m8tecCanvasUrl by AppSettings.m8tecCanvasUrl.collectAsStateWithLifecycle()
    val liveMediaCover by AppSettings.liveMediaCoverEnabled.collectAsStateWithLifecycle()
    val animatedLiveCover by AppSettings.animatedLiveCoverEnabled.collectAsStateWithLifecycle()
    val liveCoverLyrics by AppSettings.liveCoverLyricsEnabled.collectAsStateWithLifecycle()
    val syncedLyrics by AppSettings.syncedLyrics.collectAsStateWithLifecycle()
    val hideLyricsPreview by AppSettings.hideLyricsPreview.collectAsStateWithLifecycle()
    val lyricsBlur by AppSettings.lyricsBlur.collectAsStateWithLifecycle()
    val lyricsSources by AppSettings.lyricsSources.collectAsStateWithLifecycle()
    val translationLanguage by AppSettings.translationLanguage.collectAsStateWithLifecycle()

    var liveWallpaperActive by remember { mutableStateOf(false) }
    var shareArtwork by remember { mutableStateOf(com.music.bitchord.playback.SharedMediaShare.isEnabled(context)) }
    var shareApproved by remember { mutableStateOf(com.music.bitchord.playback.SharedMediaShare.isApproved(context, com.music.bitchord.playback.SharedMediaShare.TARGET_PACKAGE)) }
    LaunchedEffect(Unit) {
        while (true) {
            liveWallpaperActive = com.music.bitchord.playback.LiveWallpaperLauncher.isActive(context)
            delay(1_000L)
        }
    }

        SearchableSettingsGroup(search, header = stringResource(R.string.appearance)) {
            val themeTitle = stringResource(R.string.theme)
            row(themeTitle, "dark mode", "light mode") {
                SettingsRow(icon = Icons.Rounded.Brightness4, title = themeTitle)
                SegmentedControl(
                    options = ThemeMode.entries.map { it.localizedLabel() },
                    selectedIndex = ThemeMode.entries.indexOf(theme),
                    onSelect = { AppSettings.setThemeMode(ThemeMode.entries[it]) },
                    modifier = Modifier.padding(start = ROW_INSET, end = ROW_INSET, bottom = 14.dp),
                )
            }
            // Where the app runs in a desktop window (Samsung DeX, a wide
            // window), the shell can draw the phone's tabs or the desktop's
            // rail. This is the user's answer; Auto is the default and keeps
            // the window in charge, which is what every build before this
            // row did.
            val userShell by AppSettings.userShell.collectAsStateWithLifecycle()
            val desktopLayoutTitle = stringResource(R.string.desktop_layout)
            row(desktopLayoutTitle, "dex", "desktop", "tablet", "window", "rail", "sidebar", "layout") {
                SettingsRow(
                    icon = SfIcons.Apps,
                    title = desktopLayoutTitle,
                    subtitle = userShell.description(),
                    value = userShell.localizedLabel(),
                    onClick = { actions.onOpenChoice(SettingsChoiceKind.DESKTOP_LAYOUT) },
                )
            }
            // A .bitlook theme, when one is chosen. Its colours, its mode and
            // its effects all come from the file; the app's own look is what
            // an unchosen row means.
            val mobileTheme by com.music.bitchord.data.themes.MobileThemeStore.active.collectAsStateWithLifecycle()
            val mobileThemeTitle = stringResource(R.string.mobile_theme)
            row(mobileThemeTitle, "bitlook", "theme", "skin", "appearance") {
                SettingsRow(
                    icon = SfIcons.Appearance,
                    title = mobileThemeTitle,
                    subtitle = mobileTheme?.name ?: stringResource(R.string.mobile_theme_none),
                    value = if (mobileTheme == null) "" else mobileTheme!!.baseMode.name.lowercase(),
                    onClick = { actions.onOpenChoice(SettingsChoiceKind.MOBILE_THEME) },
                )
            }
            val fontTitle = stringResource(R.string.font)
            row(fontTitle, "typeface", "sf pro", "legacy") {
                SettingsRow(
                    icon = SfIcons.Font,
                    title = fontTitle,
                    subtitle = appFont.description(),
                    value = appFont.localizedLabel(),
                    onClick = { actions.onOpenChoice(SettingsChoiceKind.FONT) },
                )
            }
            val reduceAnimationTitle = stringResource(R.string.reduce_animation)
            row(reduceAnimationTitle, "motion") {
                SettingsRow(
                    icon = SfIcons.MotionPhotosOff,
                    title = reduceAnimationTitle,
                    subtitle = stringResource(R.string.reduce_animation_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = reduceAnimation,
                            onCheckedChange = AppSettings::setReduceAnimation,
                        )
                    },
                    onClick = { AppSettings.setReduceAnimation(!reduceAnimation) },
                )
            }
            val startupAnimationTitle = stringResource(R.string.startup_animation)
            row(startupAnimationTitle, "motion", "launch", "entrance") {
                SettingsRow(
                    icon = SfIcons.Play,
                    title = startupAnimationTitle,
                    subtitle = stringResource(R.string.startup_animation_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = startupAnimation,
                            onCheckedChange = AppSettings::setStartupAnimation,
                        )
                    },
                    onClick = { AppSettings.setStartupAnimation(!startupAnimation) },
                )
            }
            val reduceDynamicBlurTitle = stringResource(R.string.reduce_dynamic_blur)
            row(reduceDynamicBlurTitle, "blur", "performance") {
                SettingsRow(
                    icon = SfIcons.BlurOff,
                    title = reduceDynamicBlurTitle,
                    subtitle = stringResource(R.string.reduce_dynamic_blur_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = reduceDynamicBlur,
                            onCheckedChange = AppSettings::setReduceDynamicBlur,
                        )
                    },
                    onClick = { AppSettings.setReduceDynamicBlur(!reduceDynamicBlur) },
                )
            }
            val disableBlendEffectsTitle = stringResource(R.string.disable_blend_effects)
            row(disableBlendEffectsTitle, "blend", "blending", "colour", "color", "tint", "player", "menu") {
                SettingsRow(
                    icon = SfIcons.Gradient,
                    title = disableBlendEffectsTitle,
                    subtitle = stringResource(R.string.disable_blend_effects_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = disableBlendEffects,
                            onCheckedChange = AppSettings::setDisableBlendEffects,
                        )
                    },
                    onClick = { AppSettings.setDisableBlendEffects(!disableBlendEffects) },
                )
            }
            val liquidGlassTitle = stringResource(R.string.liquid_glass)
            row(liquidGlassTitle, "glass", "blur") {
                SettingsRow(
                    icon = SfIcons.AutoAwesome,
                    title = liquidGlassTitle,
                    subtitle = stringResource(
                        if (liquidGlassSupported) {
                            R.string.liquid_glass_subtitle
                        } else {
                            R.string.liquid_glass_unavailable
                        },
                    ),
                    enabled = liquidGlassSupported,
                    trailing = {
                        IosSwitch(
                            checked = liquidGlass,
                            onCheckedChange = AppSettings::setLiquidGlass,
                            enabled = liquidGlassSupported,
                        )
                    },
                    onClick = { AppSettings.setLiquidGlass(!liquidGlass) },
                )
            }
            // One line each, like Direct Source Stream under Sources, and only
            // while Liquid Glass is on: they qualify the glass rather than standing
            // on their own. Progressive Blur has its own switch because it costs
            // frames of its own. Reduce dynamic blur turns it off.
            if (liquidGlass && liquidGlassSupported) {
                val glassPerformanceTitle = stringResource(R.string.glass_performance)
                row(glassPerformanceTitle, "glass", "performance", "refraction", "frosted", "lag", divided = false) {
                    SettingsSubRow(
                        title = glassPerformanceTitle,
                        checked = glassPerformance,
                        onCheckedChange = AppSettings::setGlassPerformance,
                    )
                }
                val progressiveBlurTitle = stringResource(R.string.progressive_blur)
                row(progressiveBlurTitle, "blur", "status bar", "top", divided = false) {
                    SettingsSubRow(
                        title = progressiveBlurTitle,
                        checked = progressiveBlur,
                        onCheckedChange = AppSettings::setProgressiveBlur,
                    )
                }
            }
            // Left out where the player won't honour it: a window too wide for
            // the player to fill and too narrow to stand a page beside it keeps
            // the sleeve either way. A docked pane is a phone's width, so it does
            // honour it — see [fullBleedArtworkAvailable].
            if (fullBleedArtworkAvailable(windowWidth)) {
                val fullScreenCoverArtTitle = stringResource(R.string.full_screen_cover_art)
                row(fullScreenCoverArtTitle, "artwork", "player") {
                    SettingsRow(
                        icon = SfIcons.Fullscreen,
                        title = fullScreenCoverArtTitle,
                        subtitle = stringResource(R.string.full_screen_cover_art_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = fullBleedArtwork,
                                onCheckedChange = AppSettings::setFullBleedArtwork,
                            )
                        },
                        onClick = { AppSettings.setFullBleedArtwork(!fullBleedArtwork) },
                    )
                }
                // Qualifies the full-screen cover rather than standing on its
                // own, so one line under it and only while it is on: a card
                // sleeve has no banner to reshape.
                if (fullBleedArtwork) {
                    val portraitCoverArtTitle = stringResource(R.string.portrait_cover_art)
                    row(portraitCoverArtTitle, "4:3", "3:4", "portrait", "artwork", "cover", divided = false) {
                        SettingsSubRow(
                            title = portraitCoverArtTitle,
                            checked = portraitCoverArt,
                            onCheckedChange = AppSettings::setPortraitCoverArt,
                        )
                    }
                }
            }
            // Listed at every width: the page itself keeps the framed sleeve
            // wherever a square the window's width wouldn't fit — see
            // [ReleaseHeader].
            val fullScreenDetailCoverTitle = stringResource(R.string.full_screen_detail_cover)
            row(fullScreenDetailCoverTitle, "artwork", "album", "playlist", "cover") {
                SettingsRow(
                    icon = SfIcons.Fullscreen,
                    title = fullScreenDetailCoverTitle,
                    subtitle = stringResource(R.string.full_screen_detail_cover_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = fullBleedDetailArtwork,
                            onCheckedChange = AppSettings::setFullBleedDetailArtwork,
                        )
                    },
                    onClick = { AppSettings.setFullBleedDetailArtwork(!fullBleedDetailArtwork) },
                )
            }
            // Off, the phone's wallpaper stays exactly as the listener set it,
            // so this is the one appearance switch that reaches outside the app.
            val liveMediaCoverTitle = stringResource(R.string.live_media_cover)
            row(liveMediaCoverTitle, "wallpaper", "lock screen", "cover", "animation", "live") {
                SettingsRow(
                    icon = SfIcons.Animation,
                    title = liveMediaCoverTitle,
                    subtitle = stringResource(R.string.live_media_cover_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = liveMediaCover,
                            onCheckedChange = AppSettings::setLiveMediaCoverEnabled,
                        )
                    },
                    onClick = { AppSettings.setLiveMediaCoverEnabled(!liveMediaCover) },
                )
            }
            // Both sub-options sit directly under the parent and are inert while
            // it is off: the wallpaper they draw on is the listener's own.
            val animatedLiveCoverTitle = stringResource(R.string.live_media_cover_animated)
            // Turning either sub-option on is the moment the moving wallpaper
            // becomes the point: offer the system's picker once, unless
            // BitChord's engine is already what is applied. Dismissing it costs
            // nothing — the row below stays until the engine is selected, and
            // later toggles and track changes never reopen it.
            val setAnimatedLiveCover: (Boolean) -> Unit = { value ->
                AppSettings.setAnimatedLiveCoverEnabled(value)
                if (value && liveMediaCover) {
                    com.music.bitchord.playback.LiveWallpaperLauncher.activateIfNeeded(context)
                }
            }
            row(animatedLiveCoverTitle, "wallpaper", "lock screen", "cover", "motion", "animation", "live") {
                SettingsRow(
                    icon = SfIcons.Animation,
                    title = animatedLiveCoverTitle,
                    subtitle = stringResource(R.string.live_media_cover_animated_subtitle),
                    enabled = liveMediaCover,
                    trailing = {
                        IosSwitch(
                            checked = animatedLiveCover,
                            onCheckedChange = setAnimatedLiveCover,
                            enabled = liveMediaCover,
                        )
                    },
                    onClick = { setAnimatedLiveCover(!animatedLiveCover) },
                )
            }
            val liveCoverLyricsTitle = stringResource(R.string.live_media_cover_lyrics)
            val setLiveCoverLyrics: (Boolean) -> Unit = { value ->
                AppSettings.setLiveCoverLyricsEnabled(value)
                if (value && liveMediaCover) {
                    com.music.bitchord.playback.LiveWallpaperLauncher.activateIfNeeded(context)
                }
            }
            row(liveCoverLyricsTitle, "wallpaper", "lock screen", "lyrics", "line", "live") {
                SettingsRow(
                    icon = SfIcons.MusicNote,
                    title = liveCoverLyricsTitle,
                    subtitle = stringResource(R.string.live_media_cover_lyrics_subtitle),
                    enabled = liveMediaCover,
                    trailing = {
                        IosSwitch(
                            checked = liveCoverLyrics,
                            onCheckedChange = setLiveCoverLyrics,
                            enabled = liveMediaCover,
                        )
                    },
                    onClick = { setLiveCoverLyrics(!liveCoverLyrics) },
                )
            }
            // A status row while either moving mode is on: it says whether the
            // engine is already applied, and opens the picker again if the
            // listener dismissed it. The picker's own prompt is where Lock
            // screen is chosen; the app must not decide that for them.
            val liveCoverStatus by
                com.music.bitchord.playback.LiveWallpaperBridge.coverStatus.collectAsStateWithLifecycle()
            if (liveMediaCover && animatedLiveCover) {
                val statusTitle = stringResource(R.string.live_cover_status)
                val statusText = stringResource(
                    when (liveCoverStatus) {
                        com.music.bitchord.playback.LiveCoverStatus.OFF -> R.string.live_cover_status_off
                        com.music.bitchord.playback.LiveCoverStatus.MOBILE_BLOCKED -> R.string.live_cover_status_mobile_blocked
                        com.music.bitchord.playback.LiveCoverStatus.LOADING -> R.string.live_cover_status_loading
                        com.music.bitchord.playback.LiveCoverStatus.PLAYING -> R.string.live_cover_status_playing
                        com.music.bitchord.playback.LiveCoverStatus.LYRICS -> R.string.live_cover_status_lyrics
                        com.music.bitchord.playback.LiveCoverStatus.NO_CLIP -> R.string.live_cover_status_no_clip
                        com.music.bitchord.playback.LiveCoverStatus.PLAYER_ERROR -> R.string.live_cover_status_player_error
                        null -> R.string.live_cover_status_loading
                    },
                )
                row(statusTitle, "wallpaper", "status", "live", "cover", "error", "clip") {
                    SettingsRow(
                        icon = SfIcons.Info,
                        title = statusTitle,
                        subtitle = statusText,
                    )
                }
            }
            if (liveMediaCover && (animatedLiveCover || liveCoverLyrics)) {
                val liveWallpaperTitle = stringResource(R.string.live_media_cover_wallpaper)
                row(liveWallpaperTitle, "wallpaper", "picker", "live", "lock screen", "home screen") {
                    SettingsRow(
                        icon = SfIcons.Fullscreen,
                        title = liveWallpaperTitle,
                        subtitle = stringResource(
                            if (liveWallpaperActive) {
                                R.string.live_media_cover_wallpaper_active_subtitle
                            } else {
                                R.string.live_media_cover_wallpaper_subtitle
                            },
                        ),
                        onClick = {
                            com.music.bitchord.playback.LiveWallpaperLauncher.openPicker(context)
                        },
                    )
                }
            }
            // Some OEM builds refuse third-party lock-screen wallpapers. Say so
            // in place, once, rather than leaving the switch looking broken —
            // it is informational only and never blocks or retries on its own.
            val liveWallpaperRestricted by
                com.music.bitchord.playback.LiveMediaCoverWallpaper.restricted.collectAsStateWithLifecycle()
            if (liveMediaCover && liveWallpaperRestricted) {
                val restrictedTitle = stringResource(R.string.live_media_cover_restricted)
                row(restrictedTitle, "wallpaper", "lock screen", "restricted", "oem") {
                    SettingsRow(
                        icon = SfIcons.Warning,
                        title = restrictedTitle,
                        subtitle = stringResource(R.string.live_media_cover_restricted_subtitle),
                    )
                }
            }
            // Shared canvas / animated cover for approved lock-screen apps.
            // Off by default; enabling it turns on the read-only provider, the
            // MediaSession extra and the explicit track-change broadcast.
            val shareArtworkTitle = stringResource(R.string.shared_artwork_title)
            row(shareArtworkTitle, "canvas", "animated", "cover", "lock screen", "share", "wallpaper") {
                SettingsRow(
                    icon = SfIcons.Share,
                    title = shareArtworkTitle,
                    subtitle = stringResource(R.string.shared_artwork_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = shareArtwork,
                            onCheckedChange = { value ->
                                shareArtwork = value
                                com.music.bitchord.playback.SharedMediaShare.setEnabled(context, value)
                            },
                        )
                    },
                    onClick = {
                        shareArtwork = !shareArtwork
                        com.music.bitchord.playback.SharedMediaShare.setEnabled(context, shareArtwork)
                    },
                )
            }
            if (shareArtwork) {
                val shareApprovedTitle = stringResource(R.string.shared_artwork_approve_target)
                row(shareApprovedTitle, "wallpaper", "approve", "share", "canvas") {
                    SettingsRow(
                        icon = SfIcons.Lock,
                        title = shareApprovedTitle,
                        subtitle = stringResource(R.string.shared_artwork_approve_target_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = shareApproved,
                                onCheckedChange = { value ->
                                    shareApproved = value
                                    com.music.bitchord.playback.SharedMediaShare.setApproved(
                                        context,
                                        com.music.bitchord.playback.SharedMediaShare.TARGET_PACKAGE,
                                        value,
                                    )
                                },
                            )
                        },
                        onClick = {
                            shareApproved = !shareApproved
                            com.music.bitchord.playback.SharedMediaShare.setApproved(
                                context,
                                com.music.bitchord.playback.SharedMediaShare.TARGET_PACKAGE,
                                shareApproved,
                            )
                        },
                    )
                }
            }
            val showTotalDurationTitle = stringResource(R.string.show_total_duration)
            row(showTotalDurationTitle, "seek bar", "remaining time", "duration", "song length") {
                SettingsRow(
                    icon = SfIcons.Clock,
                    title = showTotalDurationTitle,
                    subtitle = stringResource(R.string.show_total_duration_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = showTotalDuration,
                            onCheckedChange = AppSettings::setShowTotalDuration,
                        )
                    },
                    onClick = { AppSettings.setShowTotalDuration(!showTotalDuration) },
                )
            }
            val playerThemeTitle = stringResource(R.string.player_theme)
            row(playerThemeTitle, "background", "player", "mesh", "gradient", "legacy", "simple", "blur") {
                SettingsRow(
                    icon = SfIcons.Gradient,
                    title = playerThemeTitle,
                    subtitle = playerTheme.description(),
                )
                SegmentedControl(
                    options = PlayerTheme.entries.map { it.localizedLabel() },
                    selectedIndex = PlayerTheme.entries.indexOf(playerTheme),
                    onSelect = { AppSettings.setPlayerTheme(PlayerTheme.entries[it]) },
                    modifier = Modifier.padding(start = ROW_INSET, end = ROW_INSET, bottom = 14.dp),
                )
            }
            val animatedCoverArtTitle = stringResource(R.string.animated_cover_art)
            // Carries the keywords of the rows that only appear once it is on,
            // so searching "spotify" with animated covers switched off turns up
            // the switch that brings the Spotify row back rather than nothing.
            row(animatedCoverArtTitle, "canvas", "video", "spotify") {
                SettingsRow(
                    icon = SfIcons.Animation,
                    title = animatedCoverArtTitle,
                    subtitle = stringResource(R.string.animated_cover_art_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = animatedCanvas,
                            onCheckedChange = AppSettings::setAnimatedCanvas,
                        )
                    },
                    onClick = { AppSettings.setAnimatedCanvas(!animatedCanvas) },
                )
            }
            // BitChord's own Canvas: a highlight cut from the track's music
            // video. Its own switch, off by default, and independent of the
            // catalogue providers above — see AppSettings.canvasEnabled.
            val bitChordCanvasTitle = stringResource(R.string.bitchord_canvas)
            row(bitChordCanvasTitle, "canvas", "bitchord", "highlight") {
                SettingsRow(
                    icon = SfIcons.Animation,
                    title = bitChordCanvasTitle,
                    subtitle = stringResource(R.string.bitchord_canvas_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = canvasEnabled,
                            onCheckedChange = AppSettings::setCanvasEnabled,
                        )
                    },
                    onClick = { AppSettings.setCanvasEnabled(!canvasEnabled) },
                )
            }
            val disableArtistVideoTitle = stringResource(R.string.disable_artist_video)
            row(disableArtistVideoTitle, "artist", "video", "motion") {
                SettingsRow(
                    icon = SfIcons.Video,
                    title = disableArtistVideoTitle,
                    subtitle = stringResource(R.string.disable_artist_video_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = disableArtistVideo,
                            onCheckedChange = AppSettings::setDisableArtistVideo,
                        )
                    },
                    onClick = { AppSettings.setDisableArtistVideo(!disableArtistVideo) },
                )
            }
            // Reads as part of the Animated cover art option above it, not
            // as a separate setting. Nothing to narrow while the clip itself
            // is off. Defaults to off: a clip loops for as long as its track
            // plays, so on cellular this is not a one-time video cost but
            // that cost repeated on every loop — see AppSettings.canvasOverCellular.
            if (animatedCanvas) {
                val coverCellularTitle = stringResource(R.string.animated_cover_cellular)
                row(coverCellularTitle, "canvas", "cellular", divided = false) {
                    SettingsSubRow(
                        title = coverCellularTitle,
                        checked = canvasOverCellular,
                        onCheckedChange = AppSettings::setCanvasOverCellular,
                    )
                }
            }
            if (animatedCanvas) {
                val spotifyCanvasTitle = stringResource(R.string.integrate_spotify_canvas)
                row(spotifyCanvasTitle, "spotify", "canvas", divided = false) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = actions.onSpotifyCanvasAuth)
                            .padding(start = ROW_INSET, end = ROW_INSET, top = 4.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = spotifyCanvasTitle,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Chevron()
                    }
                }
                val m8tecTitle = stringResource(R.string.m8tec_canvas_server)
                row(m8tecTitle, "animated", "artwork", "m8tec", "apple", "canvas", "server") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = actions.onEditM8tecCanvas)
                            .padding(start = ROW_INSET, end = ROW_INSET, top = 4.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = m8tecTitle,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = m8tecCanvasUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Chevron()
                    }
                }
            }
            val artistSignaturesTitle = stringResource(R.string.artist_signatures)
            row(artistSignaturesTitle, "signature", "artist", "logo") {
                SettingsRow(
                    icon = SfIcons.Draw,
                    title = artistSignaturesTitle,
                    subtitle = stringResource(R.string.artist_signatures_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = signatureApiEnabled,
                            onCheckedChange = AppSettings::setSignatureApiEnabled,
                        )
                    },
                    onClick = { AppSettings.setSignatureApiEnabled(!signatureApiEnabled) },
                )
            }
            if (signatureApiEnabled) {
                val signatureUrlTitle = stringResource(R.string.artist_signatures_url)
                row(signatureUrlTitle, "signature", "api", "url", divided = false) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = actions.onEditSignatureApi)
                            .padding(start = ROW_INSET, end = ROW_INSET, top = 4.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = signatureApiUrl.ifBlank {
                                stringResource(R.string.artist_signatures_unconfigured)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Chevron()
                    }
                }
            }
            // This row replaced the old "Synced lyrics" switch, which is still
            // the setting that turns the lookup itself off. Someone who switched
            // that off before the change would be left without lyrics and no
            // row to bring them back, so the line counts as hidden while
            // either is set, and showing it turns lyrics back on too.
            val lyricsHidden = hideLyricsPreview || !syncedLyrics
            val setLyricsHidden: (Boolean) -> Unit = { hide ->
                AppSettings.setHideLyricsPreview(hide)
                if (!hide && !syncedLyrics) AppSettings.setSyncedLyrics(true)
            }
            val hideLyricsTitle = stringResource(R.string.hide_lyrics_preview)
            row(hideLyricsTitle, "lyrics", "hide", "preview", "synced", "translation", "lrclib") {
                SettingsRow(
                    icon = SfIcons.VisibilityOff,
                    title = hideLyricsTitle,
                    subtitle = stringResource(R.string.hide_lyrics_preview_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = lyricsHidden,
                            onCheckedChange = setLyricsHidden,
                        )
                    },
                    onClick = { setLyricsHidden(!lyricsHidden) },
                )
            }
            // Nothing to choose between while the feature is off, and the
            // sources are third-party services being reached on the user's
            // connection — which is the part worth being able to narrow.
            if (syncedLyrics) {
                val lyricsBlurTitle = stringResource(R.string.blur_unfocused_lyrics)
                row(lyricsBlurTitle, "lyrics", "blur") {
                    SettingsRow(
                        icon = SfIcons.BlurOn,
                        title = lyricsBlurTitle,
                        subtitle = stringResource(R.string.blur_unfocused_lyrics_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = lyricsBlur,
                                onCheckedChange = AppSettings::setLyricsBlur,
                            )
                        },
                        onClick = { AppSettings.setLyricsBlur(!lyricsBlur) },
                    )
                }
                val lyricsSourcesTitle = stringResource(R.string.lyrics_sources)
                row(lyricsSourcesTitle, "lyrics", "lrclib") {
                    SettingsRow(
                        icon = SfIcons.Language,
                        title = lyricsSourcesTitle,
                        subtitle = lyricsSources
                            .sortedBy { it.ordinal }
                            .joinToString(", ") { it.label }
                            .ifEmpty { stringResource(R.string.no_lyrics_sources_enabled) },
                        trailing = { Chevron() },
                        onClick = actions.onLyricsSources,
                    )
                }
                val translationLanguageTitle = stringResource(R.string.translation_language)
                row(translationLanguageTitle, "lyrics", "translate") {
                    SettingsRow(
                        icon = SfIcons.Translate,
                        title = translationLanguageTitle,
                        subtitle = if (translationLanguage.isBlank()) {
                            stringResource(R.string.translation_language_subtitle)
                        } else {
                            translationLanguageName(
                                translationLanguage,
                                AppCompatDelegate.getApplicationLocales().get(0) ?: Locale.getDefault(),
                            )
                        },
                        trailing = { Chevron() },
                        onClick = actions.onTranslationLanguage,
                    )
                }
            }
        }

}

@Composable
internal fun LanguageSettings(
    search: SettingsSearch,
    actions: AppearanceActions,
) {
        SearchableSettingsGroup(search, header = stringResource(R.string.language)) {
            val appLanguageTitle = stringResource(R.string.app_language)
            row(appLanguageTitle, "locale", "translate") {
                val selectedLanguage = AppCompatDelegate.getApplicationLocales().get(0)?.toLanguageTag()
                    ?: Locale.getDefault().toLanguageTag()
                SettingsRow(
                    icon = SfIcons.Language,
                    title = appLanguageTitle,
                    subtitle = stringResource(languageDisplayNameRes(selectedLanguage)),
                    onClick = actions.onAppLanguage,
                )
            }
        }

}
