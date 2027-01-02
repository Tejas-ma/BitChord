package com.music.bitchord

import com.music.bitchord.data.AppUpdateChecker
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateAssetSelectionTest {

    private val release = Json.parseToJsonElement(
        """
        {"assets":[
          {"name":"BitChord-1.14.0-android.apk","browser_download_url":"https://x/universal","state":"uploaded","digest":"sha256:${"a".repeat(64)}","size":100},
          {"name":"BitChord-1.14.0-android-arm64-v8a.apk","browser_download_url":"https://x/arm64","state":"uploaded","digest":"sha256:${"b".repeat(64)}","size":70},
          {"name":"BitChord-1.14.0-android-armeabi-v7a.apk","browser_download_url":"https://x/arm","state":"uploaded","digest":"sha256:${"c".repeat(64)}","size":60},
          {"name":"BitChord-1.14.0-android-x86_64.apk","browser_download_url":"https://x/x64","state":"uploaded","digest":"sha256:${"e".repeat(64)}","size":65},
          {"name":"BitChordTV-1.14.0.apk","browser_download_url":"https://x/tv","state":"uploaded","digest":"sha256:${"d".repeat(64)}","size":90},
          {"name":"BitChord-1.14.0-android-wear.apk","browser_download_url":"https://x/wear","state":"uploaded","digest":"sha256:${"f".repeat(64)}","size":40}
        ]}
        """.trimIndent(),
    ).jsonObject

    @Test
    fun `arm64 picks the arm64 split from release workflow names`() {
        val asset = AppUpdateChecker.selectUpdateApk(
            release,
            listOf("arm64-v8a", "armeabi-v7a", "armeabi"),
            "BitChord-",
        )
        assertEquals("BitChord-1.14.0-android-arm64-v8a.apk", asset?.name)
        assertEquals("https://x/arm64", asset?.url)
        assertEquals("b".repeat(64), asset?.sha256)
        assertEquals(70L, asset?.size)
    }

    @Test
    fun `armv7 picks the armeabi-v7a split`() {
        val asset = AppUpdateChecker.selectUpdateApk(
            release,
            listOf("armeabi-v7a", "armeabi"),
            "BitChord-",
        )
        assertEquals("BitChord-1.14.0-android-armeabi-v7a.apk", asset?.name)
        assertEquals("https://x/arm", asset?.url)
        assertEquals("c".repeat(64), asset?.sha256)
        assertEquals(60L, asset?.size)
    }

    @Test
    fun `x86_64 picks the x86_64 split`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("x86_64", "x86"), "BitChord-")
        assertEquals("BitChord-1.14.0-android-x86_64.apk", asset?.name)
        assertEquals("https://x/x64", asset?.url)
        assertEquals(65L, asset?.size)
    }

    @Test
    fun `the universal APK is the fallback when no ABI matches`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("mips"), "BitChord-")
        assertEquals("BitChord-1.14.0-android.apk", asset?.name)
        assertEquals("https://x/universal", asset?.url)
    }

    @Test
    fun `the TV, Wear and another ABI are never selected`() {
        val onlyOther = Json.parseToJsonElement(
            """
            {"assets":[
              {"name":"BitChord-1.14.0-android-x86_64.apk","browser_download_url":"https://x/x64","state":"uploaded"},
              {"name":"BitChordTV-1.14.0.apk","browser_download_url":"https://x/tv","state":"uploaded"},
              {"name":"BitChord-1.14.0-android-wear.apk","browser_download_url":"https://x/wear","state":"uploaded"},
              {"name":"BitChord-1.14.0.apk","browser_download_url":"https://x/old","state":"uploaded"}
            ]}
            """.trimIndent(),
        ).jsonObject
        assertNull(AppUpdateChecker.selectUpdateApk(onlyOther, listOf("arm64-v8a"), "BitChord-"))
        assertNull(AppUpdateChecker.selectUpdateApk(release, listOf("arm64-v8a"), "NoSuchPrefix-"))
    }

    @Test
    fun `a different or unreadable package is refused, never thrown`() {
        assertEquals(true, AppUpdateChecker.isExpectedPackage("com.music.bitchord", "com.music.bitchord"))
        // A dev build offered the release APK.
        assertEquals(false, AppUpdateChecker.isExpectedPackage("com.music.bitchord", "com.dev.bitchord"))
        assertEquals(false, AppUpdateChecker.isExpectedPackage(null, "com.music.bitchord"))
    }

    @Test
    fun `validation names the specific failure reason`() {
        val good = AppUpdateChecker.ApkMetadata(
            packageName = "com.dev.bitchord",
            signingDigests = setOf("aa"),
            versionCode = 20L,
            nativeAbis = setOf("arm64-v8a"),
        )
        assertNull(
            AppUpdateChecker.validateUpdateApk(good, "com.dev.bitchord", setOf("aa"), 19L, listOf("arm64-v8a")),
        )
        assertTrue(
            AppUpdateChecker.validateUpdateApk(good.copy(packageName = "com.music.bitchord"), "com.dev.bitchord", setOf("aa"), 19L, listOf("arm64-v8a"))
                .orEmpty().contains("is not com.dev.bitchord"),
        )
        assertTrue(
            AppUpdateChecker.validateUpdateApk(good.copy(signingDigests = setOf("bb")), "com.dev.bitchord", setOf("aa"), 19L, listOf("arm64-v8a"))
                .orEmpty().contains("different certificate"),
        )
        assertTrue(
            AppUpdateChecker.validateUpdateApk(good.copy(versionCode = 19L), "com.dev.bitchord", setOf("aa"), 19L, listOf("arm64-v8a"))
                .orEmpty().contains("not newer"),
        )
        assertTrue(
            AppUpdateChecker.validateUpdateApk(good.copy(nativeAbis = setOf("x86_64")), "com.dev.bitchord", setOf("aa"), 19L, listOf("arm64-v8a"))
                .orEmpty().contains("no native libraries"),
        )
    }

    @Test
    fun `update only comes from Tejas-ma BitChord`() {
        assertEquals(listOf("Tejas-ma/BitChord"), AppUpdateChecker.releaseRepos())
    }

    private fun apk(name: String) =
        """{"name":"$name","browser_download_url":"https://x/$name","state":"uploaded"}"""

    private fun releases(vararg assetNames: List<String>) = Json.parseToJsonElement(
        assetNames.joinToString(",", "[", "]") { names -> """{"assets":[${names.joinToString(",") { apk(it) }}]}""" },
    ).jsonArray

    @Test
    fun `TV skips a newer release that has no TV APK`() {
        val update = AppUpdateChecker.findTvUpdate(
            releases(listOf("BitChord-1.14.0-android.apk"), listOf("BitChordTV-v1.11.apk", "BitChordTV-v1.11.apk")),
            listOf("arm64-v8a"),
            "BitChordTV-",
        )
        assertEquals("1.11", update?.version)
        assertEquals("BitChordTV-v1.11.apk", update?.asset?.name)
    }

    @Test
    fun `TV version comes from the file name, not the release order`() {
        val update = AppUpdateChecker.findTvUpdate(
            releases(listOf("BitChordTV-v1.9.apk"), listOf("BitChordTV-v1.10.1_arm64-v8a.apk")),
            listOf("arm64-v8a"),
            "BitChordTV-",
        )
        assertEquals("1.10.1", update?.version)
    }

    @Test
    fun `TV has nothing to offer when no release has a TV APK`() {
        assertNull(AppUpdateChecker.findTvUpdate(releases(listOf("BitChord-1.12.0-android.apk")), emptyList(), "BitChordTV-"))
    }
}
