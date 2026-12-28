package com.music.bitchord.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.MusicVideoMatch
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Choose another video": the uploads found for this song, official ones
 * first, each with its picture, title, channel and duration; the one playing
 * is marked. A tap changes the playing music video; "Default video" returns
 * to the upload the song started with.
 *
 * Follows Prism's CanvasVideosSheet (https://github.com/Yigder/Prism, GPL-3.0)
 * and uses MusicVideoMatch for official ranking.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicVideoChoiceSheet(
    song: Song,
    currentVideoId: String,
    hasOverride: Boolean,
    onDismiss: () -> Unit,
    /** Null chooses the default video; returns a reason when the switch could not run. */
    onPick: suspend (Song?) -> String?,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var videos by remember(song.videoId) { mutableStateOf<List<Song>?>(null) }
    var loadError by remember(song.videoId) { mutableStateOf<String?>(null) }
    var switchingId by remember(song.videoId) { mutableStateOf<String?>(null) }
    var actionError by remember(song.videoId) { mutableStateOf<String?>(null) }

    LaunchedEffect(song.videoId) {
        val result = withContext(Dispatchers.IO) { YtMusicRepository.musicVideoChoices(song) }
        result.onSuccess { videos = it }
            .onFailure { loadError = it.message?.takeIf(String::isNotBlank) ?: it.javaClass.simpleName }
    }

    fun pick(video: Song?) {
        if (switchingId != null) return
        actionError = null
        switchingId = video?.videoId ?: "default"
        scope.launch {
            val error = onPick(video)
            switchingId = null
            if (error == null) {
                onDismiss()
            } else {
                actionError = error
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 28.dp),
        ) {
            Text(
                text = stringResource(R.string.choose_another_video),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(12.dp))
            val failure = actionError ?: loadError
            if (failure != null) {
                Text(
                    text = if (actionError != null) {
                        stringResource(R.string.choose_another_video_failed, failure)
                    } else {
                        stringResource(R.string.choose_another_video_load_failed, failure)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
            if (hasOverride) {
                val defaultBusy = switchingId == "default"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = switchingId == null) { pick(null) }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.choose_another_video_default),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (defaultBusy) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            val list = videos
            if (list == null && failure == null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                }
            } else if (list != null && list.isEmpty()) {
                Text(
                    text = stringResource(R.string.choose_another_video_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (list != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    list.forEach { video ->
                        VideoStill(
                            video = video,
                            current = video.videoId == currentVideoId,
                            official = MusicVideoMatch.isOfficial(song, video),
                            busy = switchingId == video.videoId,
                            enabled = switchingId == null,
                            onClick = { pick(video) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoStill(
    video: Song,
    current: Boolean,
    official: Boolean,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .size(160.dp, 90.dp)
                .clip(shape)
                .background(scheme.surfaceVariant)
                .border(
                    width = if (current) 2.dp else 1.dp,
                    color = if (current) scheme.primary else scheme.outlineVariant,
                    shape = shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = video.thumbnailUrl ?: "https://i.ytimg.com/vi/${video.videoId}/mqdefault.jpg",
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (busy) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(scheme.surface.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                }
            }
            if (current) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(22.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(scheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.choose_another_video_current),
                        tint = scheme.onPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = video.title,
            modifier = Modifier.width(160.dp),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
            color = if (current) scheme.onSurface else scheme.onSurfaceVariant,
        )
        Text(
            text = video.artist,
            modifier = Modifier
                .width(160.dp)
                .padding(top = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = scheme.onSurfaceVariant,
        )
        val details = buildList {
            if (official) add(stringResource(R.string.choose_another_video_official))
            video.durationText?.takeIf { it.isNotBlank() }?.let(::add)
        }
        if (details.isNotEmpty()) {
            Text(
                text = details.joinToString(" · "),
                modifier = Modifier.width(160.dp),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (official) scheme.primary else scheme.onSurfaceVariant,
            )
        }
    }
}
