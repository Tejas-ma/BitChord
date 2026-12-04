package com.music.bitchord.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * A desktop look, read from a `.bitlook` file.
 *
 * The file is the whole theme: colours, shape, type and — for a Live Theme — the animation
 * that runs behind the pages. Everything has a default, so a hand-written theme only has to
 * name what it changes, and an unknown key from a newer file is ignored rather than rejecting
 * the theme.
 */
@Serializable
internal data class BitLookTheme(
    val id: String,
    val name: String,
    val author: String = "",
    val version: String = "1.0",
    val description: String = "",
    val isDark: Boolean = true,
    val tags: List<String> = emptyList(),
    val source: BitLookSource = BitLookSource.PRELOADED,
    val colors: BitLookColors = BitLookColors(),
    /** 6 = sharp, 14 = standard, 22 = extra round. Accepts `14`, `"14"` and `"14dp"`. */
    @SerialName("cornerRadiusDp")
    @Serializable(with = CornerRadiusSerializer::class)
    val cornerRadiusDp: Int = 14,
    val fontFamily: BitLookFont = BitLookFont.DEFAULT,
    val compactDensity: Boolean = false,
    val live: BitLookLive = BitLookLive(),
) {
    /** The parsed colours, computed once for the lifetime of this theme instance. */
    val palette: BitLookPalette by lazy { BitLookPalette(colors) }

    val cornerRadius: Dp get() = cornerRadiusDp.coerceIn(0, 40).dp

    val isLive: Boolean get() = live.enabled && live.mode != BitLookLiveMode.NONE

    /** The file name this theme is cached under. */
    val fileName: String get() = "${id.bitLookFileId()}.bitlook"
}

internal enum class BitLookSource { PRELOADED, GITHUB, IMPORTED }

internal enum class BitLookFont { DEFAULT, SERIF, MONOSPACE, ROUNDED }

internal enum class BitLookLiveMode { NONE, AURORA_MESH, ALBUM_REACTIVE_GLOW, AMBIENT_PARTICLES }

@Serializable
internal data class BitLookColors(
    val background: String = "#202020",
    val surface: String = "#0D0D0F",
    val surfaceVariant: String = "#1C1C1E",
    val sidebarBackground: String = "#141416",
    val playerBarBackground: String = "#0D0D0F",
    val primaryAccent: String = "#FFFFFF",
    val secondaryAccent: String = "#8E8E93",
    val onBackground: String = "#FFFFFF",
    val onSurface: String = "#FFFFFF",
    val onSurfaceMuted: String = "#8E8E93",
    val hairlineBorder: String = "#2C2C2E",
    val glassTint: String = "#1C1C1E",
    /** 0f–1f; clamped when read. */
    val glassAlpha: Float = 0.4f,
)

@Serializable
internal data class BitLookLive(
    val enabled: Boolean = false,
    val mode: BitLookLiveMode = BitLookLiveMode.NONE,
    /** Hex colours for the animated gradient/glow layers. */
    val colors: List<String> = emptyList(),
    /** 0.5 = half speed, 2 = twice as fast. Clamped when read. */
    val speed: Float = 1f,
    val reactToPlayback: Boolean = true,
) {
    val safeSpeed: Float get() = speed.coerceIn(0.25f, 4f)
}

/** The theme's tokens as Compose colours, with a readable contrast colour for the accent. */
internal class BitLookPalette(colors: BitLookColors) {
    val background: Color = bitLookColor(colors.background, Color(0xFF202020))
    val surface: Color = bitLookColor(colors.surface, Color(0xFF0D0D0F))
    val surfaceVariant: Color = bitLookColor(colors.surfaceVariant, Color(0xFF1C1C1E))
    val sidebarBackground: Color = bitLookColor(colors.sidebarBackground, Color(0xFF141416))
    val playerBarBackground: Color = bitLookColor(colors.playerBarBackground, Color(0xFF0D0D0F))
    val primaryAccent: Color = bitLookColor(colors.primaryAccent, Color.White)
    val secondaryAccent: Color = bitLookColor(colors.secondaryAccent, Color(0xFF8E8E93))
    val onBackground: Color = bitLookColor(colors.onBackground, Color.White)
    val onSurface: Color = bitLookColor(colors.onSurface, Color.White)
    val onSurfaceMuted: Color = bitLookColor(colors.onSurfaceMuted, Color(0xFF8E8E93))
    val hairlineBorder: Color = bitLookColor(colors.hairlineBorder, Color(0xFF2C2C2E))
    val glassTint: Color = bitLookColor(colors.glassTint, Color(0xFF1C1C1E))
    val glassAlpha: Float = colors.glassAlpha.coerceIn(0f, 1f)

    /** Black on a pale accent, white on a dark one. */
    val onAccent: Color = if (primaryAccent.luminance() > 0.55f) Color.Black else Color.White
}

/** Parses `#RRGGBB`, `#AARRGGBB` or a bare six/eight-digit hex string. */
internal fun bitLookColor(value: String, fallback: Color): Color {
    val raw = value.trim().removePrefix("#")
    val parsed = runCatching {
        when (raw.length) {
            6 -> Color(0xFF000000 or raw.toLong(16))
            8 -> Color(raw.toLong(16))
            else -> fallback
        }
    }.getOrDefault(fallback)
    return parsed
}

