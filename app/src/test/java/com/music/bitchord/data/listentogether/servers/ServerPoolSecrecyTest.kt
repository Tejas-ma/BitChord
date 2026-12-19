package com.music.bitchord.data.listentogether.servers

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerPoolSecrecyTest {
    @Test
    fun `entry and pool server toString print only the label`() {
        val entry = ServerEntry("id123456", "My server", "https://secret.example", true, false)
        val poolServer = PoolServer(entry, ServerStatus.Up(10L, 1_000L))
        assertFalse(entry.toString().contains("secret.example"))
        assertFalse(poolServer.toString().contains("secret.example"))
        assertTrue(entry.toString().contains("My server"))
        assertTrue(poolServer.toString().contains("My server"))
    }

    @Test
    fun `servers package except prefs stores has no android imports or logging`() {
        val directory = listOf(
            File("src/main/java/com/music/bitchord/data/listentogether/servers"),
            File("app/src/main/java/com/music/bitchord/data/listentogether/servers"),
        ).firstOrNull { it.isDirectory }
        assertTrue("servers source directory not found", directory != null)

        val files = directory!!.listFiles { file -> file.extension == "kt" }
        assertTrue(files != null && files.isNotEmpty())
        for (file in files!!) {
            val text = file.readText()
            val isPrefsFile = file.name == "ServerListStore.kt" || file.name == "PrefsRegistryOverrideStore.kt"
            if (!isPrefsFile) {
                assertFalse("${file.name} imports android", text.contains("import android."))
            } else {
                // Only the prefs stores may use Android; the key server_url must never be touched.
                assertFalse(text.contains("server_url"))
                assertFalse(text.contains("import android.util"))
            }
            assertFalse("${file.name} logs with println", text.contains("println("))
            assertFalse("${file.name} logs with Log.", text.contains("Log."))
            assertFalse("${file.name} logs with Timber", text.contains("Timber"))
        }
    }

    @Test
    fun `new override store file is small and only prefs override class uses android`() {
        val directory = listOf(
            File("src/main/java/com/music/bitchord/data/listentogether/servers"),
            File("app/src/main/java/com/music/bitchord/data/listentogether/servers"),
        ).firstOrNull { it.isDirectory }!!
        val prefs = File(directory, "PrefsRegistryOverrideStore.kt")
        assertTrue(prefs.readText().lines().size < 60)
        val logic = File(directory, "RegistryOverrideStore.kt")
        assertFalse(logic.readText().contains("android"))
    }
}
