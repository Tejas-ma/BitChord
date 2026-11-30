package com.music.bitchord.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The app's own copy, in whichever language is in force.
 *
 * The catalogues are Android's own, copied in at build time from its `res` values folders,
 * so a translation written once is read by both targets and desktop never drifts into its own
 * wording for a string Android already has.
 *
 * A key with no translation in the chosen language falls back to English rather than showing the
 * key: a half-translated locale should read as mostly-English, not as a debug build.
 */
object DesktopStrings {

    /**
     * The languages there are catalogues for, by IETF tag, in the order the
     * picker shows them: the ones most people reach for first, then the rest by
     * English name. Android ships every catalogue and they are copied in beside
     * these, so the two lists hold the same languages in the same order.
     */
    val available: List<DesktopLanguage> = listOf(
        DesktopLanguage("", "System default"),
        // Tier 1.
        DesktopLanguage("en", "English"),
        DesktopLanguage("en-IN", "English (India)"),
        DesktopLanguage("en-GB", "English (UK)"),
        DesktopLanguage("hi", "हिन्दी"),
        DesktopLanguage("bn", "বাংলা"),
        DesktopLanguage("mr", "मराठी"),
        DesktopLanguage("te", "తెలుగు"),
        DesktopLanguage("ta", "தமிழ்"),
        DesktopLanguage("gu", "ગુજરાતી"),
        DesktopLanguage("ur", "اردو"),
        DesktopLanguage("kn", "ಕನ್ನಡ"),
        DesktopLanguage("ml", "മലയാളം"),
        DesktopLanguage("pa", "ਪੰਜਾਬੀ"),
        DesktopLanguage("or", "ଓଡ଼ିଆ"),
        DesktopLanguage("as", "অসমীয়া"),
        DesktopLanguage("es", "Español"),
        DesktopLanguage("es-419", "Español (Latinoamérica)"),
        DesktopLanguage("pt", "Português"),
        DesktopLanguage("pt-BR", "Português (Brasil)"),
        DesktopLanguage("fr", "Français"),
        DesktopLanguage("de", "Deutsch"),
        DesktopLanguage("ar", "العربية"),
        DesktopLanguage("ru", "Русский"),
        DesktopLanguage("ja", "日本語"),
        DesktopLanguage("ko", "한국어"),
        DesktopLanguage("zh-Hans", "简体中文"),
        DesktopLanguage("zh-Hant", "繁體中文"),
        DesktopLanguage("id", "Bahasa Indonesia"),
        DesktopLanguage("fil", "Filipino"),
        DesktopLanguage("vi", "Tiếng Việt"),
        DesktopLanguage("th", "ไทย"),
        DesktopLanguage("tr", "Türkçe"),
        DesktopLanguage("it", "Italiano"),
        DesktopLanguage("pl", "Polski"),
        // Tier 2, the rest of the Indian regional languages (Batch 1).
        DesktopLanguage("bho", "भोजपुरी"),
        DesktopLanguage("brx", "बड़ो"),
        DesktopLanguage("doi", "डोगरी"),
        DesktopLanguage("kok", "कोंकणी"),
        DesktopLanguage("ks", "کٲشُر"),
        DesktopLanguage("mai", "मैथिली"),
        DesktopLanguage("mni", "মৈতৈলোন্"),
        DesktopLanguage("ne", "नेपाली"),
        DesktopLanguage("sa", "संस्कृतम्"),
        DesktopLanguage("sat", "ᱥᱟᱱᱛᱟᱲᱤ"),
        DesktopLanguage("sd", "سنڌي"),
        // Tier 2, the remaining global locales (Batch 2), by English name.
        DesktopLanguage("af", "Afrikaans"),
        DesktopLanguage("am", "አማርኛ"),
        DesktopLanguage("az", "Azərbaycanca"),
        DesktopLanguage("be", "Беларуская"),
        DesktopLanguage("bg", "Български"),
        DesktopLanguage("bs", "Bosanski"),
        DesktopLanguage("ca", "Català"),
        DesktopLanguage("cs", "Čeština"),
        DesktopLanguage("da", "Dansk"),
        DesktopLanguage("nl", "Nederlands"),
        DesktopLanguage("et", "Eesti"),
        DesktopLanguage("eu", "Euskara"),
        DesktopLanguage("fa", "فارسی"),
        DesktopLanguage("fi", "Suomi"),
        DesktopLanguage("fr-CA", "Français (Canada)"),
        DesktopLanguage("gl", "Galego"),
        DesktopLanguage("ka", "ქართული"),
        DesktopLanguage("el", "Ελληνικά"),
        DesktopLanguage("he", "עברית"),
        DesktopLanguage("hr", "Hrvatski"),
        DesktopLanguage("hu", "Magyar"),
        DesktopLanguage("hy", "Հայերեն"),
        DesktopLanguage("is", "Íslenska"),
        DesktopLanguage("kk", "Қазақша"),
        DesktopLanguage("km", "ខ្មែរ"),
        DesktopLanguage("ky", "Кыргызча"),
        DesktopLanguage("lo", "ລາວ"),
        DesktopLanguage("lt", "Lietuvių"),
        DesktopLanguage("lv", "Latviešu"),
        DesktopLanguage("mk", "Македонски"),
        DesktopLanguage("mn", "Монгол"),
        DesktopLanguage("ms", "Bahasa Melayu"),
        DesktopLanguage("my", "မြန်မာ"),
        DesktopLanguage("nb", "Norsk bokmål"),
        DesktopLanguage("pt-PT", "Português (Portugal)"),
        DesktopLanguage("ro", "Română"),
        DesktopLanguage("si", "සිංහල"),
        DesktopLanguage("sk", "Slovenčina"),
        DesktopLanguage("sl", "Slovenščina"),
        DesktopLanguage("sq", "Shqip"),
        DesktopLanguage("sr", "Српски"),
        DesktopLanguage("es-US", "Español (EE. UU.)"),
        DesktopLanguage("sw", "Kiswahili"),
        DesktopLanguage("uk", "Українська"),
        DesktopLanguage("uz", "Oʻzbekcha"),
        DesktopLanguage("zu", "isiZulu"),
    )

