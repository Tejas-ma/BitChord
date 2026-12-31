package com.music.bitchord.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.music.bitchord.R
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.spotify.LocalPlaylist
import com.music.bitchord.data.spotify.LocalPlaylistStore

/** The app's own playlists (LocalPlaylistStore) add-to-playlist target while signed out. */
object SignedOutPlaylist {
    var target by mutableStateOf<Song?>(null)
}

@Composable
fun SignedOutPlaylistHost(
    playlists: List<LocalPlaylist>,
    onNotice: (String) -> Unit,
) {
    val target = SignedOutPlaylist.target ?: return
    val context = LocalContext.current
    val choices = remember(playlists) {
        playlists.map { playlist ->
            UserPlaylist(
                playlistId = playlist.browseId,
                title = playlist.title,
                subtitle = context.resources.getQuantityString(
                    R.plurals.song_count_plural,
                    playlist.songs.size,
                    playlist.songs.size,
                ),
                thumbnailUrl = playlist.songs.firstNotNullOfOrNull { it.thumbnailUrl },
            )
        }
    }
    PlaylistPickerSheet(
        playlists = choices,
        loading = false,
        song = target,
        onDismiss = { SignedOutPlaylist.target = null },
        onAdd = { picked ->
            picked.forEach { playlist -> LocalPlaylistStore.addSong(playlist.playlistId, target) }
            onNotice(context.getString(R.string.song_added_to_playlist))
        },
        onCreate = { title, _ ->
            LocalPlaylistStore.savePlaylist(title, listOf(target))
            onNotice(context.getString(R.string.song_added_to_playlist))
        },
    )
}
