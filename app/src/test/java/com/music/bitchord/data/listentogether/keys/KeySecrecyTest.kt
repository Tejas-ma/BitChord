/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.keys

import com.music.bitchord.data.listentogether.crypto.ChatVectorFixture
import com.music.bitchord.data.listentogether.crypto.RoomKey
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeySecrecyTest {

    private val keyText = ChatVectorFixture.KEY
    private val key = RoomKey.fromBase64Url(keyText)!!

    @Test
    fun `toString of new types prints no key material`() {
        val storage = InMemoryRoomKeyStorage()
        storage.put("https://s.example", "ABC123", key, 1_000L)
        val values = listOf(
            storage.toString(),
            storage.entryNames().toString(),
            RoomKeyFormat.entryName("https://s.example", "ABC123"),
            RoomKeyFormat.decode(RoomKeyFormat.encode(key, 1_000L)).toString(),
        )
        for (value in values) {
            assertFalse(value.contains(keyText))
            assertFalse(value.contains(keyText.take(8)))
        }
        assertFalse(
            RoomKeyManager(
                storage = storage,
                nowMs = { 1_000L },
                publicInviteBase = { "https://invites.example/invite" },
            ).toString().contains(keyText.take(8)),
        )
    }

    @Test
    fun `keys package except EncryptedRoomKeyStorage has no android imports or logging`() {
        val relative = "com/music/bitchord/data/listentogether/keys"
        val candidates = listOf(
            File("src/main/java/$relative"),
            File("app/src/main/java/$relative"),
            File("../app/src/main/java/$relative"),
            File("src/main/kotlin/$relative"),
        )
        val directory = candidates.firstOrNull { it.isDirectory }
        assertTrue("keys source directory not found", directory != null)
        val files = directory!!.listFiles { file ->
            file.extension == "kt" && file.name != "EncryptedRoomKeyStorage.kt"
        }.orEmpty()
        assertTrue("no keys source files found", files.isNotEmpty())
        val forbidden = listOf(
            "import android.",
            "android.",
            "println",
            "printStackTrace",
            "System.out",
            "System.err",
            "Log.",
            "Timber",
            "https://",
            "kushagrasingh",
        )
        for (file in files) {
            val text = file.readText()
            for (token in forbidden) {
                assertFalse("${file.name} contains forbidden token $token", text.contains(token))
            }
        }
    }
}