    /** The languages written right to left, by base tag. */
    private val RIGHT_TO_LEFT = setOf("ar", "fa", "he", "ur", "ks", "sd", "yi", "ug")

    /**
     * Whether the UI has to lay out right to left.
     *
     * Compose for Desktop seeds its layout direction from the JVM's default
     * locale, which is not the language chosen here -- picking Arabic has to
     * mirror the window without a restart, so the root reads this instead.
     */
    fun isRightToLeft(tag: String = resolvedTag()): Boolean =
        tag.substringBefore('-').lowercase(Locale.ROOT) in RIGHT_TO_LEFT

    private val english: Map<String, String> by lazy { catalogue("en") }

    @Volatile
    private var current: Map<String, String> = emptyMap()

    private val _language = MutableStateFlow(DesktopPersistence().string(KEY_LANGUAGE))

    /** The stored choice: a tag, or blank for the system's own language. */
    val language: StateFlow<String> = _language

    init {
        current = catalogue(resolvedTag())
    }

    /** Which catalogue is actually in use, after the system default is resolved. */
    fun resolvedTag(): String {
        val chosen = _language.value
        // Migrate legacy single "zh" (Simplified) to explicit script tag.
        if (chosen.isNotBlank()) {
            if (chosen == "zh") return "zh-Hans"
            if (available.any { it.tag.equals(chosen, ignoreCase = true) }) return chosen
            return com.music.bitchord.data.LocaleTags.normalizePickerTag(chosen)
        }
        val system = com.music.bitchord.data.LocaleTags.normalizePickerTag(
            Locale.getDefault().toLanguageTag(),
        )
        return if (available.any { it.tag.equals(system, ignoreCase = true) }) system else "en"
    }

    /**
     * One language, both layers.
     *
     * `<tag>.xml` is Android's own catalogue, copied in at build time. `desktop-<tag>.xml` holds
     * the copy only this target has — its window chrome, the source editor, output precision — and
     * is laid over the top, so a desktop key never collides with an Android one.
     *
     * zh-Hant/zh-Hans fall back to legacy "zh" files so old installs keep
     * working while the script-tagged catalogues roll out.
     */
    private fun catalogue(tag: String): Map<String, String> = when (tag) {
        "zh-Hant" ->
            load("zh-Hant").ifEmpty { load("zh") } +
                load("desktop-zh-Hant").ifEmpty { load("desktop-zh") }
        "zh-Hans" ->
            load("zh-Hans").ifEmpty { load("zh") } +
                load("desktop-zh-Hans").ifEmpty { load("desktop-zh") }
        else -> load(tag) + load("desktop-$tag")
    }

    fun setLanguage(tag: String) {
        DesktopPersistence().saveString(KEY_LANGUAGE, tag)
        _language.value = tag
        current = catalogue(resolvedTag())
    }

    /** The label shown for the stored choice. */
    fun languageLabel(): String =
        available.firstOrNull { it.tag == _language.value }?.label ?: "System default"

    /**
     * The string for [key], or [fallback] when no catalogue has one.
     *
     * The fallback is the English text the call site would otherwise have held literally, so an
     * untranslated key still reads as the sentence it was written as.
     */
    operator fun get(key: String, fallback: String = key): String =
        current[key] ?: english[key] ?: fallback

    /** As [get], with Android's `%1$s`-style positional arguments filled in. */
    fun format(key: String, vararg arguments: Any?, fallback: String = key): String =
        runCatching { String.format(get(key, fallback), *arguments) }.getOrDefault(get(key, fallback))

    private fun load(tag: String): Map<String, String> = runCatching {
        val stream = DesktopStrings::class.java.getResourceAsStream("/strings/$tag.xml")
            ?: return@runCatching emptyMap()
        val document = stream.use {
            DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = false }
                .newDocumentBuilder()
                .parse(it)
        }
        val nodes = document.getElementsByTagName("string")
        buildMap {
            for (index in 0 until nodes.length) {
                val node = nodes.item(index)
                val name = node.attributes?.getNamedItem("name")?.nodeValue ?: continue
                put(name, unescape(node.textContent.orEmpty()))
            }
        }
    }.getOrDefault(emptyMap())

    /**
     * A catalogue value as the UI should read it.
     *
     * Android escapes an apostrophe for its own resource parser, and a `\uXXXX` can survive a
     * round trip out of source into a catalogue — either of which would otherwise be drawn
     * literally, which is how "Don't" once reached the screen as "Don\u2019t".
     */
    internal fun unescape(raw: String): String {
        val decoded = UNICODE_ESCAPE.replace(raw) { it.groupValues[1].toInt(16).toChar().toString() }
        return decoded.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n")
    }

    private val UNICODE_ESCAPE = Regex("""\\u([0-9a-fA-F]{4})""")

    internal const val KEY_LANGUAGE = "app_language"
}

/** One entry in the language picker. */
data class DesktopLanguage(val tag: String, val label: String)
