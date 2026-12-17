package com.music.bitchord.data.listentogether.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RouterPackageGuardTest {
    private val pkg = "com/music/bitchord/data/listentogether/router"

    private fun directories(kind: String): List<File> = listOf(
        File("src/$kind/java/$pkg"),
        File("app/src/$kind/java/$pkg"),
        File("../app/src/$kind/java/$pkg"),
    ).firstOrNull { it.isDirectory }?.let { listOf(it) }.orEmpty()

    @Test
    fun `router package has no android imports logging or printing`() {
        val mainDirs = directories("main")
        assertEquals(1, mainDirs.size)
        val testDirs = directories("test")
        assertEquals(1, testDirs.size)
        val files = mainDirs.flatMap { it.listFiles { f -> f.extension == "kt" }.orEmpty().toList() } +
            testDirs.flatMap { it.listFiles { f -> f.extension == "kt" }.orEmpty().toList() }
                .filterNot { it.name == "RouterPackageGuardTest.kt" }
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
