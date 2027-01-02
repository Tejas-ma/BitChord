package com.music.bitchord.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.music.bitchord.sharedui.resources.more
import com.music.bitchord.sharedui.resources.open_lyrics
import com.music.bitchord.sharedui.resources.retry
import com.music.bitchord.sharedui.resources.video_unavailable
import androidx.compose.material3.MaterialTheme
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.video_fill
import com.music.bitchord.sharedui.resources.video_fit
import com.music.bitchord.sharedui.resources.video_quality
import com.music.bitchord.sharedui.resources.video_quality_auto
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import dev.chrisbanes.haze.HazeState
import org.jetbrains.compose.resources.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.theme.HideSystemBars
import kotlinx.coroutines.delay

/** How long the controls stay over a playing video untouched. */
private const val VIDEO_CONTROLS_IDLE_MS = 3_500L

/** The picture's rectangle inside the player, in pixels. */
internal data class VideoContentRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** Where the current lyric line sits and how much room it has. */
internal data class VideoLyricPlacement(
    val centerX: Float,
    val bottom: Float,
    val maxWidth: Float,
    val maxHeight: Float,
    val inBlackBar: Boolean,
    val video: VideoContentRect,
)

/** One text measurement at a given font size. */
internal data class LyricTextMeasure(
    val widthPx: Float,
    val heightPx: Float,
    val lineCount: Int,
)

/** The largest font size that fits the lyric area. */
internal data class LyricFit(
    val fontSizeSp: Float,
    val widthPx: Float,
    val heightPx: Float,
    val lines: Int,
    val fitsTwoLines: Boolean,
)

/**
 * The video's visible rectangle. Fit keeps the true aspect ratio and centres
 * the picture. Fill covers the whole player and crops evenly from the centre.
 */
internal fun videoContentRect(
    containerWidth: Float,
    containerHeight: Float,
    videoAspect: Float,
    fill: Boolean,
): VideoContentRect {
    val width = containerWidth.coerceAtLeast(1f)
    val height = containerHeight.coerceAtLeast(1f)
    val aspect = if (videoAspect.isFinite() && videoAspect > 0.05f) videoAspect else 16f / 9f
    if (fill) return VideoContentRect(0f, 0f, width, height)
    val containerAspect = width / height
    return if (containerAspect > aspect) {
        val pictureWidth = height * aspect
        val left = (width - pictureWidth) / 2f
        VideoContentRect(left, 0f, left + pictureWidth, height)
    } else {
        val pictureHeight = width / aspect
        val top = (height - pictureHeight) / 2f
        VideoContentRect(0f, top, width, top + pictureHeight)
    }
}

/** About 5% of the shorter side, clamped to 18-40sp. */
internal fun videoLyricFontSizeSp(shorterSideDp: Float): Float =
    (shorterSideDp * 0.05f).coerceIn(18f, 40f)

/**
 * Places the lyric line bottom-centre. It uses the black bar below the picture
 * when that bar is tall enough; otherwise it stays inside the visible picture.
 * Insets keep it clear of cutouts, rounded corners and system bars.
 */
internal fun videoLyricPlacement(
    screenWidth: Float,
    screenHeight: Float,
    videoAspect: Float,
    fill: Boolean,
    insetLeft: Float,
    insetTop: Float,
    insetRight: Float,
    insetBottom: Float,
    margin: Float,
    blockHeight: Float,
): VideoLyricPlacement {
    val width = screenWidth.coerceAtLeast(1f)
    val height = screenHeight.coerceAtLeast(1f)
    val video = videoContentRect(width, height, videoAspect, fill)
    val safeLeft = (insetLeft + margin).coerceIn(0f, width - 1f)
    val safeTop = (insetTop + margin).coerceIn(0f, height - 1f)
    val safeRight = (width - insetRight - margin).coerceAtLeast(safeLeft + 1f)
    val safeBottom = (height - insetBottom - margin).coerceAtLeast(safeTop + 1f)
    val safeWidth = safeRight - safeLeft
    val maxWidthByScreen = width * 0.85f

    // Below the picture: the black bar has room for the whole line.
    val barHeight = safeBottom - video.bottom
    if (!fill && barHeight > 0f && barHeight >= blockHeight) {
        return VideoLyricPlacement(
            centerX = (safeLeft + safeRight) / 2f,
            bottom = safeBottom,
            maxWidth = minOf(maxWidthByScreen, safeWidth),
            maxHeight = barHeight,
            inBlackBar = true,
            video = video,
        )
    }

    // Inside the visible picture, inside the safe area.
    var pictureLeft = maxOf(video.left, safeLeft)
    var pictureRight = minOf(video.right, safeRight)
    var pictureTop = maxOf(video.top, safeTop)
    var pictureBottom = minOf(video.bottom, safeBottom)
    if (pictureRight <= pictureLeft || pictureBottom <= pictureTop) {
        pictureLeft = safeLeft
        pictureRight = safeRight
        pictureTop = safeTop
        pictureBottom = safeBottom
    }
    return VideoLyricPlacement(
        centerX = (pictureLeft + pictureRight) / 2f,
        bottom = pictureBottom,
        maxWidth = minOf(maxWidthByScreen, pictureRight - pictureLeft),
        maxHeight = (pictureBottom - pictureTop).coerceAtLeast(1f),
        inBlackBar = false,
        video = video,
    )
}

