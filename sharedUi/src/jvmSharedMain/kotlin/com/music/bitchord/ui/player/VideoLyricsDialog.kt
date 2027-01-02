package com.music.bitchord.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.cancel
import com.music.bitchord.sharedui.resources.close_lyrics
import com.music.bitchord.sharedui.resources.decrease_lyrics_offset
import com.music.bitchord.sharedui.resources.increase_lyrics_offset
import com.music.bitchord.sharedui.resources.lyrics_offset
import com.music.bitchord.sharedui.resources.lyrics_offset_reset
import com.music.bitchord.sharedui.resources.open_lyrics
import com.music.bitchord.sharedui.resources.video_lyrics_animation
import com.music.bitchord.sharedui.resources.video_lyrics_animation_fluid_glow
import com.music.bitchord.sharedui.resources.video_lyrics_animation_kinetic_slam
import com.music.bitchord.sharedui.resources.video_lyrics_animation_minimal_fade
import com.music.bitchord.sharedui.resources.video_lyrics_animation_neon_pulse
import com.music.bitchord.sharedui.resources.video_lyrics_animation_typewriter
import com.music.bitchord.sharedui.resources.video_lyrics_colour
import com.music.bitchord.sharedui.resources.video_lyrics_font
import com.music.bitchord.sharedui.resources.video_lyrics_font_system
import com.music.bitchord.sharedui.resources.video_lyrics_layout
import com.music.bitchord.sharedui.resources.video_lyrics_layout_bottom_left
import com.music.bitchord.sharedui.resources.video_lyrics_layout_centre
import com.music.bitchord.sharedui.resources.video_lyrics_layout_classic
import com.music.bitchord.sharedui.resources.video_lyrics_layout_dynamic
import com.music.bitchord.sharedui.resources.video_lyrics_layout_dynamic_hint
import com.music.bitchord.sharedui.resources.video_lyrics_import_font
import com.music.bitchord.sharedui.resources.video_lyrics_reset_default
import com.music.bitchord.sharedui.resources.video_lyrics_size
import com.music.bitchord.sharedui.resources.video_lyrics_song_options
import com.music.bitchord.sharedui.resources.video_lyrics_sync
import com.music.bitchord.sharedui.resources.video_lyrics_tap_first_line
import com.music.bitchord.sharedui.resources.video_lyrics_text
import com.music.bitchord.sharedui.resources.video_lyrics_transparency
import com.music.bitchord.sharedui.resources.video_lyrics_weight
import com.music.bitchord.sharedui.resources.video_lyrics_weight_bold
import com.music.bitchord.sharedui.resources.video_lyrics_weight_extrabold
import com.music.bitchord.sharedui.resources.video_lyrics_weight_medium
import com.music.bitchord.sharedui.resources.video_lyrics_weight_normal
import com.music.bitchord.sharedui.resources.video_lyrics_weight_semibold
import org.jetbrains.compose.resources.stringResource
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sin

/** The text animations offered by the fullscreen music-video lyrics dialog. */
enum class VideoLyricAnimation {
    MinimalFade,
    FluidGlow,
    KineticSlam,
    Typewriter,
    NeonPulse,
}

/** The fonts the video lyrics can use: the bundled ones plus user imports. */
object VideoLyricFonts {
    const val SYSTEM = "system"
    const val SF_PRO = "sf_pro"
    const val VAZIRMATN = "vazirmatn"
    const val IMPORTED_PREFIX = "imported:"

    fun importedId(path: String): String = IMPORTED_PREFIX + path
}

/** An imported .ttf or .otf file the video lyrics can use. */
data class LyricsFontOption(
    val id: String,
    val name: String,
    val path: String,
)

/**
 * Saved look of the fullscreen music-video lyrics. The offset is stored per
 * song and video; these values are shared by every song.
 */
data class VideoLyricStyle(
    val fontSizeScale: Float = 1f,
    val fontId: String = VideoLyricFonts.SYSTEM,
    val fontWeight: Int = 700,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val textAlpha: Float = 1f,
    val animation: VideoLyricAnimation = VideoLyricAnimation.MinimalFade,
    val layout: VideoLyricLayout = VideoLyricLayout.Classic,
) {
    fun normalized(): VideoLyricStyle = copy(
        fontSizeScale = fontSizeScale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE),
        fontWeight = fontWeight.coerceIn(100, 900),
        textAlpha = textAlpha.coerceIn(MIN_TEXT_ALPHA, 1f),
    )
}

