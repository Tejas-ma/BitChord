package com.music.bitchord.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.R
import com.music.bitchord.data.Http
import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.canvas.YoutubeHighlightCanvas
import com.music.bitchord.data.canvas.prism.PlayerInfo
import com.music.bitchord.data.canvas.prism.Storyboard
import com.music.bitchord.data.canvas.store.ClipRepository
import com.music.bitchord.data.innertube.InnerTubeXResolver
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * "Pick another part": the part playing first (marked), then the other good
 * parts the finder kept, each as a still from the video's preview frames, or
 * its start time when no still can be loaded. A tap makes that part the song's
 * canvas; the song keeps playing.
 *
 * Follows Prism's CanvasPartsSheet (https://github.com/Yigder/Prism, GPL-3.0)
 * and uses BitChord's existing clip index ([ClipRepository]) for storage.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanvasPartsSheet(
    song: Song,
    onDismiss: () -> Unit,
    onPick: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var parts by remember(song.videoId) { mutableStateOf<ClipRepository.Parts?>(null) }
    var stills by remember(song.videoId) { mutableStateOf<Map<Long, Bitmap>>(emptyMap()) }

    LaunchedEffect(song.videoId) {
        parts = withContext(Dispatchers.IO) { YoutubeHighlightCanvas.parts(song.videoId) }
    }
    LaunchedEffect(parts) {
        val p = parts ?: return@LaunchedEffect
        stills = loadPartStills(p.videoId, p.all)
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
                text = stringResource(R.string.pick_another_part),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(14.dp))
            val p = parts
            if (p == null) {
                Text(
                    text = stringResource(R.string.pick_another_part_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    p.all.forEach { start ->
                        PartStill(
                            startMs = start,
                            still = stills[start],
                            current = start == p.current,
                            onClick = {
                                scope.launch {
                                    onPick(start)
                                    onDismiss()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PartStill(
    startMs: Long,
    still: Bitmap?,
    current: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val time = partTime(startMs)
    Column(
        Modifier
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(128.dp, 72.dp)
                .clip(shape)
                .background(scheme.surfaceVariant)
                .border(
                    width = if (current) 2.dp else 1.dp,
                    color = if (current) scheme.primary else scheme.outlineVariant,
                    shape = shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (still != null) {
                Image(
                    bitmap = still.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(128.dp, 72.dp),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(
                    text = time,
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = time,
            style = MaterialTheme.typography.labelMedium,
            color = if (current) scheme.primary else scheme.onSurfaceVariant,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

/** A part's start as the listener reads a time: "1:04". */
internal fun partTime(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

/**
 * A still for each of [starts] (ms in the video): the preview frame nearest
 * it, cut from the storyboard's sheets (each sheet fetched once). Whatever
 * can't be had is left out; nothing is thrown but cancellation.
 */
internal suspend fun loadPartStills(videoId: String, starts: List<Long>): Map<Long, Bitmap> =
    withContext(Dispatchers.IO) {
        try {
            if (!CanvasRepository.networkAllowed()) return@withContext emptyMap()
            val raw = InnerTubeXResolver.playerAnswer(videoId) ?: return@withContext emptyMap()
            val info = PlayerInfo.parse(raw)
            val board = Storyboard.parse(info.storyboardSpec, info.lengthMs) ?: return@withContext emptyMap()
            val spots = starts.associateWith { board.frameAt(it) }
            val out = LinkedHashMap<Long, Bitmap>()
            for (n in spots.values.map { it.sheet }.distinct()) {
                val bytes = runCatching {
                    Http.client.newCall(Request.Builder().url(board.sheetUrl(n)).build()).execute().use { r ->
                        if (r.isSuccessful) r.body.bytes() else null
                    }
                }.getOrNull() ?: continue
                val sheet = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                for ((ms, s) in spots) {
                    if (s.sheet != n || s.x + board.frameW > sheet.width || s.y + board.frameH > sheet.height) continue
                    out[ms] = Bitmap.createBitmap(sheet, s.x, s.y, board.frameW, board.frameH)
                }
            }
            out
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }
