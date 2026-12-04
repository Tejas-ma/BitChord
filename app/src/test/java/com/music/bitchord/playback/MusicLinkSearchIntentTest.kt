package com.music.bitchord.playback

import android.provider.MediaStore
import com.music.bitchord.playback.voice.VoiceSearchRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `MEDIA_PLAY_FROM_SEARCH` branch of [MusicLink], exercised without an
 * Android `Intent`: the behaviour that matters is which structured extras win
 * over the raw utterance, and that an empty request means "resume".
 */
class MusicLinkSearchIntentTest {

    private val searchAction = MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH

    @Test
    fun `raw query becomes a free form voice request`() {
        val request = MusicLink.searchRequest(searchAction, "play blinding lights", emptyMap())
        assertTrue(request is LinkRequest.Voice)
        val voice = (request as LinkRequest.Voice).request
        assertEquals(VoiceSearchRequest.Focus.ANY, voice.focus)
        assertEquals("play blinding lights", voice.searchQuery)
    }

    @Test
    fun `song extras supply title and artist`() {
        val request = MusicLink.searchRequest(
            searchAction,
            query = null,
            extras = mapOf(
                VoiceSearchRequest.EXTRA_MEDIA_FOCUS to "vnd.android.cursor.item/audio",
                VoiceSearchRequest.EXTRA_MEDIA_TITLE to "Blinding Lights",
                VoiceSearchRequest.EXTRA_MEDIA_ARTIST to "The Weeknd",
            ),
        )
        val voice = (request as LinkRequest.Voice).request
        assertEquals(VoiceSearchRequest.Focus.SONG, voice.focus)
        assertEquals("Blinding Lights The Weeknd", voice.searchQuery)
    }

    @Test
    fun `album extras keep the album and artist`() {
        val request = MusicLink.searchRequest(
            searchAction,
            query = "after hours",
            extras = mapOf(
                VoiceSearchRequest.EXTRA_MEDIA_FOCUS to "vnd.android.cursor.item/album",
                VoiceSearchRequest.EXTRA_MEDIA_ALBUM to "After Hours",
                VoiceSearchRequest.EXTRA_MEDIA_ARTIST to "The Weeknd",
            ),
        )
        val voice = (request as LinkRequest.Voice).request
        assertEquals(VoiceSearchRequest.Focus.ALBUM, voice.focus)
        assertEquals("After Hours The Weeknd", voice.searchQuery)
    }

    @Test
    fun `artist extras use only the artist`() {
        val request = MusicLink.searchRequest(
            searchAction,
            query = null,
            extras = mapOf(
                VoiceSearchRequest.EXTRA_MEDIA_FOCUS to "vnd.android.cursor.item/artist",
                VoiceSearchRequest.EXTRA_MEDIA_ARTIST to "Radiohead",
            ),
        )
        val voice = (request as LinkRequest.Voice).request
        assertEquals(VoiceSearchRequest.Focus.ARTIST, voice.focus)
        assertEquals("Radiohead", voice.searchQuery)
    }

    @Test
    fun `playlist extras use the playlist name`() {
        val request = MusicLink.searchRequest(
            searchAction,
            query = null,
            extras = mapOf(
                VoiceSearchRequest.EXTRA_MEDIA_FOCUS to "vnd.android.cursor.item/playlist",
                VoiceSearchRequest.EXTRA_MEDIA_PLAYLIST to "Late Night Drive",
            ),
        )
        val voice = (request as LinkRequest.Voice).request
        assertEquals(VoiceSearchRequest.Focus.PLAYLIST, voice.focus)
        assertEquals("Late Night Drive", voice.searchQuery)
    }

    @Test
    fun `an unnamed play request resumes instead of searching`() {
        assertEquals(
            LinkRequest.Resume,
            MusicLink.searchRequest(searchAction, query = "   ", extras = emptyMap()),
        )
    }

    @Test
    fun `another action is not a search request`() {
        assertNull(MusicLink.searchRequest("android.intent.action.VIEW", "play x", emptyMap()))
        assertNull(MusicLink.searchRequest(null, "play x", emptyMap()))
    }
}
