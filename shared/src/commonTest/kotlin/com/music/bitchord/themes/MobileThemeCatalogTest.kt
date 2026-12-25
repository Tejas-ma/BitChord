/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.themes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The catalog and the theme files are written by hand in another repository,
 * so every one of these is a state the app has to survive: a broken file must
 * read as "no themes", never as an exception on the screen that opens them.
 */
class MobileThemeCatalogTest {

    private val goodCatalog = """
        {
          "platform": "mobile",
          "themes": [
            { "id": "clay", "name": "Clay", "path": "themes/clay/theme.bitlook" },
            { "id": "", "name": "No id", "path": "themes/x/theme.bitlook" },
            { "id": "nopath", "name": "No path" },
            { "name": "No id at all", "path": "themes/y/theme.bitlook" }
          ]
        }
    """.trimIndent()

    private val theme = """
        {
          "id": "clay", "name": "Clay", "platform": "mobile", "baseMode": "light",
          "surfaces": {
            "background": "#F6EFEA", "surface": "#FFFAF7", "card": "#F2E7E1",
            "onSurface": "#231F20"
          },
          "accents": { "primary": "#FF7A90", "secondary": "#8B7CFF" }
        }
    """.trimIndent()

    @Test
    fun `a broken catalog reads as an empty list`() {
        assertEquals(emptyList(), MobileThemes.parseCatalog("not json at all"))
        assertEquals(emptyList(), MobileThemes.parseCatalog(""))
        assertEquals(emptyList(), MobileThemes.parseCatalog("{ \"themes\": [ }"))
    }

    @Test
    fun `a catalog with no themes reads as an empty list`() {
        assertEquals(emptyList(), MobileThemes.parseCatalog("""{"platform":"mobile"}"""))
        assertEquals(emptyList(), MobileThemes.parseCatalog("""{"platform":"mobile","themes":[]}"""))
    }

    @Test
    fun `another platform's catalog reads as an empty list`() {
        val desktop = """{"platform":"desktop","themes":[{"id":"a","path":"a"}]}"""
        assertEquals(emptyList(), MobileThemes.parseCatalog(desktop))

        val android = """{"platform":"android","themes":[{"id":"a","path":"a"}]}"""
        assertEquals(emptyList(), MobileThemes.parseCatalog(android))
    }

    @Test
    fun `entries without an id or a path are skipped and the rest are kept`() {
        val entries = MobileThemes.parseCatalog(goodCatalog)

        assertEquals(1, entries.size)
        assertEquals("clay", entries.first().id)
        assertEquals("themes/clay/theme.bitlook", entries.first().path)
    }

    @Test
    fun `a name that is missing falls back to the id`() {
        val text = """{"platform":"mobile","themes":[{"id":"x","path":"p"}]}"""
        assertEquals("x", MobileThemes.parseCatalog(text).single().name)
    }

    @Test
    fun `another platform's theme file is refused`() {
        val desktop = theme.replace("\"mobile\"", "\"desktop\"")
        assertNull(MobileThemes.parse(desktop))
        assertNull(MobileThemes.parse(theme.replace("\"mobile\"", "\"ios\"")))
    }

    @Test
    fun `a broken theme file is refused`() {
        assertNull(MobileThemes.parse("{"))
        assertNull(MobileThemes.parse(""))
        assertNull(MobileThemes.parse("""{"platform":"mobile"}"""))
    }

    @Test
    fun `a theme with no readable text colour is refused`() {
        val noSurfaces = """{"platform":"mobile","accents":{"primary":"#fff"}}"""
        assertNull(MobileThemes.parse(noSurfaces))
    }

    @Test
    fun `a valid theme still parses`() {
        val tokens = MobileThemes.parse(theme)

        assertNotNull(tokens)
        assertEquals("Clay", tokens.name)
        assertEquals(ThemeBaseMode.LIGHT, tokens.baseMode)
        assertEquals(0xFFF6EFEAL, tokens.background)
    }

    @Test
    fun `unreadable text on the same surface is snapped to a readable colour`() {
        val tokens = MobileThemes.parse(theme)!!.copy(
            onSurface = 0xFFF6EFEAL,
            background = 0xFFF6EFEAL,
            surface = 0xFFF6EFEAL,
            card = 0xFFF6EFEAL,
        )
        val fixed = MobileThemes.enforceReadableText(tokens)

        assertTrue(MobileThemes.isReadableText(fixed.onSurface, fixed.background))
    }

    @Test
    fun `random bytes never throw`() {
        val noise = (0..255).joinToString("") { it.toChar().toString() }
        assertEquals(emptyList(), MobileThemes.parseCatalog(noise))
        assertNull(MobileThemes.parse(noise))
    }
}
