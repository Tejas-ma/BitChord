package com.music.bitchord.data.spotify

import com.music.bitchord.BitChordApplication
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.PlaylistPrivacy
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Background upload of local-first playlists to YouTube Music.
 *
 * Local playlists are always created and edited on the device first. When an
 * account is signed in, this uploads an unsynced playlist once, remembers its
 * remote id, and retries pending edits without creating a second copy.
 */
object LocalPlaylistSync {
    private val locks = mutableMapOf<String, Mutex>()
    private val lockGuard = Any()

    private fun lockFor(id: String): Mutex = synchronized(lockGuard) {
        locks.getOrPut(id) { Mutex() }
    }

    suspend fun sync(playlistId: String): Result<String?> {
        val existing = LocalPlaylistStore.getPlaylist(playlistId)
            ?: return Result.success(null)
        val mutex = lockFor(existing.id)
        return mutex.withLock {
            syncLocked(existing.id)
        }
    }

    /** Uploads every local playlist that has not been uploaded yet. */
    suspend fun syncUnsynced(): Result<Int> {
        var synced = 0
        for (playlist in LocalPlaylistStore.unsynced()) {
            if (sync(playlist.id).isSuccess) synced++
        }
        return Result.success(synced)
    }

    private suspend fun syncLocked(playlistId: String): Result<String?> {
        if (!BitChordApplication.authStore.isSignedIn) return Result.success(null)
        val playlist = LocalPlaylistStore.getPlaylist(playlistId)
            ?: return Result.success(null)
        val remote = playlist.remotePlaylistId
        if (remote == null) {
            return uploadNew(playlist)
        }
        if (!playlist.pendingSync) return Result.success(remote)
        return updateRemote(playlist, remote)
    }

    private suspend fun uploadNew(playlist: LocalPlaylist): Result<String?> {
        val videoIds = playlist.songs.map { it.videoId }.filter { it.isNotBlank() }
        val batches = videoIds.chunked(50)
        val created = YtMusicRepository.createPlaylist(
            title = playlist.title,
            privacy = PlaylistPrivacy.PUBLIC,
            videoIds = batches.firstOrNull().orEmpty(),
        )
        val remoteId = created.getOrElse { return Result.failure(it) }
        // Save the remote id as soon as it exists so a later retry updates
        // this playlist instead of creating a duplicate.
        LocalPlaylistStore.markSynced(playlist.id, remoteId)
        for (chunk in batches.drop(1)) {
            val added = YtMusicRepository.addToPlaylist(remoteId, chunk)
            if (added.isFailure) {
                LocalPlaylistStore.markPending(playlist.id)
                return Result.failure(added.exceptionOrNull() ?: IllegalStateException("Could not add songs"))
            }
        }
        // A local edit may have happened while the upload was running.
        val latest = LocalPlaylistStore.getPlaylist(playlist.id)
        if (latest != null && latest.pendingSync) {
            return updateRemote(latest, remoteId)
        }
        return Result.success(remoteId)
    }

    private suspend fun updateRemote(playlist: LocalPlaylist, remoteId: String): Result<String?> {
        val rename = YtMusicRepository.renamePlaylist(remoteId, playlist.title)
        if (rename.isFailure) return Result.failure(rename.exceptionOrNull() ?: IllegalStateException("Rename failed"))
        val entriesResult = YtMusicRepository.playlistEntries("VL$remoteId")
        if (entriesResult.isSuccess) {
            val remoteEntries = entriesResult.getOrThrow()
            val localIds = playlist.songs.map { it.videoId }.filter { it.isNotBlank() }
            val localCounts = localIds.groupingBy { it }.eachCount().toMutableMap()
            val remove = remoteEntries.filter { song ->
                val left = localCounts[song.videoId] ?: 0
                if (left > 0) {
                    localCounts[song.videoId] = left - 1
                    false
                } else {
                    true
                }
            }.mapNotNull { song -> song.setVideoId?.let { it to song.videoId } }
            if (remove.isNotEmpty()) {
                val removed = YtMusicRepository.removeFromPlaylist(remoteId, remove)
                if (removed.isFailure) {
                    return Result.failure(removed.exceptionOrNull() ?: IllegalStateException("Remove failed"))
                }
            }
            val remoteCounts = remoteEntries.groupingBy { it.videoId }.eachCount().toMutableMap()
            val missing = localIds.filter { id ->
                val left = remoteCounts[id] ?: 0
                if (left > 0) {
                    remoteCounts[id] = left - 1
                    false
                } else {
                    true
                }
            }
            for (chunk in missing.chunked(50)) {
                val added = YtMusicRepository.addToPlaylist(remoteId, chunk)
                if (added.isFailure) {
                    return Result.failure(added.exceptionOrNull() ?: IllegalStateException("Add failed"))
                }
            }
        }
        val latest = LocalPlaylistStore.getPlaylist(playlist.id)
        if (latest != null && latest.remotePlaylistId == remoteId) {
            LocalPlaylistStore.markSynced(playlist.id, remoteId)
        }
        return Result.success(remoteId)
    }
}