/** A theme's live layer colours, falling back to its accent when the file names none. */
internal fun BitLookTheme.livePalette(): List<Color> {
    val named = live.colors.mapNotNull { hex ->
        val raw = hex.trim().removePrefix("#")
        if (raw.length == 6 || raw.length == 8) bitLookColor(hex, palette.primaryAccent) else null
    }
    return named.ifEmpty {
        listOf(palette.primaryAccent, palette.secondaryAccent, palette.primaryAccent)
    }
}

/** A stable id for a theme's cache file: letters, digits, dash, underscore. */
internal fun String.bitLookFileId(): String =
    lowercase().map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '-' }
        .joinToString("")
        .trim('-')
        .ifBlank { "theme" }

private object CornerRadiusSerializer : KSerializer<Int> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("cornerRadiusDp", PrimitiveKind.INT)

    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)

    override fun deserialize(decoder: Decoder): Int {
        if (decoder !is JsonDecoder) return decoder.decodeInt()
        val element = decoder.decodeJsonElement()
        if (element !is JsonPrimitive) return 14
        return element.intOrNull
            ?: element.contentOrNull?.removeSuffix("dp")?.trim()?.toFloatOrNull()?.toInt()
            ?: 14
    }
}

internal val BitLookJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
    explicitNulls = false
}

internal fun decodeBitLook(text: String): BitLookTheme =
    BitLookJson.decodeFromString(BitLookTheme.serializer(), text)

/**
 * The eight looks a fresh install ships with: six static, two Live.
 *
 * They are ordinary [BitLookTheme] values rather than files on disk, so they are always
 * available offline and cannot be broken by a hand-edited cache.
 */
internal object BitLookThemes {

    val default: BitLookTheme = BitLookTheme(
        id = "bitchord-dark",
        name = "BitChord Dark",
        author = "BitChord",
        description = "Frosted dark glass with a soft radius — the look the app ships with.",
        isDark = true,
        tags = listOf("dark", "glass", "default"),
        colors = BitLookColors(
            background = "#202020",
            surface = "#0D0D0F",
            surfaceVariant = "#1C1C1E",
            sidebarBackground = "#141416",
            playerBarBackground = "#0D0D0F",
            primaryAccent = "#FFFFFF",
            secondaryAccent = "#8E8E93",
            onBackground = "#FFFFFF",
            onSurface = "#FFFFFF",
            onSurfaceMuted = "#8E8E93",
            hairlineBorder = "#2C2C2E",
            glassTint = "#1C1C1E",
            glassAlpha = 0.40f,
        ),
        cornerRadiusDp = 14,
        fontFamily = BitLookFont.DEFAULT,
    )

    val midnight: BitLookTheme = BitLookTheme(
        id = "midnight",
        name = "Midnight",
        author = "BitChord",
        description = "Pure OLED black with a deep blue accent and crisp hairlines.",
        isDark = true,
        tags = listOf("dark", "oled", "blue"),
        colors = BitLookColors(
            background = "#000000",
            surface = "#020306",
            surfaceVariant = "#0A0F1A",
            sidebarBackground = "#03050A",
            playerBarBackground = "#020306",
            primaryAccent = "#4C8DFF",
            secondaryAccent = "#7AA5DF",
            onBackground = "#F2F6FF",
            onSurface = "#F2F6FF",
            onSurfaceMuted = "#8FA3C0",
            hairlineBorder = "#152238",
            glassTint = "#07101F",
            glassAlpha = 0.55f,
        ),
        cornerRadiusDp = 10,
        fontFamily = BitLookFont.DEFAULT,
    )

    val paper: BitLookTheme = BitLookTheme(
        id = "paper",
        name = "Paper",
        author = "BitChord",
        description = "Warm paper, dark ink and a serif face for long reading.",
        isDark = false,
        tags = listOf("light", "warm", "serif"),
        colors = BitLookColors(
            background = "#F4EEDF",
            surface = "#FFFBF2",
            surfaceVariant = "#EAE2D0",
            sidebarBackground = "#EFE7D6",
            playerBarBackground = "#FFFBF2",
            primaryAccent = "#7A4B2A",
            secondaryAccent = "#8A7A64",
            onBackground = "#241D14",
            onSurface = "#241D14",
            onSurfaceMuted = "#6E6252",
            hairlineBorder = "#D8CDB8",
            glassTint = "#FFFBF2",
            glassAlpha = 0.72f,
        ),
        cornerRadiusDp = 12,
        fontFamily = BitLookFont.SERIF,
    )

