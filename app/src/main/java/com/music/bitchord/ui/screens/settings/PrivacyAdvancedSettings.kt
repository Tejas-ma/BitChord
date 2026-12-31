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

internal data class PrivacyAdvancedActions(
    val onEditProxy: () -> Unit,
    val onShowPerformanceWarning: () -> Unit,
    val onChangeLockPin: () -> Unit,
    val onToggleBiometricUnlock: () -> Unit,
)

/** Keeps the stored refresh-rate preference matched to the display. */
@Composable
internal fun PerformanceRefreshRateSync() {
    val performanceRefreshRate by AppSettings.performanceRefreshRate.collectAsStateWithLifecycle()
    val currentDisplay = LocalView.current.display
    val selectedPerformanceRefreshRate = remember(currentDisplay, performanceRefreshRate) {
        currentDisplay.resolvePerformanceRefreshRate(performanceRefreshRate)
    }
    LaunchedEffect(selectedPerformanceRefreshRate, performanceRefreshRate) {
        if (selectedPerformanceRefreshRate != performanceRefreshRate) {
            AppSettings.setPerformanceRefreshRate(selectedPerformanceRefreshRate)
        }
    }
}

/** High performance mode and refresh rate. */
@Composable
internal fun PerformanceSettings(
    search: SettingsSearch,
    actions: PrivacyAdvancedActions,
) {
    val highPerformanceMode by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
    val performanceRefreshRate by AppSettings.performanceRefreshRate.collectAsStateWithLifecycle()
    val currentDisplay = LocalView.current.display
    val supportedRefreshRates = remember(currentDisplay) {
        currentDisplay.supportedPerformanceRefreshRates()
    }
    val selectedPerformanceRefreshRate = remember(currentDisplay, performanceRefreshRate) {
        currentDisplay.resolvePerformanceRefreshRate(performanceRefreshRate)
    }

    SearchableSettingsGroup(search, header = stringResource(R.string.performance)) {
        val highPerformanceModeTitle = stringResource(R.string.high_performance_mode)
        row(highPerformanceModeTitle, "frame rate", "refresh rate", "hz", "battery", "smooth") {
            SettingsRow(
                icon = SfIcons.Performance,
                title = highPerformanceModeTitle,
                subtitle = if (highPerformanceMode) {
                    stringResource(R.string.high_performance_active, selectedPerformanceRefreshRate)
                } else {
                    stringResource(R.string.high_performance_subtitle)
                },
                trailing = {
                    IosSwitch(
                        checked = highPerformanceMode,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                actions.onShowPerformanceWarning()
                            } else {
                                AppSettings.setHighPerformanceMode(false)
                            }
                        },
                    )
                },
                onClick = {
                    if (highPerformanceMode) {
                        AppSettings.setHighPerformanceMode(false)
                    } else {
                        actions.onShowPerformanceWarning()
                    }
                },
            )
        }
        if (highPerformanceMode) {
            val refreshRateTitle = stringResource(R.string.refresh_rate)
            row(refreshRateTitle, "hz", "frame rate") {
                SettingsRow(
                    icon = SfIcons.FrameRate,
                    title = refreshRateTitle,
                )
                SegmentedControl(
                    options = supportedRefreshRates.map { "$it Hz" },
                    selectedIndex = supportedRefreshRates.indexOf(selectedPerformanceRefreshRate),
                    onSelect = { index ->
                        AppSettings.setPerformanceRefreshRate(supportedRefreshRates[index])
                    },
                    modifier = Modifier.padding(
                        start = TEXT_INSET,
                        end = ROW_INSET,
                        bottom = 14.dp,
                    ),
                )
            }
        }
    }
}

/** App-wide proxy. */
@Composable
internal fun NetworkSettings(
    search: SettingsSearch,
    actions: PrivacyAdvancedActions,
) {
    val proxyEnabled by AppSettings.proxyEnabled.collectAsStateWithLifecycle()
    val proxyProtocol by AppSettings.proxyProtocol.collectAsStateWithLifecycle()
    val proxyHost by AppSettings.proxyHost.collectAsStateWithLifecycle()
    val proxyPort by AppSettings.proxyPort.collectAsStateWithLifecycle()
    val context = LocalContext.current

    SearchableSettingsGroup(search, header = stringResource(R.string.network)) {
        val proxyTitle = stringResource(R.string.proxy)
        row(proxyTitle, "proxy", "http", "https", "socks5", "network", "connection") {
            SettingsRow(
                icon = SfIcons.Dns,
                title = proxyTitle,
                subtitle = when {
                    !proxyEnabled -> stringResource(R.string.proxy_off)
                    proxyHost.isBlank() || proxyPort == 0 -> stringResource(R.string.proxy_not_configured)
                    else -> {
                        val host = if (proxyHost.contains(':')) "[$proxyHost]" else proxyHost
                        "${proxyProtocol.name} · $host:$proxyPort"
                    }
                },
                value = stringResource(if (proxyEnabled) R.string.proxy_on else R.string.off),
                onClick = actions.onEditProxy,
            )
        }
        val logTitle = stringResource(R.string.export_wallpaper_log)
        row(logTitle, "wallpaper", "log", "live", "export") {
            SettingsRow(
                icon = SfIcons.Dns,
                title = logTitle,
                subtitle = stringResource(R.string.export_wallpaper_log_subtitle),
                onClick = {
                    val log = com.music.bitchord.playback.WallpaperLog.text()
                        .ifBlank { "No wallpaper events yet." }
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "BitChord wallpaper log")
                        putExtra(Intent.EXTRA_TEXT, log)
                    }
                    context.startActivity(Intent.createChooser(send, logTitle))
                },
            )
        }
    }
}

