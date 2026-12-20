package com.kimght.limbusscreentranslator.seamless

import kotlin.math.max
import kotlin.math.min

/** Text helpers shared by the reference index and the on-screen matcher. */
object TextNormalizer {
    /**
     * Unity rich-text tags only. Dante's lines are themselves wrapped in angle brackets
     * ("<Kngh... Just wait...>"), so "anything between < and >" must never be treated as a tag.
     */
    val TAG = Regex(
        "</?(?:b|i|u|s|color|size|sprite|link|style|font|align|mark|sup|sub|br|noparse|nobr|alpha|cspace|" +
            "indent|line-height|line-indent|margin|mspace|pos|space|voffset|width|rotate|gradient|lowercase|" +
            "uppercase|smallcaps|allcaps|material|page|ruby)(?:[=\\s][^>]*)?>",
        RegexOption.IGNORE_CASE,
    )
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

/** An English game string: its path in the localization files and its normalized words. */
data class ReferenceCandidate(
    val path: String,
    val normalized: String,
    /** Row in the reference index; consecutive lines of a story file have consecutive rows. */
    val rowId: Int = 0,
)

data class LineMatch(
    val path: String,
    val score: Double,
    /** True when the on-screen text is only the beginning of the line (typewriter effect). */
    val partial: Boolean,
    val rowId: Int = 0,
) {
    /** File part of the path ("StoryData/4D201B"), used to prefer lines of the current scene. */
    val file: String get() = path.substringBefore('|')

    /** Last path segment: "content", "teller", "place", "name"... */
    val field: String get() = path.substringAfterLast('/')

    /** Numeric list id right after the file (story line id), or null. */
    val order: Int? get() = path.substringAfter('|').split('/').getOrNull(1)?.toIntOrNull()
}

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
        val m = LineMatch(c.path, s, partial, c.rowId)
        if (previous != null && previous.file == m.file) {
            val a = previous.order
            val b = m.order
            val d = if (a != null && b != null) b - a else Int.MAX_VALUE
            return m.copy(
                score = s + when (d) {
                    0, 1 -> 0.05
                    in 2..4 -> 0.03
                    else -> 0.01
                },
            )
        }
        return m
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
