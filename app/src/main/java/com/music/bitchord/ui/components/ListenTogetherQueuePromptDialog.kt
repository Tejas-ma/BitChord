package com.music.bitchord.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.R

/** The UI state while a release queue is sent into a Listen together room. */
sealed interface ListenTogetherQueuePrompt {
    data object Working : ListenTogetherQueuePrompt
    data class Replace(val trackCount: Int) : ListenTogetherQueuePrompt
    data class Failed(val message: String?) : ListenTogetherQueuePrompt
}

/**
 * Shows the create/send progress, the replace-queue confirmation, or the
 * failure with Retry. One dialog for all three keeps the menu callback small.
 */
@Composable
internal fun ListenTogetherQueuePromptDialog(
    prompt: ListenTogetherQueuePrompt?,
    onConfirmReplace: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (prompt) {
        null -> Unit
        ListenTogetherQueuePrompt.Working -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.listen_together_creating_room), style = MaterialTheme.typography.titleLarge) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(R.string.listen_together_subtitle), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {},
        )
        is ListenTogetherQueuePrompt.Replace -> AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(
                    stringResource(R.string.listen_together_replace_queue_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Text(
                    stringResource(R.string.listen_together_replace_queue_message, prompt.trackCount),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmReplace) {
                    Text(
                        stringResource(R.string.listen_together_replace_queue_action),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
        is ListenTogetherQueuePrompt.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(
                    stringResource(R.string.listen_together_queue_failed_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Text(
                    prompt.message?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.listen_together_queue_failed_message),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = onRetry) {
                    Text(
                        stringResource(R.string.retry),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }
}
