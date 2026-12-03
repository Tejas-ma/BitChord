package com.music.bitchord.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.icons.BitChordIcons

/**
 * The wide desktop's player, docked along the bottom of the window.
 *
 * Track and artist on the left, transport and the seek line in the middle,
 * and the things that open beside the page — lyrics, queue, recognition,
 * output and volume — on the right. It is glass on the window's own chrome
 * material, so it reads as part of the shell rather than as a floating sheet.
 *
 * Every callback is the same one the top bar used, so Automix's progress
 * pulse, party control locking and the music-video / artwork player all keep
 * working through the same hooks.
 */
@Composable
internal fun DesktopDockedPlayerBar(
    song: Song?,
    isPlaying: Boolean,
    isLoading: Boolean,
    previousEnabled: Boolean,
    progress: Float,
    positionMs: Long,
    durationMs: Long,
    volume: Float,
    shuffle: Boolean,
    repeatMode: DesktopRepeatMode,
    sidePanel: DesktopSidePanel?,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onShuffleChange: (Boolean) -> Unit,
    onRepeatModeChange: (DesktopRepeatMode) -> Unit,
    onOpenNowPlaying: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onOpenAudioOutput: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    onIdentifySong: () -> Unit,
) {
    val palette = DesktopThemeEngine.theme.palette
    val shape = RoundedCornerShape(22.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
    Column(
        Modifier
            .widthIn(max = 1240.dp)
            .fillMaxWidth()
            .clip(shape)
            // The look's player-bar tint under the frosted edge. A floating
            // pill rather than a full-width strip, so the page keeps its
            // margins and the bar reads as one detached object.
            .background(palette.playerBarBackground.copy(alpha = 0.62f))
            .desktopBarGlass(shape)
            .padding(horizontal = 18.dp, vertical = if (DesktopThemeEngine.theme.compactDensity) 7.dp else 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Left: what is playing, opening the full player.
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = song != null, onClick = onOpenNowPlaying)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(46.dp).clip(RoundedCornerShape(6.dp)),
                ) {
                    if (song != null) {
                        DesktopArtwork(
                            song.thumbnailUrl,
                            Modifier.fillMaxHeight().fillMaxWidth(),
                            px = ROW_ART_PX,
                        )
                    } else {
                        Box(Modifier.fillMaxWidth().fillMaxHeight().background(DesktopSurface))
                        Icon(
                            BitChordIcons.MusicNote,
                            null,
                            tint = DesktopSecondary.copy(alpha = 0.6f),
                            modifier = Modifier.align(Alignment.Center).size(19.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.widthIn(max = 260.dp)) {
                    Text(
                        song?.title ?: "Nothing playing",
                        color = if (song == null) DesktopSecondary else DesktopThemeEngine.theme.palette.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (song != null) {
                        Text(
                            song.artist,
                            color = DesktopSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // Centre: transport over the seek line.
            Column(
                Modifier.weight(1.35f).padding(horizontal = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    DesktopToolbarButton(
                        onClick = { onShuffleChange(!shuffle) },
                        enabled = song != null,
                        size = 30.dp,
                    ) {
                        Icon(
                            BitChordIcons.Shuffle,
                            DesktopStrings["shuffle", "Shuffle"],
                            tint = if (shuffle) DesktopAccent else DesktopSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    DesktopToolbarButton(onClick = onPrevious, enabled = previousEnabled, size = 30.dp) {
                        Icon(
                            Icons.Rounded.FastRewind,
                            DesktopStrings["widget_previous", "Previous"],
                            tint = if (previousEnabled) DesktopThemeEngine.theme.palette.onSurface else DesktopSecondary.copy(alpha = 0.4f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DesktopToolbarButton(onClick = onPlayPause, enabled = song != null, size = 34.dp) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = DesktopThemeEngine.theme.palette.onSurface,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                if (isPlaying) "Pause" else "Play",
                                tint = DesktopThemeEngine.theme.palette.onSurface,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    DesktopToolbarButton(onClick = onNext, enabled = song != null, size = 30.dp) {
                        Icon(
                            Icons.Rounded.FastForward,
                            DesktopStrings["widget_next", "Next"],
                            tint = if (song != null) DesktopThemeEngine.theme.palette.onSurface else DesktopSecondary.copy(alpha = 0.4f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DesktopToolbarButton(onClick = { onRepeatModeChange(repeatMode.next()) }, size = 30.dp) {
                        if (repeatMode == DesktopRepeatMode.ONE) {
                            Text(
                                "1",
                                color = DesktopAccent,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        } else {
                            Icon(
                                BitChordIcons.Repeat,
                                "Repeat ${repeatMode.label()}",
                                tint = if (repeatMode != DesktopRepeatMode.OFF) DesktopAccent else DesktopSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        formatDockedTime(positionMs),
                        color = DesktopSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.width(38.dp),
                    )
                    DesktopBareSlider(
                        value = progress.coerceIn(0f, 1f),
                        onValueChange = onSeekFraction,
                        modifier = Modifier.weight(1f).height(20.dp),
                    )
                    Text(
                        formatDockedTime(durationMs),
                        color = DesktopSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.width(38.dp),
                    )
                }
            }

            // Right: the panels and the output, then volume.
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopToolbarButton(onClick = onOpenLyrics, size = 30.dp) {
                    Icon(
                        BitChordIcons.LyricsQuote,
                        DesktopStrings["lyrics", "Lyrics"],
                        tint = if (sidePanel == DesktopSidePanel.LYRICS) DesktopThemeEngine.theme.palette.onSurface else DesktopSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DesktopToolbarButton(onClick = onOpenQueue, size = 30.dp) {
                    Icon(
                        BitChordIcons.Queue,
                        DesktopStrings["queue", "Queue"],
                        tint = if (sidePanel == DesktopSidePanel.QUEUE) DesktopThemeEngine.theme.palette.onSurface else DesktopSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DesktopToolbarButton(onClick = onIdentifySong, size = 30.dp) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        DesktopStrings["identify_song", "Identify song"],
                        tint = DesktopSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DesktopToolbarButton(onClick = onOpenAudioOutput, size = 30.dp) {
                    Icon(
                        Icons.Rounded.Headphones,
                        DesktopStrings["audio_output", "Audio output"],
                        tint = DesktopSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.Rounded.VolumeUp,
                    DesktopStrings["d_volume", "Volume"],
                    tint = DesktopSecondary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                DesktopThinSlider(
                    value = volume,
                    onValueChange = onVolumeChange,
                    idleHeight = 4.dp,
                    activeHeight = 8.dp,
                    modifier = Modifier.width(88.dp),
                )
            }
        }
    }
    }
}

private fun formatDockedTime(ms: Long): String {
    val totalSeconds = (ms / 1_000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}