    val neon: BitLookTheme = BitLookTheme(
        id = "neon",
        name = "Neon",
        author = "BitChord",
        description = "Deep canvas, electric accents and monospaced type with sharp corners.",
        isDark = true,
        tags = listOf("dark", "neon", "mono"),
        colors = BitLookColors(
            background = "#070B14",
            surface = "#0A1020",
            surfaceVariant = "#121A2E",
            sidebarBackground = "#05080F",
            playerBarBackground = "#0A1020",
            primaryAccent = "#00F5D4",
            secondaryAccent = "#FF2E88",
            onBackground = "#E9FFF9",
            onSurface = "#E9FFF9",
            onSurfaceMuted = "#7FE9D8",
            hairlineBorder = "#1C2C4A",
            glassTint = "#0C1830",
            glassAlpha = 0.45f,
        ),
        cornerRadiusDp = 6,
        fontFamily = BitLookFont.MONOSPACE,
    )

    val soft: BitLookTheme = BitLookTheme(
        id = "soft",
        name = "Soft",
        author = "BitChord",
        description = "Pastel tint, rounded type and generously round corners.",
        isDark = false,
        tags = listOf("light", "pastel", "rounded"),
        colors = BitLookColors(
            background = "#F6EEF7",
            surface = "#FFF9FF",
            surfaceVariant = "#EDE2F1",
            sidebarBackground = "#F1E7F4",
            playerBarBackground = "#FFF9FF",
            primaryAccent = "#7C5CFF",
            secondaryAccent = "#B48CCB",
            onBackground = "#2A2333",
            onSurface = "#2A2333",
            onSurfaceMuted = "#7A6C86",
            hairlineBorder = "#E0D2E7",
            glassTint = "#FFF9FF",
            glassAlpha = 0.78f,
        ),
        cornerRadiusDp = 22,
        fontFamily = BitLookFont.ROUNDED,
    )

    val studio: BitLookTheme = BitLookTheme(
        id = "studio",
        name = "Studio",
        author = "BitChord",
        description = "Neutral white, monochrome accents and compact classic controls.",
        isDark = false,
        tags = listOf("light", "neutral", "compact"),
        colors = BitLookColors(
            background = "#F7F7F8",
            surface = "#FFFFFF",
            surfaceVariant = "#ECECEE",
            sidebarBackground = "#F2F2F4",
            playerBarBackground = "#FFFFFF",
            primaryAccent = "#111111",
            secondaryAccent = "#6B6B70",
            onBackground = "#101012",
            onSurface = "#101012",
            onSurfaceMuted = "#66666C",
            hairlineBorder = "#DDDDE1",
            glassTint = "#FFFFFF",
            glassAlpha = 0.82f,
        ),
        cornerRadiusDp = 8,
        fontFamily = BitLookFont.DEFAULT,
        compactDensity = true,
    )

    val auroraLive: BitLookTheme = BitLookTheme(
        id = "aurora-live",
        name = "Aurora Live",
        author = "BitChord",
        description = "Animated multi-colour aurora mesh drifting behind frosted glass.",
        isDark = true,
        tags = listOf("dark", "live", "aurora", "glass"),
        colors = BitLookColors(
            background = "#080D18",
            surface = "#0C1322",
            surfaceVariant = "#14203A",
            sidebarBackground = "#0A1120",
            playerBarBackground = "#0C1322",
            primaryAccent = "#8CF5D0",
            secondaryAccent = "#9A8CFF",
            onBackground = "#F1FFFB",
            onSurface = "#F1FFFB",
            onSurfaceMuted = "#9FC4C9",
            hairlineBorder = "#1C2C46",
            glassTint = "#101C33",
            glassAlpha = 0.38f,
        ),
        cornerRadiusDp = 18,
        fontFamily = BitLookFont.DEFAULT,
        live = BitLookLive(
            enabled = true,
            mode = BitLookLiveMode.AURORA_MESH,
            colors = listOf("#4C8DFF", "#8CF5D0", "#9A8CFF", "#FF7AB6"),
            speed = 1f,
            reactToPlayback = true,
        ),
    )

    val pulseLive: BitLookTheme = BitLookTheme(
        id = "pulse-live",
        name = "Pulse Live",
        author = "BitChord",
        description = "Obsidian canvas with a playback-reactive glow drawn from the accent.",
        isDark = true,
        tags = listOf("dark", "live", "glow", "playback"),
        colors = BitLookColors(
            background = "#050507",
            surface = "#08080B",
            surfaceVariant = "#121216",
            sidebarBackground = "#060609",
            playerBarBackground = "#08080B",
            primaryAccent = "#FF375F",
            secondaryAccent = "#B44CFF",
            onBackground = "#FFF4F6",
            onSurface = "#FFF4F6",
            onSurfaceMuted = "#A69096",
            hairlineBorder = "#211A20",
            glassTint = "#140A10",
            glassAlpha = 0.35f,
        ),
        cornerRadiusDp = 16,
        fontFamily = BitLookFont.DEFAULT,
        live = BitLookLive(
            enabled = true,
            mode = BitLookLiveMode.ALBUM_REACTIVE_GLOW,
            colors = listOf("#FF375F", "#B44CFF", "#5B8CFF"),
            speed = 1f,
            reactToPlayback = true,
        ),
    )

    val preloaded: List<BitLookTheme> = listOf(
        default,
        midnight,
        paper,
        neon,
        soft,
        studio,
        auroraLive,
        pulseLive,
    )
}
