package com.music.bitchord.data.listentogether.resume

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ResumePackageGuardTest {
    private val packages = listOf(
        "com/music/bitchord/data/listentogether/resume",
        "com/music/bitchord/data/listentogether/latency",
    )

    private fun directories(kind: String): List<File> = packages.mapNotNull { pkg ->
        listOf(
            File("src/$kind/java/$pkg"),
            File("app/src/$kind/java/$pkg"),
            File("../app/src/$kind/java/$pkg"),
        ).firstOrNull { it.isDirectory }
    }

    @Test
    fun `new resume and latency packages have no android logging or printing`() {
        val mainDirs = directories("main")
        assertEquals(2, mainDirs.size)
        val testDirs = directories("test")
        val files = mainDirs.flatMap { it.listFiles { f -> f.extension == "kt" }.orEmpty().toList() } +
            testDirs.flatMap { it.listFiles { f -> f.extension == "kt" }.orEmpty().toList() }
                .filterNot { it.name == "ResumePackageGuardTest.kt" }
        assertTrue("no source files found", files.isNotEmpty())
        for (file in files) {
            val text = file.readText()
            assertFalse("${file.name} uses android", text.contains("android."))
            assertFalse("${file.name} prints", text.contains("println("))
            assertFalse("${file.name} logs with Log.", text.contains("Log."))
            assertFalse("${file.name} logs with Timber", text.contains("Timber"))
        }
    }
}