/** Security and privacy: biometrics, PIN and lock timer. */
@Composable
internal fun SecurityPrivacySettings(
    search: SettingsSearch,
    actions: PrivacyAdvancedActions,
) {
    val context = LocalContext.current

    SearchableSettingsGroup(
        search,
        header = stringResource(R.string.security_privacy),
    ) {
        // The biometric switch is read from the same registry the menus
        // write to, and its row states plainly why it is unavailable
        // rather than moving a switch that cannot do anything.
        val pinRecord by CollectionLocks.pin.collectAsStateWithLifecycle()
        val biometricEnabled by CollectionLocks.biometricEnabled.collectAsStateWithLifecycle()
        val biometricHardware = remember(context) { BiometricGate.isAvailable(context) }
        val biometricTitle = stringResource(R.string.enable_biometric_unlock)
        row(biometricTitle, "biometric", "fingerprint", "face", "security", "privacy") {
            SettingsRow(
                icon = SfIcons.Lock,
                title = biometricTitle,
                subtitle = when {
                    !biometricHardware -> stringResource(R.string.security_biometric_unavailable)
                    pinRecord == null -> stringResource(R.string.security_biometric_needs_pin)
                    else -> stringResource(R.string.security_biometric_subtitle)
                },
                trailing = {
                    IosSwitch(
                        checked = biometricEnabled && biometricHardware && pinRecord != null,
                        onCheckedChange = {
                            if (biometricHardware && pinRecord != null) actions.onToggleBiometricUnlock()
                        },
                    )
                },
                onClick = {
                    if (biometricHardware && pinRecord != null) actions.onToggleBiometricUnlock()
                },
            )
        }
        RowDivider()
        val changePinTitle = stringResource(R.string.change_pin)
        row(changePinTitle, "pin", "security", "privacy") {
            SettingsRow(
                icon = SfIcons.Lock,
                title = changePinTitle,
                subtitle = if (pinRecord == null) {
                    stringResource(R.string.no_pin_set)
                } else {
                    stringResource(R.string.change_pin_subtitle)
                },
                onClick = actions.onChangeLockPin,
            )
        }
        // How long an unlock lasts. A dropdown rather than a page of its
        // own: four presets are one glance, and the row already names the
        // choice it is on.
        RowDivider()
        val lockTimeout by CollectionLocks.lockTimeout.collectAsStateWithLifecycle()
        val lockTimerTitle = stringResource(R.string.locked_timer)
        var timerMenuOpen by remember { mutableStateOf(false) }
        // The menu is anchored to a zero-width node pinned to the row's
        // trailing edge, then pulled back by its own width, so its trailing
        // edge lines up with the value and chevron the row already shows.
        // Without this the popup is anchored to the row's leading edge and
        // opens at the far left of the sheet, away from the control it
        // belongs to. In an RTL layout the trailing edge is the left one,
        // so the shift flips with the layout direction; Material clamps the
        // result into the window, so the menu cannot leave the screen and
        // keeps its surface, its items and the check on the chosen preset.
        var timerMenuWidth by remember { mutableStateOf(0) }
        val timerDirection = LocalLayoutDirection.current
        val timerShift = with(LocalDensity.current) {
            val shift = if (timerDirection == LayoutDirection.Rtl) timerMenuWidth else -timerMenuWidth
            DpOffset(x = shift.toDp(), y = 0.dp)
        }
        row(lockTimerTitle, "timer", "relock", "auto", "security", "privacy") {
            Box(Modifier.fillMaxWidth()) {
                SettingsRow(
                    icon = SfIcons.Clock,
                    title = lockTimerTitle,
                    subtitle = stringResource(R.string.locked_timer_subtitle),
                    value = lockTimeout.label(),
                    onClick = { timerMenuOpen = true },
                )
                Box(Modifier.align(Alignment.TopEnd)) {
                    DropdownMenu(
                        expanded = timerMenuOpen,
                        onDismissRequest = { timerMenuOpen = false },
                        offset = timerShift,
                        modifier = Modifier.onSizeChanged { timerMenuWidth = it.width },
                    ) {
                        LockTimeout.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label()) },
                                trailingIcon = if (option == lockTimeout) {
                                    { Icon(SfIcons.Check, contentDescription = null) }
                                } else {
                                    null
                                },
                                onClick = {
                                    CollectionLocks.setLockTimeout(option)
                                    timerMenuOpen = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The Locked Timer's presets, as its row and its dropdown read them. */
@Composable
private fun LockTimeout.label(): String = stringResource(
    when (this) {
        LockTimeout.IMMEDIATE -> R.string.locked_timer_immediately
        LockTimeout.FIVE_SECONDS -> R.string.locked_timer_5s
        LockTimeout.TEN_SECONDS -> R.string.locked_timer_10s
        LockTimeout.THIRTY_SECONDS -> R.string.locked_timer_30s
    },
)