/**
 * Fades for one lyric change: the old line fades out, then the new one fades
 * in. No shared time, so the lines never show together. Short lines get shorter
 * fades; reduce animation gives none.
 */
internal fun videoLyricFadeDurations(lineDurationMs: Long, reduceAnimation: Boolean): Pair<Int, Int> {
    if (reduceAnimation) return 0 to 0
    val duration = if (lineDurationMs <= 0L) 1_400L else lineDurationMs
    if (duration >= 1_400L) return 180 to 250
    val budget = (duration * 0.35f).toInt().coerceAtMost(430)
    if (budget <= 80) return 0 to 0
    val out = (budget * 180 / 430).coerceAtLeast(40)
    val inn = (budget - out).coerceAtLeast(40)
    return out to inn
}

/**
 * Shrinks the font until the text fits [maxLines] lines inside [maxWidthPx] and
 * [maxHeightPx]. It never stops at an ellipsis: the caller draws every word,
 * even if the minimum size still needs a third line on a very small screen.
 */
internal fun fitLyricFontSize(
    baseSp: Float,
    maxWidthPx: Float,
    maxHeightPx: Float,
    maxLines: Int,
    minSp: Float,
    measure: (fontSizeSp: Float) -> LyricTextMeasure,
): LyricFit {
    val width = maxWidthPx.coerceAtLeast(1f)
    val height = maxHeightPx.coerceAtLeast(1f)
    val top = baseSp.coerceAtLeast(minSp)
    fun fits(m: LyricTextMeasure) = m.lineCount <= maxLines && m.widthPx <= width + 0.5f && m.heightPx <= height + 0.5f
    val atTop = measure(top)
    if (fits(atTop)) return LyricFit(top, atTop.widthPx, atTop.heightPx, atTop.lineCount, true)
    val atMin = measure(minSp)
    if (!fits(atMin)) return LyricFit(minSp, atMin.widthPx, atMin.heightPx, atMin.lineCount, atMin.lineCount <= maxLines)
    var lo = minSp
    var hi = top
    var best = minSp
    var bestMeasure = atMin
    repeat(12) {
        val mid = (lo + hi) / 2f
        val m = measure(mid)
        if (fits(m)) {
            lo = mid
            best = mid
            bestMeasure = m
        } else {
            hi = mid
        }
    }
    return LyricFit(best, bestMeasure.widthPx, bestMeasure.heightPx, bestMeasure.lineCount, true)
}

/**
 * A music video on a phone held sideways, or on a tablet whose full-screen
 * button asked for it, in either orientation: the picture is the whole screen,
 * letterboxed in black, with the system bars away. A tap brings the controls
 * up over it — the title, the scrubber and the transport — and they stand
 * down again a few seconds after the last touch while it plays, as in every
 * video player. [onExitFullscreen] goes back to the ordinary landscape player.
 */
