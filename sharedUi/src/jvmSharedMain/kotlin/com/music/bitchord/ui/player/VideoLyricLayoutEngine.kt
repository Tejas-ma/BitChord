package com.music.bitchord.ui.player

import com.music.bitchord.data.lyrics.LyricLine
import kotlin.math.abs

/** How the video lyric lines are placed over the picture. */
enum class VideoLyricLayout {
    Classic,
    Dynamic,
    Center,
    BottomLeft,
}

/** Section kinds used by the Dynamic layout. */
enum class VideoLyricSectionType {
    Verse,
    Chorus,
    Bridge,
}

/** Where the current lyric block sits inside the safe area. */
enum class VideoLyricAnchor {
    Center,
    BottomCenter,
    BottomLeft,
    UpperLeft,
    UpperRight,
}

/** One contiguous run of sung lines. */
data class VideoLyricSection(
    val startIndex: Int,
    val endIndex: Int,
    val type: VideoLyricSectionType,
    val startMs: Long,
    val endMs: Long,
)

/** A placement decision valid for the current section, not per frame. */
data class VideoDynamicCue(
    val visible: Boolean = true,
    val anchor: VideoLyricAnchor = VideoLyricAnchor.BottomLeft,
    val sizeScale: Float = 0.9f,
    val linesToShow: Int = 2,
    val sectionIndex: Int = -1,
    val sectionType: VideoLyricSectionType = VideoLyricSectionType.Verse,
    /** Position at which this placement took effect; used for fades. */
    val placedAtMs: Long = 0L,
)

internal const val VIDEO_LYRIC_SECTION_GAP_MS = 3_500L
internal const val VIDEO_LYRIC_MIN_PLACEMENT_HOLD_MS = 6_000L
internal const val VIDEO_LYRIC_LONG_GAP_MS = 4_500L
private const val REPEAT_BLOCK_MIN = 2
private const val REPEAT_BLOCK_MAX = 4

/**
 * Splits timed lyrics into sections.
 *
 * Lines separated by a gap start a new section. A block of two to four lines
 * that appears again later is a chorus. A short section between two choruses
 * is treated as a bridge; anything else is a verse. Repeated lines that are
 * not part of a repeated block stay verses, because guessing chorus from one
 * repeated word would be less reliable than treating them as verse.
 */
internal fun detectVideoLyricSections(lines: List<LyricLine>): List<VideoLyricSection> {
    val indices = lines.indices.filter { !lines[it].isGap && lines[it].text.isNotBlank() }
    if (indices.isEmpty()) return emptyList()

    val normalized = indices.associateWith { normalizeLine(lines[it].text) }
    val chorusIndices = mutableSetOf<Int>()
    if (indices.size >= REPEAT_BLOCK_MIN * 2) {
        for (start in indices.indices) {
            for (length in REPEAT_BLOCK_MIN..REPEAT_BLOCK_MAX) {
                if (start + length > indices.size) break
                val first = (start until start + length).map { normalized.getValue(indices[it]) }
                if (first.any { it.isEmpty() }) continue
                var other = start + length
                while (other + length <= indices.size) {
                    val candidate = (other until other + length).map { normalized.getValue(indices[it]) }
                    if (candidate == first) {
                        for (k in 0 until length) {
                            chorusIndices += indices[start + k]
                            chorusIndices += indices[other + k]
                        }
                        break
                    }
                    other++
                }
            }
        }
    }

    data class Draft(val indices: List<Int>, val type: VideoLyricSectionType)

    val drafts = mutableListOf<Draft>()
    var run = mutableListOf<Int>()
    var runChorusCount = 0
    var runType = VideoLyricSectionType.Verse

    fun flush() {
        if (run.isEmpty()) return
        val type = when {
            runChorusCount * 2 >= run.size && runChorusCount > 0 -> VideoLyricSectionType.Chorus
            else -> VideoLyricSectionType.Verse
        }
        drafts += Draft(run.toList(), type)
        run = mutableListOf()
        runChorusCount = 0
        runType = type
    }

    for ((position, lineIndex) in indices.withIndex()) {
        val isChorus = lineIndex in chorusIndices
        val type = if (isChorus) VideoLyricSectionType.Chorus else VideoLyricSectionType.Verse
        val previous = indices.getOrNull(position - 1)
        val gap = previous != null &&
            lines[lineIndex].timeMs - lineSoundingEndMs(lines[previous]) >= VIDEO_LYRIC_SECTION_GAP_MS
        if (run.isNotEmpty() && (gap || type != runType)) flush()
        run += lineIndex
        if (isChorus) runChorusCount++
        runType = type
    }
    flush()

    val typed = drafts.mapIndexed { index, draft ->
        val betweenChoruses = draft.type == VideoLyricSectionType.Verse &&
            index > 0 && drafts[index - 1].type == VideoLyricSectionType.Chorus &&
            index + 1 < drafts.size && drafts[index + 1].type == VideoLyricSectionType.Chorus
        if (betweenChoruses && draft.indices.size <= 2) VideoLyricSectionType.Bridge else draft.type
    }

    return drafts.mapIndexed { index, draft ->
        VideoLyricSection(
            startIndex = draft.indices.first(),
            endIndex = draft.indices.last(),
            type = typed[index],
            startMs = lines[draft.indices.first()].timeMs,
            endMs = lineSoundingEndMs(lines[draft.indices.last()]),
        )
    }
}

