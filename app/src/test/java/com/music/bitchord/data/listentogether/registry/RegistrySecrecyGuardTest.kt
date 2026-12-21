package com.music.bitchord.data.listentogether.registry

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistrySecrecyGuardTest {
    private val pkg = "com/music/bitchord/data/listentogether/registry"

    private fun directories(kind: String): List<File> = listOf(
        File("src/$kind/java/$pkg"),
        File("app/src/$kind/java/$pkg"),
        File("../app/src/$kind/java/$pkg"),
    ).firstOrNull { it.isDirectory }?.let { listOf(it) }.orEmpty()

    @Test
    fun `registry package has no android imports outside the one storage class`() {
        val mainDirs = directories("main")
        assertEquals(1, mainDirs.size)
        val testDirs = directories("test")
        assertEquals(1, testDirs.size)
        val mainFiles = mainDirs.flatMap { it.listFiles { f -> f.extension == "kt" }.orEmpty().toList() }
        val testFiles = testDirs.flatMap { it.listFiles { f -> f.extension == "kt" }.orEmpty().toList() }
            .filterNot { it.name == "RegistrySecrecyGuardTest.kt" }
        assertTrue(mainFiles.isNotEmpty())
        for (file in mainFiles) {
            val text = file.readText()
            if (file.name != "AndroidRegistryCacheStore.kt") {
                assertFalse("${file.name} imports android", text.contains("import android."))
            }
            assertFalse("${file.name} prints", text.contains("println("))
            assertFalse("${file.name} logs with Log.", text.contains("Log."))
            assertFalse("${file.name} logs with Timber", text.contains("Timber"))
        }
        for (file in testFiles) {
            val text = file.readText()
            assertFalse("${file.name} uses android", text.contains("import android."))
            assertFalse("${file.name} prints", text.contains("println("))
            assertFalse("${file.name} logs with Log.", text.contains("Log."))
            assertFalse("${file.name} logs with Timber", text.contains("Timber"))
        }
    }

    @Test
    fun `registry main sources contain no URL or key literal`() {
        val mainDirs = directories("main")
        assertEquals(1, mainDirs.size)
        val urlRegex = Regex("https?://[A-Za-z0-9]")
        val keyRegex = Regex("[A-Za-z0-9+/]{80,}={0,2}")
        val files = mainDirs.flatMap { it.listFiles { f -> f.extension == "kt" }.orEmpty().toList() }
        assertTrue(files.isNotEmpty())
        for (file in files) {
            // The owner approved one public registry URL and public signing key;
            // RegistryDefaults.kt is the only file allowed to hold them.
            if (file.name == "RegistryDefaults.kt") continue
            val text = file.readText()
            assertFalse("${file.name} has a URL literal", urlRegex.containsMatchIn(text))
            assertFalse("${file.name} has a key literal", keyRegex.containsMatchIn(text))
        }
    }
}