@Composable
internal fun FullscreenVideoPlayer(
    song: Song,
    isPlaying: Boolean,
    artRequest: ImageRequest,
    onRenderedChanged: (Boolean) -> Unit,
    rendered: Boolean,
    onExitFullscreen: () -> Unit,
    onOpenQuality: () -> Unit,
    /** Opens the song's ⋮ menu, as the portrait and landscape players do. */
    onOpenMenu: (() -> Unit)? = null,
    onSeekDoubleTap: (Boolean) -> Unit = {},
    scrubber: @Composable () -> Unit,
    transport: @Composable () -> Unit,
    /** Timed lyrics, shown automatically whenever the video has them. */
    lyrics: List<LyricLine> = emptyList(),
    lyricsSubLines: List<LyricLine>? = null,
    lyricsTrackKey: String = song.videoId,
    lyricsPlayhead: LyricPlayhead? = null,
    onSeekToLyric: (Long) -> Unit = {},
    lyricsTint: Color = Color(0xFF101010),
    /** True when the audio version could not be aligned with the video. */
    lyricsAlignmentFailed: Boolean = false,
    onOpenLyricsOffset: (() -> Unit)? = null,
    lyricsTiming: VideoLyricTiming? = null,
    lyricsVideoPositionMs: () -> Long = { 0L },
    modifier: Modifier = Modifier,
) {
    HideSystemBars(true)
    var controlsShown by remember { mutableStateOf(true) }
    var lyricsDialogOpen by remember { mutableStateOf(false) }
    // Bumped by every touch on the controls, so the idle timer starts over.
    var touches by remember { mutableIntStateOf(0) }
    LaunchedEffect(controlsShown, isPlaying, touches) {
        if (controlsShown && isPlaying) {
            delay(VIDEO_CONTROLS_IDLE_MS)
            controlsShown = false
        }
    }

    val unavailable by PlayerPlatform.host.musicVideoUnavailable.collectAsStateWithLifecycle()
    val videoAspect by PlayerPlatform.host.musicVideoAspect.collectAsStateWithLifecycle()
    val videoFill by PlayerSettings.musicVideoFill.collectAsStateWithLifecycle()
    val currentSeekDoubleTap = rememberUpdatedState(onSeekDoubleTap)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { controlsShown = !controlsShown },
                    onDoubleTap = { offset ->
                        currentSeekDoubleTap.value(offset.x < size.width / 2f)
                    },
                )
            },
    ) {
        // Black with a spinner until the picture's first frame lands; if the
        // picture failed or timed out, the cover and a Retry button stand in.
        if (!rendered) {
            if (unavailable) {
                VideoUnavailableBackdrop(
                    artRequest = artRequest,
                    onRetry = { PlayerPlatform.host.retryMusicVideo() },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                VideoLoadingBackdrop(Modifier.fillMaxSize())
            }
        }
        MusicVideoSurface(
            videoId = song.videoId,
            fit = !videoFill,
            onRenderedChanged = onRenderedChanged,
            modifier = Modifier.fillMaxSize(),
        )

        // Video lyrics are always on while the track has timed lines: no button,
        // no panel. They sit over the picture, behind the controls.
        if (lyricsPlayhead != null && lyrics.isNotEmpty()) {
            VideoLyricsOverlay(
                lines = lyrics,
                trackKey = lyricsTrackKey,
                playhead = lyricsPlayhead,
                isPlaying = isPlaying,
                tint = lyricsTint,
                onSeekToLine = onSeekToLyric,
                subLines = lyricsSubLines,
                controlsShown = controlsShown && !lyricsDialogOpen,
                alignmentFailed = lyricsAlignmentFailed,
                onOpenLyricsOffset = onOpenLyricsOffset,
                videoAspect = videoAspect,
                videoFill = videoFill,
                lyricTiming = lyricsTiming,
                videoPositionMs = lyricsVideoPositionMs,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (lyricsDialogOpen) {
            PlayerBackHandler(enabled = true) { lyricsDialogOpen = false }
            VideoLyricsDialog(
                songId = song.videoId,
                firstLineTimeMs = lyrics.firstOrNull { !it.isGap }?.timeMs,
                currentLyricPositionMs = { lyricsPlayhead?.positionMs ?: 0L },
                onOpenSongOptions = onOpenMenu,
                onDismiss = { lyricsDialogOpen = false },
                modifier = Modifier.fillMaxSize(),
            )
        }

        AnimatedVisibility(
            visible = controlsShown,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(300)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.62f),
                            0.30f to Color.Transparent,
                            0.55f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.78f),
                        ),
                    )
                    // Any touch on the controls starts the idle timer over.
                    // Watched, not taken: a tap on bare picture still reaches
                    // the box below and puts them away.
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial)
                                touches++
                            }
                        }
                    }
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                Row(
                    modifier = Modifier.align(Alignment.TopStart).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = song.artist,
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    VideoCornerControls(
                        fullscreen = true,
                        onToggleFullscreen = onExitFullscreen,
                        onOpenQuality = onOpenQuality,
                        onOpenMenu = null,
                        onOpenLyrics = {
                            controlsShown = false
                            lyricsDialogOpen = true
                        },
                        fill = videoFill,
                        onToggleFill = { PlayerSettings.setMusicVideoFill(!videoFill) },
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .widthIn(max = 420.dp),
                ) {
                    transport()
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    scrubber()
                }
            }
        }
    }
}

/**
 * What stands in for a music video after it failed or timed out: the normal
 * cover art, with "Video unavailable" and a Retry button. The audio keeps
 * playing underneath.
 */
