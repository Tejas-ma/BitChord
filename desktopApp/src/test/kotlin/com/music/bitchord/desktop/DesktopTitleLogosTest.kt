package com.music.bitchord.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopTitleLogosTest {

    @Test
    fun `a playlist page id and its model id share one key`() {
        assertEquals("PLabc", DesktopTitleLogos.keyFor("VLPLabc"))
        assertEquals("PLabc", DesktopTitleLogos.keyFor("local:playlist:PLabc"))
        // An album's browse id is already its own key.
        assertEquals("MPREb_123", DesktopTitleLogos.keyFor("MPREb_123"))
    }

    @Test
    fun `a file name is legal on every target`() {
        assertEquals("album_MPREb_1.png", DesktopTitleLogos.logoFileNameFor("album:MPREb_1"))
        assertEquals("collection.png", DesktopTitleLogos.logoFileNameFor("   "))
        assertNull(DesktopTitleLogos.logoFor(null))
        assertNull(DesktopTitleLogos.logoFor(""))
    }
}