internal const val MIN_FONT_SCALE = 0.6f
internal const val MAX_FONT_SCALE = 1.8f
internal const val MIN_TEXT_ALPHA = 0.25f
internal const val VIDEO_LYRIC_STEP_MS = 100
internal const val VIDEO_LYRIC_MIN_OFFSET_MS = MIN_LYRICS_OFFSET_MS
internal const val VIDEO_LYRIC_MAX_OFFSET_MS = MAX_LYRICS_OFFSET_MS
private const val NEON_PULSE_PERIOD_MS = 1_200f
private const val KINETIC_SLAM_MS = 320f
private const val TYPEWRITER_MS = 900f

internal fun defaultVideoLyricStyle(): VideoLyricStyle = VideoLyricStyle()

/** Reduce animation forces Minimal Fade, with no motion. */
internal fun effectiveVideoLyricAnimation(
    animation: VideoLyricAnimation,
    reduceAnimation: Boolean,
): VideoLyricAnimation = if (reduceAnimation) VideoLyricAnimation.MinimalFade else animation

internal fun clampVideoLyricOffset(value: Int): Int =
    value.coerceIn(VIDEO_LYRIC_MIN_OFFSET_MS, VIDEO_LYRIC_MAX_OFFSET_MS)

/** Moves the offset by whole 100 ms steps, clamped to the slider's range. */
internal fun stepVideoLyricOffsetMs(currentMs: Int, steps: Int): Int =
    clampVideoLyricOffset(currentMs + steps * VIDEO_LYRIC_STEP_MS)

/**
 * The offset that puts [lineTimeMs] on screen at [currentLyricPositionMs].
 *
 * [currentLyricPositionMs] already includes [currentOffsetMs]; adding the gap
 * between that reading and the target line leaves the line aligned after the
 * offset is applied: lyric position = raw position - offset.
 */
internal fun tapVideoLyricOffsetMs(
    lineTimeMs: Long,
    currentLyricPositionMs: Long,
    currentOffsetMs: Int,
): Int = clampVideoLyricOffset((currentOffsetMs + (lineTimeMs - currentLyricPositionMs)).toInt())

internal fun videoLyricOffsetToFraction(offsetMs: Int): Float =
    (clampVideoLyricOffset(offsetMs) - VIDEO_LYRIC_MIN_OFFSET_MS).toFloat() /
        (VIDEO_LYRIC_MAX_OFFSET_MS - VIDEO_LYRIC_MIN_OFFSET_MS)

internal fun videoLyricOffsetFromFraction(fraction: Float): Int {
    val raw = VIDEO_LYRIC_MIN_OFFSET_MS +
        fraction.coerceIn(0f, 1f) * (VIDEO_LYRIC_MAX_OFFSET_MS - VIDEO_LYRIC_MIN_OFFSET_MS)
    return clampVideoLyricOffset((raw / VIDEO_LYRIC_STEP_MS).roundToInt() * VIDEO_LYRIC_STEP_MS)
}

/** A slow time-based pulse for Neon Pulse; no beat detection is involved. */
internal fun neonPulseAlpha(elapsedMs: Long, reduceAnimation: Boolean): Float {
    if (reduceAnimation) return 1f
    val phase = (elapsedMs.toFloat() % NEON_PULSE_PERIOD_MS) / NEON_PULSE_PERIOD_MS
    return 0.72f + 0.28f * (0.5f + 0.5f * sin(phase * 2f * kotlin.math.PI.toFloat()))
}

/** 0..1 entrance progress for Kinetic Slam, measured from the line's start. */
internal fun kineticSlamProgress(elapsedMs: Long, reduceAnimation: Boolean): Float {
    if (reduceAnimation) return 1f
    val t = (elapsedMs.coerceAtLeast(0L) / KINETIC_SLAM_MS).coerceIn(0f, 1f)
    return 1f - (1f - t) * (1f - t) * (1f - t)
}

/** 0..1 reveal fraction for Typewriter over a line's own duration. */
internal fun typewriterRevealFraction(elapsedMs: Long, lineDurationMs: Long, reduceAnimation: Boolean): Float {
    if (reduceAnimation) return 1f
    val span = minOf(TYPEWRITER_MS.toLong(), lineDurationMs.coerceAtLeast(200L))
    return (elapsedMs.coerceAtLeast(0L) / span.toFloat()).coerceIn(0f, 1f)
}

