package com.kimght.limbusscreentranslator.seamless

import kotlin.math.max
import kotlin.math.min

/** Text helpers shared by the reference index and the on-screen matcher. */
object TextNormalizer {
    private val TAG = Regex("<[^>]*>")
    private val NON_WORD = Regex("[^a-z0-9]+")

    /** Lowercase ASCII words separated by single spaces; rich-text tags and punctuation dropped. */
    fun normalize(raw: String): String {
        val noTags = TAG.replace(raw, " ")
        val folded = buildString(noTags.length) {
            for (ch in noTags) {
                append(
                    when (ch) {
                        '\u2019', '\u2018', '`' -> '\''
                        else -> ch.lowercaseChar()
                    },
                )
            }
        }.replace("'", "")
        return NON_WORD.replace(folded, " ").trim()
    }

    /** Words worth using as full-text search terms, longest (most distinctive) first. */
    fun searchTerms(normalized: String, limit: Int = 6): List<String> {
        val words = normalized.split(' ').filter { it.isNotEmpty() }.distinct()
        val strong = words.filter { it.length >= 4 }
        val pool = if (strong.size >= 2) strong else words.filter { it.length >= 3 }
        return pool.sortedByDescending { it.length }.take(limit)
    }
}

/** A line of the English reference script. */
data class ReferenceCandidate(
    val scenarioCode: String,
    val lineIndex: Int,
    val normalized: String,
)

data class LineMatch(
    val scenarioCode: String,
    val lineIndex: Int,
    val score: Double,
    /** True when the on-screen text is only the beginning of the line (typewriter effect). */
    val partial: Boolean,
)

/**
 * Scores OCR output against candidate reference lines. Tolerates OCR noise (edit distance) and
 * the game's typewriter reveal (prefix match), and prefers lines that follow the last one shown.
 */
object LineMatcher {
    const val ACCEPT_SCORE = 0.72
    private const val MIN_PREFIX_CHARS = 14

    fun best(
        ocrNormalized: String,
        candidates: List<ReferenceCandidate>,
        previous: LineMatch? = null,
    ): LineMatch? {
        if (ocrNormalized.length < 4) return null
        var best: LineMatch? = null
        for (c in candidates) {
            val m = score(ocrNormalized, c, previous) ?: continue
            if (best == null || m.score > best.score) best = m
        }
        return best?.takeIf { it.score >= ACCEPT_SCORE }
    }

    fun score(ocr: String, c: ReferenceCandidate, previous: LineMatch?): LineMatch? {
        val ref = c.normalized
        if (ref.isEmpty()) return null
        val full = similarity(ocr, ref)
        var partial = false
        var s = full
        if (ocr.length >= MIN_PREFIX_CHARS && ocr.length < ref.length) {
            val prefix = similarity(ocr, ref.substring(0, min(ref.length, ocr.length))) * 0.97
            if (prefix > s) {
                s = prefix
                partial = true
            }
        }
        if (previous != null && previous.scenarioCode == c.scenarioCode) {
            val d = c.lineIndex - previous.lineIndex
            s += when (d) {
                0, 1 -> 0.05
                in 2..4 -> 0.03
                else -> 0.01
            }
        }
        return LineMatch(c.scenarioCode, c.lineIndex, s, partial)
    }

    /** 1 - normalized Levenshtein distance. */
    fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val longest = max(a.length, b.length)
        if (longest == 0) return 1.0
        return 1.0 - levenshtein(a, b).toDouble() / longest
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }
}
