package com.music.bitchord.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.lyrics.TRANSLATION_LANGUAGES
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.podcast.PodcastSummary
import com.music.bitchord.data.podcast.PodcastSummaryTranslationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Summary of the playing podcast episode, shown in place of lyrics. */
@Composable
internal fun PodcastSummaryDialog(
    song: Song,
    onDismiss: () -> Unit,
) {
    var summary by remember(song.videoId) { mutableStateOf<PodcastSummary?>(null) }
    var loading by remember(song.videoId) { mutableStateOf(true) }
    var translating by remember(song.videoId) { mutableStateOf(false) }
    var showLanguagePicker by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val modelState by PlayerPlatform.host.podcastSpeechModel.collectAsStateWithLifecycle()
    LaunchedEffect(song.videoId, modelState.ready) {
        loading = true
        summary = PlayerPlatform.host.podcastSummary(song)
        loading = false
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Summary",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!modelState.ready) {
                    if (modelState.downloading) {
                        Text(
                            text = "Downloading speech model… ${(modelState.fraction * 100).toInt()}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        TextButton(onClick = { PlayerPlatform.host.downloadPodcastSpeechModel() }) {
                            Text(if (modelState.failed != null) "Retry speech model download (39 MB)" else "Download speech model (39 MB)")
                        }
                        if (modelState.failed != null) {
                            Text(
                                text = modelState.failed.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                } else if (modelState.transcribing) {
                    Text(
                        text = "Transcribing on device…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                val current = summary
                when {
                    loading -> Text(
                        text = "Building summary…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    current == null -> Text(
                        text = "No transcript or show notes are available for this episode.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> {
                        Text(
                            text = current.source.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = current.overview,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (current.keyPoints.isNotEmpty()) {
                            Text(
                                text = "Key points",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            current.keyPoints.forEach { point ->
                                Text(
                                    text = "• $point",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = { showLanguagePicker = true },
                                enabled = !translating,
                            ) {
                                Text(if (translating) "Translating…" else "Translate")
                            }
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val path = withContext(Dispatchers.Default) {
                                            PlayerPlatform.host.exportPodcastSummaryPdf(song, current, current.language)
                                        }
                                        PlayerPlatform.host.showMessage(
                                            path?.let { "Saved PDF: $it" } ?: "Could not save PDF",
                                        )
                                    }
                                },
                            ) {
                                Text("Export PDF")
                            }
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
    if (showLanguagePicker) {
        Dialog(onDismissRequest = { showLanguagePicker = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(
                        text = "Translate to",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                        items(TRANSLATION_LANGUAGES, key = { it.code }) { language ->
                            Text(
                                text = language.fallbackName,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showLanguagePicker = false
                                        val original = summary ?: return@clickable
                                        translating = true
                                        scope.launch {
                                            val result = PlayerPlatform.host.translatePodcastSummary(
                                                original, language.code,
                                            )
                                            when (result) {
                                                is PodcastSummaryTranslationResult.Available ->
                                                    summary = result.summary
                                                is PodcastSummaryTranslationResult.Failed ->
                                                    PlayerPlatform.host.showMessage(
                                                        "Translation is unavailable right now.",
                                                    )
                                            }
                                            translating = false
                                        }
                                    }
                                    .padding(vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