/** Resolves the Dynamic layout at [positionMs]. Deterministic for any seek. */
internal fun dynamicVideoLyricCue(
    lines: List<LyricLine>,
    sections: List<VideoLyricSection>,
    positionMs: Long,
): VideoDynamicCue {
    if (lines.isEmpty() || sections.isEmpty()) return VideoDynamicCue(visible = false)
    val lineIndex = lines.indexOfLast { !it.isGap && it.timeMs <= positionMs }
    if (lineIndex < 0) return VideoDynamicCue(visible = false)
    val line = lines[lineIndex]
    if (line.isGap) return VideoDynamicCue(visible = false)
    if (inLongGap(lines, lineIndex, positionMs)) return VideoDynamicCue(visible = false)

    val sectionIndex = sections.indexOfLast { it.startIndex <= lineIndex }.coerceAtLeast(0)
    val current = sections[sectionIndex]

    // Placement is allowed to change only at a section boundary and only six
    // seconds after the last change. Walking from the start makes a seek to
    // the same moment choose the same placement as playing through it.
    var effectiveAnchor = anchorFor(lines, sections, 0)
    var effectiveScale = scaleFor(sections[0].type)
    var effectiveLines = linesFor(sections[0].type)
    var effectiveType = sections[0].type
    var effectiveSection = 0
    var placedAt = sections[0].startMs
    var lastChange = Long.MIN_VALUE / 4
    for (i in 0..sectionIndex) {
        val start = sections[i].startMs
        if (i == 0 || start - lastChange >= VIDEO_LYRIC_MIN_PLACEMENT_HOLD_MS) {
            effectiveAnchor = anchorFor(lines, sections, i)
            effectiveScale = scaleFor(sections[i].type)
            effectiveLines = linesFor(sections[i].type)
            effectiveType = sections[i].type
            effectiveSection = i
            placedAt = start
            lastChange = start
        }
    }
    return VideoDynamicCue(
        visible = true,
        anchor = effectiveAnchor,
        sizeScale = effectiveScale,
        linesToShow = effectiveLines,
        sectionIndex = effectiveSection,
        sectionType = effectiveType,
        placedAtMs = placedAt,
    )
}

internal fun videoLyricAnchorForLayout(layout: VideoLyricLayout): VideoLyricAnchor = when (layout) {
    VideoLyricLayout.Classic -> VideoLyricAnchor.BottomCenter
    VideoLyricLayout.Dynamic -> VideoLyricAnchor.BottomLeft
    VideoLyricLayout.Center -> VideoLyricAnchor.Center
    VideoLyricLayout.BottomLeft -> VideoLyricAnchor.BottomLeft
}

private fun anchorFor(lines: List<LyricLine>, sections: List<VideoLyricSection>, index: Int): VideoLyricAnchor {
    return when (sections[index].type) {
        VideoLyricSectionType.Verse -> VideoLyricAnchor.BottomLeft
        VideoLyricSectionType.Chorus -> VideoLyricAnchor.Center
        VideoLyricSectionType.Bridge -> {
            val bridgeOrdinal = sections.take(index + 1).count { it.type == VideoLyricSectionType.Bridge } - 1
            if (bridgeOrdinal % 2 == 0) VideoLyricAnchor.UpperLeft else VideoLyricAnchor.UpperRight
        }
    }
}

private fun scaleFor(type: VideoLyricSectionType): Float = when (type) {
    VideoLyricSectionType.Verse -> 0.9f
    VideoLyricSectionType.Chorus -> 1.18f
    VideoLyricSectionType.Bridge -> 0.9f
}

private fun linesFor(type: VideoLyricSectionType): Int = when (type) {
    VideoLyricSectionType.Verse -> 2
    VideoLyricSectionType.Chorus -> 1
    VideoLyricSectionType.Bridge -> 1
}

private fun inLongGap(lines: List<LyricLine>, index: Int, positionMs: Long): Boolean {
    val line = lines[index]
    val end = lineSoundingEndMs(line)
    val next = lines.drop(index + 1).firstOrNull { !it.isGap }
    return next != null && next.timeMs - end > VIDEO_LYRIC_LONG_GAP_MS && positionMs > end + 250L
}

private fun lineSoundingEndMs(line: LyricLine): Long =
    line.sungUntilMs ?: (line.timeMs + 4_000L)

private fun normalizeLine(text: String): String =
    text.lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

/** Exposed for tests to check that repeated blocks ignore punctuation/case. */
internal fun videoLyricLinesEqual(a: String, b: String): Boolean =
    abs(normalizeLine(a).compareTo(normalizeLine(b))) == 0
