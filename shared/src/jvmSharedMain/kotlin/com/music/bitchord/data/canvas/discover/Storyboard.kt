package com.music.bitchord.data.canvas.discover

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * One detail level of a video's storyboard.
 *
 * YouTube publishes the same filmstrip at three sizes. The smallest is enough
 * to score motion and brightness across a whole song; the larger ones exist so
 * the chosen window can be checked at a resolution that still shows a cut.
 *
 * [sheetUrl] is the signed URL for one sheet of [cols] × [rows] tiles. The
 * signature (`sigh`) belongs to the level and to a time window, so a URL kept
 * from an earlier lookup will eventually 403 — callers treat that as "no
 * storyboard", never as a cache hit.
 */
data class StoryboardLevel(
    /** The index this level's `$L` placeholder takes, in spec order. */
    val level: Int,
    val width: Int,
    val height: Int,
    /** How many stills the whole video is sampled into at this level. */
    val frameCount: Int,
    val cols: Int,
    val rows: Int,
    /** Milliseconds between two stills, as the spec states it (0 for the coarse level). */
    val intervalMs: Int,
    /** `default` or `M$M`; the second one carries the sheet index in `$M`. */
    val name: String,
    val sigh: String?,
)

/** A parsed `playerStoryboardSpecRenderer.spec`. */
data class Storyboard(
    val template: String,
    val levels: List<StoryboardLevel>,
    /** The level YouTube suggests; usually the middle one. */
    val recommendedLevel: Int = 0,
) {
    /** Tiles in one sheet at [level]. */
    fun framesPerSheet(level: StoryboardLevel): Int = (level.cols * level.rows).coerceAtLeast(1)

    /** Sheets needed for the whole video at [level]. */
    fun sheetCount(level: StoryboardLevel): Int =
        ((level.frameCount + framesPerSheet(level) - 1) / framesPerSheet(level)).coerceAtLeast(1)

    /** The signed image URL for sheet [sheet] at [level]. */
    fun sheetUrl(level: StoryboardLevel, sheet: Int): String {
        val base = template
            .replace("\$L", level.level.toString())
            .replace("\$N", level.name)
            // `$N` is usually the literal "M$M"; the sheet number replaces `$M`.
            .replace("\$M", sheet.toString())
        val signature = level.sigh?.takeIf { it.isNotBlank() } ?: return base
        val separator = if (base.contains('?')) '&' else '?'
        return base + separator + "sigh=" + URLEncoder.encode(signature, StandardCharsets.UTF_8)
    }

    /**
     * The cheapest level that still shows cuts: at least [minWidth] wide, and
     * with a usable interval. Falls back to the largest level when none is
     * wide enough, or null when the storyboard has no usable level at all.
     */
    fun scoutingLevel(minWidth: Int = 120): StoryboardLevel? {
        val usable = levels.filter { it.width > 0 && it.height > 0 && it.frameCount > 0 }
        return usable.filter { it.width >= minWidth }.minByOrNull { it.width }
            ?: usable.maxByOrNull { it.width }
    }

    /** The sharpest level, used to refine the chosen window's boundaries. */
    fun finestLevel(): StoryboardLevel? =
        levels.filter { it.width > 0 && it.height > 0 && it.frameCount > 0 }.maxByOrNull { it.width }
}

/**
 * The spec format, which is undocumented and has changed shape over the years:
 *
 * ```
 * https://i.ytimg.com/sb/ID/storyboard3_L$L/$N.jpg?sqp=...
 *   |48#27#100#10#10#0#default#rs$<sigh>
 *   |80#45#95#10#10#10000#M$M#rs$<sigh>
 *   |160#90#95#5#5#10000#M$M#rs$<sigh>
 * ```
 *
 * Field 2 is the total still count, not the count per sheet, and the interval
 * is only meaningful on the finer levels — the coarse one often says zero and
 * relies on the caller dividing the duration by the still count.
 */
object StoryboardParser {

    fun parse(spec: String): Storyboard? {
        val parts = spec.split('|').map(String::trim).filter { it.isNotEmpty() }
        if (parts.size < 3) return null
        val template = parts.first().takeIf { it.contains("\$L") && it.contains("\$N") } ?: return null
        val levels = parts.drop(1).mapIndexedNotNull { index, raw ->
            parseLevel(raw, index)
        }
        if (levels.isEmpty()) return null
        return Storyboard(template = template, levels = levels, recommendedLevel = levels.minOf { it.level })
    }

    private fun parseLevel(raw: String, level: Int): StoryboardLevel? {
        val fields = raw.split('#')
        if (fields.size < 6) return null
        val width = fields[0].toIntOrNull() ?: return null
        val height = fields[1].toIntOrNull() ?: return null
        val count = fields[2].toIntOrNull() ?: return null
        val cols = fields[3].toIntOrNull() ?: return null
        val rows = fields[4].toIntOrNull() ?: return null
        val interval = fields[5].toIntOrNull() ?: 0
        if (width <= 0 || height <= 0 || count <= 0 || cols <= 0 || rows <= 0) return null
        return StoryboardLevel(
            level = level,
            width = width,
            height = height,
            frameCount = count,
            cols = cols,
            rows = rows,
            intervalMs = interval,
            name = fields.getOrNull(6)?.ifBlank { "default" } ?: "default",
            sigh = fields.getOrNull(7)?.removePrefix("rs\$")?.removePrefix("rs")?.ifBlank { null },
        )
    }
}