internal fun videoLyricColor(style: VideoLyricStyle): Color =
    Color(style.colorArgb.toLong() and 0xFFFFFFFFL).copy(alpha = style.textAlpha.coerceIn(MIN_TEXT_ALPHA, 1f))

internal fun videoLyricFontWeight(style: VideoLyricStyle): FontWeight = FontWeight(style.fontWeight.coerceIn(100, 900))

internal fun formatVideoLyricOffset(offsetMs: Int): String = String.format(
    Locale.getDefault(),
    "%+.2f s",
    offsetMs / 1_000f,
)

private val lyricColorChoices = listOf(
    0xFFFFFFFF.toInt(),
    0xFFFFE45C.toInt(),
    0xFF6FE7FF.toInt(),
    0xFFFF8ADF.toInt(),
    0xFF8CFF9A.toInt(),
    0xFFFFB45C.toInt(),
    0xFFFF6B6B.toInt(),
    0xFFC7A6FF.toInt(),
)

/**
 * The fullscreen music video's Lyrics dialog. It floats over the still-playing
 * video, so every change previews at once. It scrolls inside the window, so it
 * fits in portrait and landscape. "Song options" hands back to the player's
 * old menu, so no action is lost when the 3-dots button becomes Lyrics.
 */
@Composable
internal fun VideoLyricsDialog(
    songId: String,
    firstLineTimeMs: Long?,
    currentLyricPositionMs: () -> Long,
    onOpenSongOptions: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val style by PlayerSettings.videoLyricStyle.collectAsStateWithLifecycle()
    val offsets by PlayerSettings.videoLyricOffsets.collectAsStateWithLifecycle()
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val importedFonts by PlayerSettings.importedLyricsFonts.collectAsStateWithLifecycle()
    val offsetMs = offsets[songId] ?: 0
    val haptics = rememberHaptics()
    val fontPicker = PlayerSettings.rememberLyricsFontImport { font ->
        haptics.play(Haptic.Select)
        PlayerSettings.setVideoLyricStyle(style.copy(fontId = font.id))
    }
    val animation = effectiveVideoLyricAnimation(style.animation, reduceAnimation)
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
            val landscape = maxWidth > maxHeight
            val maxCardHeight = (if (landscape) maxHeight * 0.8f else maxHeight - 8.dp).coerceAtLeast(120.dp)
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .heightIn(max = maxCardHeight)
                    .clip(shape)
                    .background(scheme.surface.copy(alpha = 0.96f))
                    .border(1.dp, scheme.outlineVariant.copy(alpha = 0.5f), shape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.open_lyrics),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = scheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(Res.string.close_lyrics),
                            tint = scheme.onSurfaceVariant,
                        )
                    }
                }

                DialogSectionTitle(stringResource(Res.string.video_lyrics_sync))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(scheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = formatVideoLyricOffset(offsetMs),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.onSurface,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SmallStepButton(
                            label = "−",
                            description = stringResource(Res.string.decrease_lyrics_offset),
                            enabled = offsetMs > VIDEO_LYRIC_MIN_OFFSET_MS,
                        ) {
                            haptics.play(Haptic.Select)
                            PlayerSettings.setVideoLyricOffsetMs(songId, stepVideoLyricOffsetMs(offsetMs, -1))
                        }
                        ThinSlider(
                            value = videoLyricOffsetToFraction(offsetMs),
                            onValueChange = {
                                PlayerSettings.setVideoLyricOffsetMs(songId, videoLyricOffsetFromFraction(it))
                            },
                            idleHeight = 6.dp,
                            activeHeight = 10.dp,
                            activeColor = scheme.primary,
                            inactiveColor = scheme.onSurface.copy(alpha = 0.22f),
                            modifier = Modifier.weight(1f),
                        )
                        SmallStepButton(
                            label = "+",
                            description = stringResource(Res.string.increase_lyrics_offset),
                            enabled = offsetMs < VIDEO_LYRIC_MAX_OFFSET_MS,
                        ) {
                            haptics.play(Haptic.Select)
                            PlayerSettings.setVideoLyricOffsetMs(songId, stepVideoLyricOffsetMs(offsetMs, 1))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                haptics.play(Haptic.Tap)
                                PlayerSettings.setVideoLyricOffsetMs(songId, 0)
                            },
                            enabled = offsetMs != 0,
                        ) {
                            Text(stringResource(Res.string.lyrics_offset_reset))
                        }
                        if (firstLineTimeMs != null) {
                            TextButton(
                                onClick = {
                                    haptics.play(Haptic.Tap)
                                    val next = tapVideoLyricOffsetMs(
                                        lineTimeMs = firstLineTimeMs,
                                        currentLyricPositionMs = currentLyricPositionMs(),
                                        currentOffsetMs = offsetMs,
                                    )
                                    PlayerSettings.setVideoLyricOffsetMs(songId, next)
                                },
                            ) {
                                Text(
                                    text = stringResource(Res.string.video_lyrics_tap_first_line),
                                    textAlign = TextAlign.End,
                                )
                            }
                        }
                    }
                }

                DialogSectionTitle(stringResource(Res.string.video_lyrics_text))
                SettingRow(
                    label = stringResource(Res.string.video_lyrics_size),
                    value = "${(style.fontSizeScale * 100).roundToInt()}%",
                ) {
                    ThinSlider(
                        value = (style.fontSizeScale - MIN_FONT_SCALE) / (MAX_FONT_SCALE - MIN_FONT_SCALE),
                        onValueChange = { fraction ->
                            val scale = MIN_FONT_SCALE + fraction.coerceIn(0f, 1f) * (MAX_FONT_SCALE - MIN_FONT_SCALE)
                            PlayerSettings.setVideoLyricStyle(style.copy(fontSizeScale = scale).normalized())
                        },
                        idleHeight = 6.dp,
                        activeHeight = 10.dp,
                        activeColor = scheme.primary,
                        inactiveColor = scheme.onSurface.copy(alpha = 0.22f),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                SettingLabel(stringResource(Res.string.video_lyrics_font))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val fonts = listOf(
                        VideoLyricFonts.SYSTEM to stringResource(Res.string.video_lyrics_font_system),
                        VideoLyricFonts.SF_PRO to "SF Pro",
                        VideoLyricFonts.VAZIRMATN to "Vazirmatn",
                    ) + importedFonts.map { it.id to it.name }
                    fonts.forEach { (id, label) ->
                        ChoiceChip(
                            label = label,
                            selected = style.fontId == id,
                            onClick = {
                                haptics.play(Haptic.Select)
                                PlayerSettings.setVideoLyricStyle(style.copy(fontId = id))
                            },
                        )
                    }
                    ChoiceChip(
                        label = stringResource(Res.string.video_lyrics_import_font),
                        selected = false,
                        onClick = { fontPicker() },
                    )
                }

                SettingLabel(stringResource(Res.string.video_lyrics_weight))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val weights = listOf(
                        400 to stringResource(Res.string.video_lyrics_weight_normal),
                        500 to stringResource(Res.string.video_lyrics_weight_medium),
                        600 to stringResource(Res.string.video_lyrics_weight_semibold),
                        700 to stringResource(Res.string.video_lyrics_weight_bold),
                        800 to stringResource(Res.string.video_lyrics_weight_extrabold),
                    )
                    weights.forEach { (weight, label) ->
                        ChoiceChip(
                            label = label,
                            selected = style.fontWeight.coerceIn(100, 900) == weight,
                            onClick = {
                                haptics.play(Haptic.Select)
                                PlayerSettings.setVideoLyricStyle(style.copy(fontWeight = weight).normalized())
                            },
                        )
                    }
                }

                SettingLabel(stringResource(Res.string.video_lyrics_colour))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    lyricColorChoices.forEach { argb ->
                        val selected = style.colorArgb == argb
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(argb.toLong() and 0xFFFFFFFFL))
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) scheme.primary else scheme.outlineVariant,
                                    shape = CircleShape,
                                )
                                .clickable {
                                    haptics.play(Haptic.Select)
                                    PlayerSettings.setVideoLyricStyle(style.copy(colorArgb = argb))
                                },
                        )
                    }
                }

                SettingRow(
                    label = stringResource(Res.string.video_lyrics_transparency),
                    value = "${(style.textAlpha.coerceIn(MIN_TEXT_ALPHA, 1f) * 100).roundToInt()}%",
                ) {
                    ThinSlider(
                        value = (style.textAlpha.coerceIn(MIN_TEXT_ALPHA, 1f) - MIN_TEXT_ALPHA) / (1f - MIN_TEXT_ALPHA),
                        onValueChange = { fraction ->
                            val alpha = MIN_TEXT_ALPHA + fraction.coerceIn(0f, 1f) * (1f - MIN_TEXT_ALPHA)
                            PlayerSettings.setVideoLyricStyle(style.copy(textAlpha = alpha).normalized())
                        },
                        idleHeight = 6.dp,
                        activeHeight = 10.dp,
                        activeColor = scheme.primary,
                        inactiveColor = scheme.onSurface.copy(alpha = 0.22f),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                SettingLabel(stringResource(Res.string.video_lyrics_layout))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VideoLyricLayout.entries.forEach { option ->
                        val label = when (option) {
                            VideoLyricLayout.Classic -> stringResource(Res.string.video_lyrics_layout_classic)
                            VideoLyricLayout.Dynamic -> stringResource(Res.string.video_lyrics_layout_dynamic)
                            VideoLyricLayout.Center -> stringResource(Res.string.video_lyrics_layout_centre)
                            VideoLyricLayout.BottomLeft -> stringResource(Res.string.video_lyrics_layout_bottom_left)
                        }
                        ChoiceChip(
                            label = label,
                            selected = style.layout == option,
                            onClick = {
                                haptics.play(Haptic.Select)
                                PlayerSettings.setVideoLyricStyle(style.copy(layout = option).normalized())
                            },
                        )
                    }
                }
                if (style.layout == VideoLyricLayout.Dynamic) {
                    SettingLabel(stringResource(Res.string.video_lyrics_layout_dynamic_hint))
                }

                SettingLabel(stringResource(Res.string.video_lyrics_animation))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VideoLyricAnimation.entries.forEach { option ->
                        val label = when (option) {
                            VideoLyricAnimation.MinimalFade -> stringResource(Res.string.video_lyrics_animation_minimal_fade)
                            VideoLyricAnimation.FluidGlow -> stringResource(Res.string.video_lyrics_animation_fluid_glow)
                            VideoLyricAnimation.KineticSlam -> stringResource(Res.string.video_lyrics_animation_kinetic_slam)
                            VideoLyricAnimation.Typewriter -> stringResource(Res.string.video_lyrics_animation_typewriter)
                            VideoLyricAnimation.NeonPulse -> stringResource(Res.string.video_lyrics_animation_neon_pulse)
                        }
                        ChoiceChip(
                            label = label,
                            selected = animation == option,
                            enabled = !reduceAnimation || option == VideoLyricAnimation.MinimalFade,
                            onClick = {
                                haptics.play(Haptic.Select)
                                PlayerSettings.setVideoLyricStyle(style.copy(animation = option))
                            },
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))
                if (onOpenSongOptions != null) {
                    DialogActionRow(
                        label = stringResource(Res.string.video_lyrics_song_options),
                        onClick = {
                            haptics.play(Haptic.Select)
                            onDismiss()
                            onOpenSongOptions()
                        },
                    )
                }
                DialogActionRow(
                    label = stringResource(Res.string.video_lyrics_reset_default),
                    onClick = {
                        haptics.play(Haptic.Tap)
                        PlayerSettings.setVideoLyricStyle(defaultVideoLyricStyle())
                        PlayerSettings.setVideoLyricOffsetMs(songId, 0)
                    },
                )
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        }
    }
}

@Composable
private fun DialogSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 2.dp),
    )
}

@Composable
private fun SettingLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SettingRow(label: String, value: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        content()
    }
}

@Composable
private fun SmallStepButton(
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
        )
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val alpha = if (enabled) 1f else 0.4f
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) scheme.primary.copy(alpha = 0.22f * alpha)
                else scheme.surfaceVariant.copy(alpha = 0.55f * alpha),
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) scheme.primary.copy(alpha = alpha) else scheme.outlineVariant.copy(alpha = alpha),
                shape = RoundedCornerShape(50),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) scheme.primary.copy(alpha = alpha) else scheme.onSurface.copy(alpha = 0.85f * alpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DialogActionRow(label: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceVariant.copy(alpha = 0.4f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}
