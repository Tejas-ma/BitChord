package com.music.bitchord.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.music.bitchord.R

/** Asks before local-only playlists are uploaded to a newly signed-in account. */
@Composable
fun LocalPlaylistUploadDialog(
    count: Int,
    onUpload: () -> Unit,
    onLater: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text(stringResource(R.string.local_playlist_upload_title)) },
        text = {
            Text(
                text = stringResource(R.string.local_playlist_upload_message, count),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onUpload) {
                Text(stringResource(R.string.local_playlist_upload_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onLater) {
                Text(stringResource(R.string.local_playlist_upload_later))
            }
        },
    )
}
