package com.music.bitchord.data.blend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The arithmetic two devices must agree on: the taste percentage, and which
 * rows are the same track. Both are pure, so both can be pinned here.
 */
class BlendMathTest {

    private fun artist(name: String) = BlendArtist(name)

    private fun song(videoId: String, title: String, artist: String) =
        BlendSong(videoId = videoId, title = title, artist = artist)

    private fun profile(
        peerId: String,
        name: String = peerId,
        genres: List<Pair<String, Int>> = emptyList(),
        artists: List<String> = emptyList(),
        songs: List<BlendSong> = emptyList(),
    ) = BlendProfile(
        displayName = name,
        peerId = peerId,
        genres = genres.map { (title, percent) -> BlendGenre(title, percent) },
        artists = artists.map(::artist),
        songs = songs,
    )

    // ── A. similarity ────────────────────────────────────────────────────────

    @Test
    fun `an identical list is one and a disjoint one is zero`() {
        assertEquals(1.0, BlendTaste.similarity(listOf("a", "b"), listOf("b", "a")), 0.0)
        assertEquals(0.0, BlendTaste.similarity(listOf("a", "b"), listOf("c", "d")), 0.0)
        assertEquals(0.0, BlendTaste.similarity(emptyList(), listOf("a")), 0.0)
    }

    @Test
    fun `a partial name earns half and the score is symmetric`() {
        val near = BlendTaste.similarity(listOf("Kendrick Lamar"), listOf("Kendrick Lamar feat. SZA"))
        assertEquals(0.5 / 2.0, near, 1e-9)
        assertEquals(near, BlendTaste.similarity(listOf("Kendrick Lamar feat. SZA"), listOf("Kendrick Lamar")), 0.0)
    }

    @Test
    fun `each name pairs at most once`() {
        // One partner on the right for two near names on the left: a second
        // credit for the same row would double the score.
        assertEquals(
            0.5 / 3.0,
            BlendTaste.similarity(listOf("a", "ab"), listOf("abc")),
            1e-9,
        )
    }

    @Test
    fun `exact and near names are matched per name, not globally`() {
        // One exact row elsewhere must not wipe out the near pair, and it can
        // only raise the score.
        val nearOnly = BlendTaste.similarity(listOf("a b"), listOf("a b c"))
        val withExact = BlendTaste.similarity(listOf("a b", "q"), listOf("a b c", "q"))
        assertEquals(0.5 / 2.0, nearOnly, 1e-9)
        // The union is three names, not four: "q" is one name both sides know.
        assertEquals(1.5 / 3.0, withExact, 1e-9)
        assertTrue("near credit was lost: $withExact", withExact > nearOnly)

        // An exact match for a pair that was only near is the other direction.
        assertTrue(BlendTaste.similarity(listOf("a b"), listOf("a b")) > nearOnly)
    }

    @Test
    fun `adding a near pair only raises the score`() {
        val before = BlendTaste.similarity(listOf("kendrick"), listOf("kendrick lamar"))
        val after = BlendTaste.similarity(
            listOf("kendrick", "sza"),
            listOf("kendrick lamar", "sza"),
        )
        assertEquals(0.5 / 2.0, before, 1e-9)
        assertEquals(1.5 / 3.0, after, 1e-9)
        assertTrue(after > before)
    }

    @Test
    fun `the score stays inside zero and one`() {
        val cases = listOf(
            listOf("a", "ab", "abc") to listOf("ab", "bc", "cd"),
            listOf("the weeknd") to listOf("weeknd", "the weeknd live"),
            listOf("x") to listOf("x y", "x z", "x w"),
        )
        for ((left, right) in cases) {
            val score = BlendTaste.similarity(left, right)
            assertTrue("$left vs $right was $score", score in 0.0..1.0)
            assertEquals(score, BlendTaste.similarity(right, left), 0.0)
        }
    }

    // ── B. song identity ────────────────────────────────────────────────────

    @Test
    fun `an audio upload and a video upload are the same song`() {
        assertEquals(
            songIdentity(song("audioId", "HUMBLE.", "Kendrick Lamar")),
            songIdentity(song("videoId", "HUMBLE.", "Kendrick Lamar, SZA")),
        )
    }

    @Test
    fun `a different artist is a different song`() {
        assertTrue(
            songIdentity(song("a", "Song", "Kendrick Lamar")) !=
                songIdentity(song("b", "Song", "Drake")),
        )
    }

