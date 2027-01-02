package com.music.bitchord.data

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.SourceTrackKeys

/**
 * Pure rules for the local Liked Songs list, shared by the playlist store and
 * its tests. Online songs live here too; a song with a device-only identity
 * is keyed by its file URI, everything else by its video id.
 */
object LikedSongsPolicy {

    fun likeKey(song: Song): String {
        val id = song.videoId
        val localOnly = id.startsWith("content://") ||
            id.startsWith("file://") ||
            id.startsWith("webdav:") ||
            id.startsWith("smb:") ||
            id.startsWith("/") ||
            SourceTrackKeys.parse(id) != null
        return if (localOnly) song.localUri ?: id else id
    }

    fun isLiked(local: List<Song>, song: Song): Boolean =
        local.any { likeKey(it) == likeKey(song) }

    /** Newest first, with at most one copy of each song. */
    fun toggle(local: List<Song>, song: Song): List<Song> {
        val key = likeKey(song)
        val rest = local.filterNot { likeKey(it) == key }
        return if (rest.size != local.size) rest else listOf(storedForLike(song)) + rest
    }

    fun merge(local: List<Song>, cloud: List<Song>): List<Song> {
        val result = local.toMutableList()
        val seen = result.mapTo(HashSet()) { likeKey(it) }
        cloud.forEach { song ->
            if (seen.add(likeKey(song))) result += storedForLike(song)
        }
        return result
    }

    /**
     * Local likes that the account does not have yet. These are uploaded on
     * sign-in; nothing is removed on either side.
     */
    fun likesToUpload(local: List<Song>, cloud: List<Song>): List<Song> {
        val cloudKeys = cloud.mapTo(HashSet()) { likeKey(it) }
        return local.filter { song ->
            isYouTubeSong(song) && likeKey(song) !in cloudKeys
        }.distinctBy { likeKey(it) }
    }

    /** Only real YouTube ids can be sent to YouTube's rating endpoint. */
    fun isYouTubeSong(song: Song): Boolean {
        val id = song.videoId
        return id.length == 11 && id.all { it.isLetterOrDigit() || it == '_' || it == '-' } &&
            !id.startsWith("content://") && !id.startsWith("file://") &&
            !id.startsWith("webdav:") && !id.startsWith("smb:") &&
            SourceTrackKeys.parse(id) == null
    }

    fun storedForLike(song: Song): Song = Song(
        videoId = song.videoId,
        title = song.title,
        artist = song.artist,
        thumbnailUrl = song.thumbnailUrl,
        durationText = song.durationText,
        artistId = song.artistId,
        albumId = song.albumId,
        albumName = song.albumName,
        localUri = song.localUri,
        localPath = song.localPath,
        localDateAddedSeconds = song.localDateAddedSeconds,
        localDateModifiedSeconds = song.localDateModifiedSeconds,
        trackNumber = song.trackNumber,
    )

}
