package com.kimght.limbusscreentranslator.seamless

import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Rebuilds paragraphs from recognised lines. The recogniser often splits one dialogue line into
 * several blocks (a second row, or a word set apart while the typewriter is still running);
 * matching the pieces separately leaves English showing under the translation.
 */
object Paragraphs {

    fun build(lines: List<OcrText>): List<OcrText> {
        val rows = mergeRows(lines.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left })))
        val paragraphs = ArrayList<MutableList<OcrText>>()
        for (row in rows.sortedBy { it.bounds.top }) {
            // A short first row over a long one is a heading (a speaker's name over an RPG speech
            // window), not the start of the paragraph.
            val target = paragraphs.lastOrNull { p ->
                continues(p.last(), row) && !(p.size == 1 && isHeading(p[0], row))
            }
            if (target != null) target += row else paragraphs += mutableListOf(row)
        }
        return paragraphs.map { join(it) }
    }

    /** Pieces on the same baseline, close together, become one row. */
    private fun mergeRows(lines: List<OcrText>): List<OcrText> {
        val rows = ArrayList<MutableList<OcrText>>()
        for (l in lines) {
            val row = rows.firstOrNull { r -> sameRow(r.last(), l) }
            if (row != null) row += l else rows += mutableListOf(l)
        }
        return rows.map { r -> joinRow(r.sortedBy { it.bounds.left }) }
    }

    private fun sameRow(a: OcrText, b: OcrText): Boolean {
        val overlap = min(a.bounds.bottom, b.bounds.bottom) - max(a.bounds.top, b.bounds.top)
        val lh = max(a.lineHeight, b.lineHeight)
        val gap = max(b.bounds.left - a.bounds.right, a.bounds.left - b.bounds.right)
        return overlap > lh * 0.5f && gap < lh * 2.5f && similarSize(a, b)
    }

    /** [b] is the next row of the paragraph ending with [a]: just below, same size, aligned. */
    private fun continues(a: OcrText, b: OcrText): Boolean {
        val lh = max(a.lineHeight, b.lineHeight)
        val gap = b.bounds.top - a.bounds.bottom
        val aligned = abs(a.bounds.left - b.bounds.left) < lh * 3 ||
            (b.bounds.left < a.bounds.right && b.bounds.right > a.bounds.left && abs(a.bounds.centerX() - b.bounds.centerX()) < lh * 4)
        return gap > -lh * 0.5f && gap < lh * 0.9f && similarSize(a, b) && aligned
    }

    /**
     * Rows of the same size stacked tightly (a caption or title wrapped onto two rows): each stack
     * of two or more rows as one piece, with its rows.
     */
    fun stacks(lines: List<OcrText>): List<Pair<OcrText, List<OcrText>>> {
        val groups = ArrayList<MutableList<OcrText>>()
        for (l in lines.sortedBy { it.bounds.top }) {
            val g = groups.lastOrNull { g ->
                val a = g.last()
                val lh = max(a.lineHeight, l.lineHeight)
                val gap = l.bounds.top - a.bounds.bottom
                gap > -lh * 0.4f && gap < lh * 0.6f && similarSize(a, l) &&
                    l.bounds.left < a.bounds.right && l.bounds.right > a.bounds.left
            }
            if (g != null) g += l else groups += mutableListOf(l)
        }
        return groups.filter { it.size >= 2 }.map { join(it) to it.toList() }
    }

    private fun isHeading(a: OcrText, next: OcrText): Boolean =
        a.text.trim().split(Regex("\\s+")).size <= 3 && a.bounds.width() * 3 < next.bounds.width()

    private fun similarSize(a: OcrText, b: OcrText): Boolean {
        val r = a.lineHeight.toFloat() / max(1, b.lineHeight)
        return r in 0.7f..1.43f
    }

    private fun joinRow(parts: List<OcrText>): OcrText = if (parts.size == 1) parts[0] else OcrText(
        parts.joinToString(" ") { it.text },
        union(parts),
        parts.maxOf { it.lineHeight },
        1,
        parts.flatMap { it.words },
    )

    private fun join(rows: List<OcrText>): OcrText = if (rows.size == 1) rows[0] else OcrText(
        rows.joinToString(" ") { it.text },
        union(rows),
        rows.map { it.lineHeight }.sorted()[rows.size / 2],
        rows.sumOf { it.lineCount },
        rows.flatMap { it.words },
    )

    private fun union(parts: List<OcrText>) = Rect(parts[0].bounds).apply { parts.forEach { union(it.bounds) } }

    /**
     * Words of one OCR line ([words]: text and box) cut into pieces wherever the gap between two
     * words is wider than 1.5 line heights. Icons inside a sentence leave smaller gaps.
     */
    fun splitAtGaps(words: List<Pair<String, Rect>>, lineHeight: Int): List<Pair<String, Rect>> =
        groupAtGaps(words, lineHeight).map { g ->
            g.joinToString(" ") { it.first } to Rect(g[0].second).apply { g.forEach { union(it.second) } }
        }

    /** The same cut, keeping each piece's words. */
    fun groupAtGaps(words: List<Pair<String, Rect>>, lineHeight: Int): List<List<Pair<String, Rect>>> {
        val sorted = words.sortedBy { it.second.left }
        val out = ArrayList<List<Pair<String, Rect>>>()
        var group = arrayListOf(sorted[0])
        var right = sorted[0].second.right
        for (w in sorted.drop(1)) {
            if (w.second.left - right > lineHeight * 3 / 2) {
                out += group
                group = arrayListOf(w)
            } else {
                group += w
            }
            right = maxOf(right, w.second.right)
        }
        out += group
        return out
    }
}