    // ── C. match and blend ───────────────────────────────────────────────────

    @Test
    fun `identical profiles are a hundred and disjoint ones are zero`() {
        val songs = listOf(song("v1", "One", "Artist A"), song("v2", "Two", "Artist B"))
        val artists = listOf("Artist A", "Artist B")
        val genres = listOf("Pop" to 60, "Jazz" to 40)
        val one = profile("p1", "One", genres, artists, songs)
        val same = profile("p2", "Two", genres, artists, songs)
        val other = profile(
            "p3", "Three",
            listOf("Metal" to 100),
            listOf("Artist Z"),
            listOf(song("z1", "Zed", "Artist Z")),
        )
        assertEquals(100, BlendTaste.match(one, same))
        assertEquals(0, BlendTaste.match(one, other))
        assertEquals(BlendTaste.match(one, other), BlendTaste.match(other, one))
    }

    @Test
    fun `match is symmetric`() {
        val one = profile(
            "p1", "One",
            listOf("Pop" to 70, "Jazz" to 30),
            listOf("Artist A", "Artist B", "Kendrick Lamar"),
            listOf(song("v1", "One", "Artist A"), song("v2", "Two", "Artist B")),
        )
        val two = profile(
            "p2", "Two",
            listOf("Pop" to 50, "Metal" to 50),
            listOf("Artist B", "Artist C", "Kendrick Lamar feat. SZA"),
            listOf(song("v2", "Two", "Artist B"), song("v3", "Three", "Artist C")),
        )
        assertEquals(BlendTaste.match(one, two), BlendTaste.match(two, one))
    }

    @Test
    fun `a shared song with two video ids appears once`() {
        val lower = profile(
            "aaa", "Lower",
            songs = listOf(
                song("audioId", "HUMBLE.", "Kendrick Lamar"),
                song("id2", "Money Trees", "Kendrick Lamar"),
            ),
        )
        val higher = profile(
            "bbb", "Higher",
            songs = listOf(song("videoId", "HUMBLE.", "Kendrick Lamar, SZA")),
        )
        val playlist = BlendTaste.blend(
            lower = lower,
            higher = higher,
            localPeerId = "aaa",
            localName = "Lower",
            peerName = "Higher",
            id = "blend",
            isMutualSync = false,
        )
        assertEquals(1, playlist.tracks.count { it.title == "HUMBLE." })
        assertEquals(listOf("HUMBLE.", "Money Trees"), playlist.tracks.map { it.title })
        assertEquals(BlendContributor.BOTH, playlist.tracks.first().contributor)
        // The row kept is the lower profile's, and its id with it.
        assertEquals("audioId", playlist.tracks.first().videoId)
    }

    @Test
    fun `the built playlist is the same from either side`() {
        val lower = profile(
            "aaa", "Lower",
            listOf("Pop" to 60, "Jazz" to 40),
            listOf("Artist A", "Artist B"),
            listOf(song("v1", "One", "Artist A"), song("v2", "Two", "Artist B")),
        )
        val higher = profile(
            "bbb", "Higher",
            listOf("Pop" to 80, "Metal" to 20),
            listOf("Artist B"),
            listOf(song("v2", "Two", "Artist B"), song("v3", "Three", "Artist C")),
        )
        val mine = BlendTaste.blend(lower, higher, "aaa", "Lower", "Higher", "blend", false)
        val theirs = BlendTaste.blend(lower, higher, "bbb", "Higher", "Lower", "blend", false)

        assertEquals(mine.tracks.map { it.videoId }, theirs.tracks.map { it.videoId })
        assertEquals(mine.tasteMatchPercent, theirs.tasteMatchPercent)
        assertEquals(mine.sharedGenres, theirs.sharedGenres)
        // Only who owns a row differs, and it is the mirror of the other side.
        mine.tracks.zip(theirs.tracks).forEach { (one, other) ->
            assertEquals(one.title, other.title)
            assertEquals(one.contributor.mirror(), other.contributor)
        }
    }

    private fun BlendContributor.mirror(): BlendContributor = when (this) {
        BlendContributor.SELF -> BlendContributor.PEER
        BlendContributor.PEER -> BlendContributor.SELF
        BlendContributor.BOTH -> BlendContributor.BOTH
    }
}