@Composable
internal fun VideoUnavailableBackdrop(
    artRequest: ImageRequest,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = artRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Text(
                text = stringResource(Res.string.video_unavailable),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onRetry) {
                Text(text = stringResource(Res.string.retry), color = Color.White)
            }
        }
    }
}

/**
 * What stands in for a music video until its first frame lands: black, with a
 * spinner, rather than the still artwork. Shared by the portrait card and the
 * fullscreen landscape player.
 */
@Composable
internal fun VideoLoadingBackdrop(modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            color = Color.White,
            strokeWidth = 3.dp,
            modifier = Modifier.size(36.dp),
        )
    }
}

/**
 * The two glass boxes in a music video's top-right corner: the quality box —
 * the web player's VideoQuality, which reads the rendition on screen and opens
 * the quality drawer — and the full-screen button beside it.
 */
@Composable
internal fun VideoCornerControls(
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenMenu: (() -> Unit)? = null,
    onOpenLyrics: (() -> Unit)? = null,
    fill: Boolean? = null,
    onToggleFill: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (fill != null && onToggleFill != null) {
            Box(
                modifier = Modifier
                    .height(30.dp)
                    .widthIn(min = 44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.38f))
                    .clickable(onClick = onToggleFill)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(if (fill) Res.string.video_fill else Res.string.video_fit),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp,
                    maxLines = 1,
                )
            }
        }
        if (onOpenLyrics != null) {
            Box(
                modifier = Modifier
                    .height(30.dp)
                    .widthIn(min = 44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.38f))
                    .clickable(onClick = onOpenLyrics)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.open_lyrics),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp,
                    maxLines = 1,
                )
            }
        }
        if (onOpenMenu != null) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.38f))
                    .clickable(onClick = onOpenMenu),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreHoriz,
                    contentDescription = stringResource(Res.string.more),
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        VideoQualityBox(onClick = onOpenQuality)
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.38f))
                .clickable(onClick = onToggleFullscreen),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/** What the quality box and drawer say is playing: the held height, else the one on screen. */
private fun MusicVideoQualityUi.selected(): Int? =
    if (held == null || held !in heights) activeHeight else held

/**
 * The playing video's quality: 360p, 480p, HD, FullHD, 2K, 4K — what is on
 * screen, which is not always what was picked (4K held, then a video shot in
 * 1080p). Nothing until the renditions are known and there is a choice to make.
 */
@Composable
private fun VideoQualityBox(onClick: () -> Unit) {
    val quality by PlayerPlatform.host.musicVideoQuality.collectAsStateWithLifecycle()
    if (quality.heights.size < 2) return
    val label = quality.selected()?.let(::videoQualityLabel) ?: "Auto"
    Box(
        modifier = Modifier
            .height(30.dp)
            .widthIn(min = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.38f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = label,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(220)) },
            label = "videoQualityLabel",
        ) { text ->
            Text(
                text = text,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
                maxLines = 1,
            )
        }
    }
}

/**
 * The quality list, in the same drawer as the audio output: Auto, then every
 * height this video offers, the one playing marked. Picking one holds it from
 * now on — for the next video too, where that video has it.
 */
@Composable
internal fun VideoQualitySheet(hazeState: HazeState, onDismiss: () -> Unit) {
    val quality by PlayerPlatform.host.musicVideoQuality.collectAsStateWithLifecycle()
    val selected = quality.selected()
    PlayerDrawer(
        hazeState = hazeState,
        title = stringResource(Res.string.video_quality),
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            QualityRow(
                name = stringResource(Res.string.video_quality_auto),
                detail = if (quality.held == null) selected?.let(::videoQualityLabel) else null,
                active = quality.held == null,
            ) {
                PlayerPlatform.host.setMusicVideoQuality(null)
                onDismiss()
            }
            quality.heights.forEach { height ->
                QualityRow(
                    name = videoQualityLabel(height),
                    detail = "${height}p",
                    active = quality.held != null && selected == height,
                ) {
                    PlayerPlatform.host.setMusicVideoQuality(height)
                    onDismiss()
                }
            }
        }
    }
}

/** One row of [VideoQualitySheet], drawn as the audio output drawer draws an output. */
@Composable
private fun QualityRow(name: String, detail: String?, active: Boolean, onSelect: () -> Unit) {
    val haptics = rememberHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ROW_SHAPE)
            .background(Color.White.copy(alpha = if (active) 0.10f else 0.05f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = !active,
            ) {
                haptics.play(Haptic.Select)
                onSelect()
            }
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = Color.White.copy(alpha = if (active) 1f else 0.85f),
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.55f),
                modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            if (active) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
