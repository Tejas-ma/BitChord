package com.music.bitchord

import com.music.bitchord.ui.components.SUPPORTED_LANGUAGES
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every language the app offers must translate every key in values/strings.xml. A missing key
 * doesn't crash, it silently falls back to English mid-screen, so this catches it at test time.
 */
@RunWith(Parameterized::class)
class LocaleStringsTest(private val tag: String) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun locales(): List<String> = SUPPORTED_LANGUAGES.map { it.tag }
            .filter { it != "en" && it != "morse" && it != "binary" }

        internal val resDir: File by lazy {
            val projectRoot = File(".").canonicalFile
            if (File(projectRoot, "app/src/main/res").exists()) {
                File(projectRoot, "app/src/main/res")
            } else {
                File(projectRoot, "src/main/res")
            }
        }

        internal fun parse(file: File): Document =
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

        /** Keys that need translating: `translatable="false"` entries are excluded. */
        internal fun translatableKeys(doc: Document): Set<String> {
            val keys = mutableSetOf<String>()
            for (tagName in listOf("string", "plurals", "string-array")) {
                val nodes = doc.getElementsByTagName(tagName)
                for (i in 0 until nodes.length) {
                    val element = nodes.item(i) as Element
                    if (element.getAttribute("translatable") == "false") continue
                    val name = element.getAttribute("name")
                    if (name.isNotEmpty()) keys.add(name)
                }
            }
            return keys
        }

        internal val baseKeys: Set<String> by lazy {
            translatableKeys(parse(File(resDir, "values/strings.xml")))
        }

        /**
         * App language tags are BCP-47 (`zh-CN` / `zh-TW`) while Android
         * resource directories use `-r` regions (`values-zh`, `values-zh-rTW`).
         * Mirrors what Android resolves at runtime: Simplified is the bare
         * `zh` catalogue, Traditional is `zh-rTW`.
         */
        internal fun tagToQualifier(tag: String): String = when (tag) {
            "zh-CN" -> "zh"
            "zh-TW" -> "zh-rTW"
            else -> if ('-' in tag) {
                val language = tag.substringBefore('-')
                val region = tag.substringAfter('-')
                // A numeric region (es-419) has no legacy `-r` form, so it is a
                // BCP-47 qualifier; a two-letter one uses `values-en-rGB`.
                if (region.all(Char::isDigit)) "b+$language+$region" else "$language-r$region"
            } else {
                tag
            }
        }
    }

    @Test
    fun strings_containsAllBaseKeys() {
        val qualifier = tagToQualifier(tag)
        val localeFile = File(resDir, "values-$qualifier/strings.xml")
        assertTrue("values-$qualifier/strings.xml must exist (for language tag $tag)", localeFile.exists())

        val missingKeys = baseKeys - translatableKeys(parse(localeFile))
        assertTrue(
            "values-$qualifier/strings.xml (language $tag) is missing ${missingKeys.size} keys from values/strings.xml: $missingKeys",
            missingKeys.isEmpty(),
        )
    }
}

/**
 * The same completeness check, over every translated catalogue on disk rather
 * than only the languages the picker offers.
 *
 * `values-zh-rHK` and `values-b+zh+Hant` are what Android resolves for a device
 * set to those locales, but neither is in [SUPPORTED_LANGUAGES], so the
 * parameterised test above never read them — and both were six keys short,
 * which is a Hong Kong or Traditional-Chinese device seeing those settings fall
 * back to a different script mid-screen. Walking the directories keeps a future
 * catalogue from shipping half translated the same way.
 */
class AllLocaleCataloguesTest {

    @Test
    fun everyTranslatedCatalogueHasAllBaseKeys() {
        val resDir = LocaleStringsTest.resDir
        val catalogues = resDir.listFiles { file ->
            file.isDirectory && file.name.startsWith("values-") && File(file, "strings.xml").isFile
        }.orEmpty().sortedBy { it.name }

        assertTrue("no translated catalogues found under $resDir", catalogues.isNotEmpty())

        val incomplete = catalogues.mapNotNull { dir ->
            val missing = LocaleStringsTest.baseKeys -
                LocaleStringsTest.translatableKeys(LocaleStringsTest.parse(File(dir, "strings.xml")))
            if (missing.isEmpty()) null else "${dir.name}: ${missing.sorted()}"
        }
        assertTrue(
            "translated catalogues are missing keys from values/strings.xml:\n${incomplete.joinToString("\n")}",
            incomplete.isEmpty(),
        )
    }
}

