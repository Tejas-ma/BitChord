package com.music.bitchord.playback.autoeq

import kotlin.math.sqrt

/** One candidate match with its confidence in 0..1. */
data class AutoEqCandidate(
    val entry: AutoEqIndexEntry,
    val confidence: Float,
)

/** Best match and top alternatives for a query device name. */
data class AutoEqMatchResult(
    val best: AutoEqCandidate?,
    val alternatives: List<AutoEqCandidate>,
) {
    /** True only when the best match clears [AutoEqMatcher.AUTO_APPLY_THRESHOLD]. */
    val autoApplicable: Boolean
        get() = best != null && best.confidence >= AutoEqMatcher.AUTO_APPLY_THRESHOLD
}

/**
 * Fuzzy matcher over normalised name tokens.
 *
 * It scores token overlap with small edit-distance tolerance, compact
 * substring containment (so "WH1000XM5" finds "WH-1000XM5") and character
 * bigram similarity. Matching never auto-applies below the threshold; a
 * manual pick is always allowed by the controller and remembered per device.
 */
object AutoEqMatcher {

    /** Minimum confidence for automatic selection. */
    const val AUTO_APPLY_THRESHOLD = 0.55f

    fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        var lastSpace = true
        for (ch in input.lowercase()) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch)
                lastSpace = false
            } else if (!lastSpace) {
                sb.append(' ')
                lastSpace = true
            }
        }
        return sb.toString().trim()
    }

    fun tokens(input: String): List<String> {
        val norm = normalize(input)
        if (norm.isEmpty()) return emptyList()
        return norm.split(' ').filter { it.isNotEmpty() }
    }

    fun score(query: String, candidateName: String): Float {
        val qTokens = tokens(query)
        val cTokens = tokens(candidateName)
        if (qTokens.isEmpty() || cTokens.isEmpty()) return 0f

        var matchedCandidateTokens = 0
        for (cj in cTokens.indices) {
            var bestForCandidate = 0f
            for (qi in qTokens.indices) {
                val s = tokenSimilarity(qTokens[qi], cTokens[cj])
                if (s > bestForCandidate) bestForCandidate = s
            }
            if (bestForCandidate >= 0.8f) matchedCandidateTokens++
        }
        val coverage = matchedCandidateTokens.toFloat() / cTokens.size

        var tokenSum = 0f
        for (qi in qTokens.indices) {
            var best = 0f
            for (cj in cTokens.indices) {
                val s = tokenSimilarity(qTokens[qi], cTokens[cj])
                if (s > best) best = s
            }
            tokenSum += best
        }
        val tokenScore = tokenSum / qTokens.size

        val qCompact = qTokens.joinToString("")
        val cCompact = cTokens.joinToString("")
        val dice = bigramDice(qCompact, cCompact)

        var containment = 0f
        if (qCompact.length >= 3 && cCompact.contains(qCompact)) {
            containment = 0.8f + 0.2f * (qCompact.length.toFloat() / cCompact.length)
        }

        val combined = tokenScore * (0.70f + 0.30f * coverage)
        return maxOf(combined, dice * 0.9f, containment).coerceIn(0f, 1f)
    }

    fun match(
        query: String,
        entries: List<AutoEqIndexEntry>,
        maxAlternatives: Int = 5,
    ): AutoEqMatchResult {
        if (query.isBlank() || entries.isEmpty()) return AutoEqMatchResult(null, emptyList())
        val scored = ArrayList<AutoEqCandidate>()
        for (i in entries.indices) {
            val entry = entries[i]
            val confidence = score(query, entry.name)
            if (confidence > 0f) scored.add(AutoEqCandidate(entry, confidence))
        }
        if (scored.isEmpty()) return AutoEqMatchResult(null, emptyList())
        scored.sortWith(
            compareByDescending<AutoEqCandidate> { it.confidence }
                .thenBy { it.entry.name }
                .thenBy { it.entry.id },
        )
        val best = scored.first()
        val alternatives = scored.drop(1).take(maxAlternatives.coerceAtLeast(0))
        return AutoEqMatchResult(best, alternatives)
    }

    private fun tokenSimilarity(a: String, b: String): Float {
        if (a == b) return 1f
        if (a.startsWith(b) || b.startsWith(a)) {
            val ratio = minOf(a.length, b.length).toFloat() / maxOf(a.length, b.length)
            return 0.7f + 0.25f * ratio
        }
        val distance = levenshtein(a, b)
        val ratio = 1f - distance.toFloat() / maxOf(a.length, b.length)
        return if (ratio >= 0.7f) ratio else 0f
    }

    private fun bigramDice(a: String, b: String): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        if (a == b) return 1f
        if (a.length < 2 || b.length < 2) return 0f
        val aBigrams = HashMap<String, Int>(a.length)
        for (i in 0 until a.length - 1) {
            val key = a.substring(i, i + 2)
            aBigrams[key] = (aBigrams[key] ?: 0) + 1
        }
        var overlap = 0
        for (i in 0 until b.length - 1) {
            val key = b.substring(i, i + 2)
            val count = aBigrams[key] ?: 0
            if (count > 0) {
                overlap++
                if (count == 1) aBigrams.remove(key) else aBigrams[key] = count - 1
            }
        }
        return (2f * overlap) / ((a.length - 1) + (b.length - 1)).toFloat()
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                current[j] = minOf(
                    current[j - 1] + 1,
                    previous[j] + 1,
                    previous[j - 1] + cost,
                )
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
