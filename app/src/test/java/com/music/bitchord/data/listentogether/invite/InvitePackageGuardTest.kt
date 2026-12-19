/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.invite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InvitePackageGuardTest {

    private val relativePackage =
        "com/music/bitchord/data/listentogether/invite"

    private val candidates = listOf(
        File("src/main/java/$relativePackage"),
        File("app/src/main/java/$relativePackage"),
        File("../app/src/main/java/$relativePackage"),
        File("src/main/kotlin/$relativePackage"),
    )

    @Test
    fun `invite package imports and uses no android APIs`() {
        val directory = candidates.firstOrNull { it.isDirectory }
        assertTrue("invite source directory not found", directory != null)
        val files = directory!!.listFiles { file -> file.extension == "kt" }.orEmpty()
        assertTrue("no source files found", files.isNotEmpty())
        for (file in files) {
            val text = file.readText()
            assertFalse("${file.name} mentions android.", text.contains("android."))
        }
    }

    @Test
    fun `invite package does not hard code a public host`() {
        val directory = candidates.firstOrNull { it.isDirectory }!!
        val files = directory.listFiles { file -> file.extension == "kt" }.orEmpty()
        for (file in files) {
            val text = file.readText()
            assertFalse(
                "${file.name} hard codes the public host",
                text.contains("bitchord.kushagrasingh.in"),
            )
        }
    }
}
