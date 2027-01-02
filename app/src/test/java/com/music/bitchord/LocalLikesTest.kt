package com.music.bitchord

import com.music.bitchord.data.LikedSongsPolicy
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLikesTest {

    private fun song(id: String, title: String = id, uri: String? = null) = Song(
        videoId = id,
        title = title,
        artist = "Artist",
        thumbnailUrl = null,
        localUri = uri,
    )

    @Test
    fun `first like adds one song and repeated likes remove it without duplicates`() {
        val localFile = song("content://media/1", "Local", "content://media/1")
        val online = song("dQw4w9WgXcQ", "Online")
        var liked = LikedSongsPolicy.toggle(emptyList(), localFile)
        assertTrue(LikedSongsPolicy.isLiked(liked, localFile))
        liked = LikedSongsPolicy.toggle(liked, online)
        assertEquals(2, liked.size)
        // Fast repeated taps alternate like/unlike with no duplicate rows.
        liked = LikedSongsPolicy.toggle(liked, online)
        assertFalse(LikedSongsPolicy.isLiked(liked, online))
        assertEquals(listOf("content://media/1"), liked.map { it.videoId })
        liked = LikedSongsPolicy.toggle(liked, online)
        liked = LikedSongsPolicy.toggle(liked, online)
        liked = LikedSongsPolicy.toggle(liked, online)
        assertEquals(listOf("dQw4w9WgXcQ", "content://media/1"), liked.map { it.videoId })
    }

    @Test
    fun `like key keeps local files separate from online songs`() {
        val a = song("content://media/1", "Local", "content://media/1")
        val b = song("content://media/2", "Local", "content://media/2")
        assertEquals("content://media/1", LikedSongsPolicy.likeKey(a))
        assertEquals("dQw4w9WgXcQ", LikedSongsPolicy.likeKey(song("dQw4w9WgXcQ")))
        assertTrue(LikedSongsPolicy.likeKey(a) != LikedSongsPolicy.likeKey(b))
    }

    @Test
    fun `sign-in merge adds cloud likes without deleting local likes and uploads missing ones`() {
        val localOnline = song("aaaaaaaaaaa", "Local online")
        val localFile = song("content://media/1", "Local file", "content://media/1")
        val cloudOnly = song("bbbbbbbbbbb", "Cloud only")
        val shared = song("aaaaaaaaaaa", "Local online")
        val local = listOf(localOnline, localFile)
        val cloud = listOf(shared, cloudOnly)
        val merged = LikedSongsPolicy.merge(local, cloud)
        assertEquals(
            listOf("aaaaaaaaaaa", "content://media/1", "bbbbbbbbbbb"),
            merged.map { LikedSongsPolicy.likeKey(it) },
        )
        val upload = LikedSongsPolicy.likesToUpload(local, cloud)
        // The local file is not a YouTube song; the online like is already in cloud.
        assertTrue(upload.isEmpty())
        val upload2 = LikedSongsPolicy.likesToUpload(
            listOf(song("ccccccccccc", "Offline like"), localFile),
            cloud,
        )
        assertEquals(listOf("ccccccccccc"), upload2.map { it.videoId })
    }

    @Test
    fun `only real YouTube ids are uploaded`() {
        assertTrue(LikedSongsPolicy.isYouTubeSong(song("dQw4w9WgXcQ")))
        assertFalse(LikedSongsPolicy.isYouTubeSong(song("podcast:abc")))
        assertFalse(LikedSongsPolicy.isYouTubeSong(song("content://media/1")))
        assertFalse(LikedSongsPolicy.isYouTubeSong(song("src:provider::track")))
        assertFalse(LikedSongsPolicy.isYouTubeSong(song("webdav:track")))
    }
}