/**
 * Cross-module guard: translated catalogues in every UI module must carry every
 * base key, and none may be mostly a copy of the English source. The English
 * regional catalogues (`en-GB`, `en-IN`) are allowed to match English.
 */
class AllUiCataloguesTest {

    private data class Catalogue(val module: String, val qualifier: String, val file: File)

    private val englishRegional = setOf("en-rGB", "en-rIN")

    private fun moduleDirs(): Map<String, File> {
        val repoRoot = LocaleStringsTest.resDir.parentFile.parentFile.parentFile.parentFile
        return linkedMapOf(
            "app" to File(repoRoot, "app/src/main/res"),
            "sharedUi" to File(repoRoot, "sharedUi/src/commonMain/composeResources"),
            "desktopUi" to File(repoRoot, "desktopUi/src/commonMain/composeResources"),
            "commonUi" to File(repoRoot, "commonUi/src/commonMain/composeResources"),
        ).filterValues { File(it, "values/strings.xml").isFile }
    }

    private fun catalogues(): List<Catalogue> = moduleDirs().flatMap { (module, dir) ->
        dir.listFiles { file ->
            file.isDirectory && file.name.startsWith("values-") && File(file, "strings.xml").isFile
        }.orEmpty().sortedBy { it.name }.map { dir ->
            Catalogue(module, dir.name.removePrefix("values-"), File(dir, "strings.xml"))
        }
    }

    @Test
    fun everyTranslatedCatalogueHasEveryBaseKeyInEveryModule() {
        val problems = moduleDirs().flatMap { (module, dir) ->
            val baseKeys = LocaleStringsTest.translatableKeys(
                LocaleStringsTest.parse(File(dir, "values/strings.xml")),
            )
            catalogues().filter { it.module == module }.mapNotNull { catalogue ->
                val missing = baseKeys - LocaleStringsTest.translatableKeys(LocaleStringsTest.parse(catalogue.file))
                if (missing.isEmpty()) null
                else "$module values-${catalogue.qualifier}: ${missing.sorted()}"
            }
        }
        assertTrue("catalogues missing keys:\n${problems.joinToString("\n")}", problems.isEmpty())
    }

    @Test
    fun noCatalogueIsMostlyEnglish() {
        val mostlyEnglish = mutableListOf<String>()
        for ((module, dir) in moduleDirs()) {
            val baseDoc = LocaleStringsTest.parse(File(dir, "values/strings.xml"))
            val baseStrings = LinkedHashMap<String, String>()
            val nodes = baseDoc.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                if (el.getAttribute("translatable") == "false") continue
                val name = el.getAttribute("name")
                if (name.isNotEmpty()) baseStrings[name] = el.textContent.trim()
            }
            if (baseStrings.size < 20) continue // e.g. commonUi only has 3 shared strings
            for (catalogue in catalogues().filter { it.module == module && it.qualifier !in englishRegional }) {
                val doc = LocaleStringsTest.parse(catalogue.file)
                val localeStrings = HashMap<String, String>()
                val localeNodes = doc.getElementsByTagName("string")
                for (i in 0 until localeNodes.length) {
                    val el = localeNodes.item(i) as Element
                    if (el.getAttribute("translatable") == "false") continue
                    val name = el.getAttribute("name")
                    if (name.isNotEmpty()) localeStrings[name] = el.textContent.trim()
                }
                val compared = baseStrings.keys.count { localeStrings.containsKey(it) }
                if (compared == 0) continue
                val same = baseStrings.keys.count { key ->
                    val english = baseStrings[key] ?: ""
                    english.isNotEmpty() && localeStrings[key] == english
                }
                val ratio = same.toDouble() / baseStrings.size
                if (ratio > 0.40) {
                    mostlyEnglish += "$module values-${catalogue.qualifier}: " +
                        "${(ratio * 100).toInt()}% English ($same/${baseStrings.size})"
                }
            }
        }
        assertTrue(
            "catalogues are mostly English and need translation:\n${mostlyEnglish.joinToString("\n")}",
            mostlyEnglish.isEmpty(),
        )
    }
}
