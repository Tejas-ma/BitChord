/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.notify

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source guards for the notify package: the rules the compiler cannot state.
 */
class ChatNotifySourceGuardTest {

    private val androidFiles = setOf("ChatNotifier.kt", "ChatNotificationPrefs.kt")

    private fun packageDir(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val candidate = File(
                dir,
                "app/src/main/java/com/music/bitchord/data/listentogether/notify",
            )
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile
        }
        error("notify package not found from ${File("").absolutePath}")
    }

    private fun sources(): List<File> =
        packageDir().listFiles { file -> file.extension == "kt" }?.sortedBy { it.name }.orEmpty()

    @Test
    fun `the package holds exactly these four files`() {
        assertEquals(
            androidFiles + setOf("ChatUnreadTracker.kt", "ChatNotificationPresenter.kt"),
            sources().map { it.name }.toSet(),
        )
    }

    @Test
    fun `only the notifier and the preferences import platform code`() {
        sources().forEach { file ->
            val text = file.readText()
            val imports = text.lineSequence()
                .filter { it.startsWith("import ") }
                .any { it.startsWith("import android.") || it.startsWith("import androidx.") }
            if (file.name in androidFiles) {
                assertTrue("${file.name} should import a platform API", imports)
            } else {
                assertFalse("${file.name} must stay pure Kotlin", imports)
            }
        }
    }

    @Test
    fun `nothing in the package logs or prints`() {
        sources().forEach { file ->
            val text = file.readText()
            assertFalse("${file.name} prints", text.contains("println("))
            assertFalse("${file.name} logs", text.contains("Log."))
            assertFalse("${file.name} logs", text.contains("Timber."))
            assertFalse("${file.name} logs", text.contains("System.out"))
        }
    }

    @Test
    fun `no message text is ever persisted`() {
        sources().forEach { file ->
            val text = file.readText()
            assertFalse("${file.name} writes a string to prefs", text.contains("putString("))
            assertFalse("${file.name} writes a file", text.contains("FileOutputStream"))
            assertFalse("${file.name} writes a file", text.contains("writeText("))
        }
    }

    @Test
    fun `the preferences file stores two booleans and nothing else`() {
        val prefs = File(packageDir(), "ChatNotificationPrefs.kt").readText()

        assertTrue(prefs.contains("putBoolean"))
        assertEquals(
            2,
            Regex("putBoolean\\(").findAll(prefs).count(),
        )
        assertTrue(prefs.contains("bitchord_listen_together"))
        assertFalse(prefs.contains("putString"))
    }
}
