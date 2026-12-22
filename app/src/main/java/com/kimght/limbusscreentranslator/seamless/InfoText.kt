package com.kimght.limbusscreentranslator.seamless

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.style.ReplacementSpan
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan

/**
 * Skill, coin and passive text of the Identity / E.G.O screens, drawn like the game draws it:
 * timing tags ("[On Hit]") and status names in the colours read off the English on screen,
 * status names underlined, each with its icon copied from the screen in front of it.
 *
 * [mark] turns pack text into a small markup ([START] kind [SEP] id [SEP] name [END]) that
 * survives layout and matching; [render] turns it into spans once the frame is at hand.
 */
object InfoText {
    const val START = '\u0001'
    const val SEP = '\u0002'
    const val END = '\u0003'

    private val TOKEN = Regex("\\[([A-Za-z0-9_]+)(?::`([^`]*)`)?\\]")

    /** "[OnSucceedAttack] Наносит 1 [Burst:`Разрыв`]" -> tag and keyword pieces of markup. */
    fun mark(text: String, names: Map<String, String>, tags: Set<String>): String =
        if ('[' !in text) text else TOKEN.replace(text) { m ->
            val id = m.groupValues[1]
            val name = m.groups[2]?.value ?: names[id] ?: return@replace m.value
            val kind = if (id in tags) 't' else 'k'
            "$START$kind$SEP$id$SEP$name$END"
        }

    /** Ids of the tags and keywords in [text]. */
    fun ids(text: String): Set<String> = TOKEN.findAll(text).map { it.groupValues[1] }.toSet()

    /** Markup removed: plain text, as for measuring or for a label. */
    fun plain(text: String): String = Regex("$START[tk]$SEP[^$SEP]*$SEP([^$END]*)$END").replace(text) { it.groupValues[1] }

    /** One English word on screen with what [render] needs from it. */
    class Look(val color: Int?, val icon: Bitmap?)

    /**
     * Spans for [text]. [look] finds the English word of a tag or keyword (by id) on screen
     * and reads its colour and the icon before it; [plainColor] colours everything else.
     */
    fun render(text: String, plainColor: Int, iconSize: Int, look: (id: String, keyword: Boolean) -> Look?): CharSequence {
        val out = SpannableStringBuilder()
        var i = 0
        while (i < text.length) {
            val s = text.indexOf(START, i)
            if (s < 0) {
                appendStyled(out, text.substring(i), null)
                break
            }
            appendStyled(out, text.substring(i, s), null)
            val e = text.indexOf(END, s)
            if (e < 0) {
                appendStyled(out, text.substring(s + 1), null)
                break
            }
            val parts = text.substring(s + 1, e).split(SEP)
            if (parts.size == 3) {
                val keyword = parts[0] == "k"
                val l = look(parts[1], keyword)
                if (keyword && l?.icon != null && iconSize > 0) {
                    val start = out.length
                    out.append('\uFFFC')
                    out.setSpan(IconSpan(l.icon), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                val start = out.length
                appendStyled(out, parts[2], l?.color)
                if (keyword && out.length > start) out.setSpan(UnderlineSpan(), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            i = e + 1
        }
        if (out.isNotEmpty()) {
            // Plain text first, so the spans above win where they are set.
            out.setSpan(ForegroundColorSpan(plainColor), 0, out.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
            reorderPlain(out)
        }
        return out
    }

    /** Pack text may carry its own <color> tags (e.g. "[Heads Hit]"): those are kept. */
    private fun appendStyled(out: SpannableStringBuilder, raw: String, color: Int?) {
        if (raw.isEmpty()) return
        // The styler trims: keep the spaces around the piece.
        val lead = raw.takeWhile { it == ' ' || it == '\n' }
        val trail = raw.drop(lead.length).takeLastWhile { it == ' ' || it == '\n' }
        out.append(lead)
        val start = out.length
        out.append(TextStyler.render(raw))
        val end = out.length
        out.append(trail)
        if (end == start) return
        if (color != null) {
            val own = out.getSpans(start, end, ForegroundColorSpan::class.java).isNotEmpty()
            if (!own) out.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** The whole-text colour span must lie under the others: move it to the front. */
    private fun reorderPlain(out: SpannableStringBuilder) {
        val spans = out.getSpans(0, out.length, ForegroundColorSpan::class.java)
        val base = spans.lastOrNull { out.getSpanStart(it) == 0 && out.getSpanEnd(it) == out.length } ?: return
        val others = spans.filter { it !== base }.map { Triple(it, out.getSpanStart(it), out.getSpanEnd(it)) }
        others.forEach { out.removeSpan(it.first) }
        others.forEach { (sp, a, b) -> out.setSpan(sp, a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    /** The words of [source] that spell [name] (normalized), as one box, or null. */
    fun find(source: OcrText, name: String): Rect? {
        val want = name.split(' ').filter { it.isNotEmpty() }
        if (want.isEmpty() || source.words.isEmpty()) return null
        val words = source.words.map { TextNormalizer.normalize(it.text) to it.bounds }
        for (i in words.indices) {
            var j = i
            var k = 0
            val box = Rect(words[i].second)
            while (j < words.size && k < want.size) {
                val got = words[j].first.split(' ').filter { it.isNotEmpty() }
                if (got.isEmpty()) { j++; continue }
                var ok = true
                for (g in got) {
                    // Short words must be exact ("burn" is not "turn").
                    val same = k < want.size && (g == want[k] || (want[k].length > 4 && LineMatcher.similarity(g, want[k]) >= 0.75))
                    if (same) k++ else { ok = false; break }
                }
                if (!ok) break
                box.union(words[j].second)
                j++
            }
            if (k == want.size) return box
        }
        return null
    }

    /** Box of the icon drawn just left of a keyword's first word, in screen pixels. */
    fun iconBox(word: Rect, lineHeight: Int): Rect {
        val s = (lineHeight * 1.05f).toInt().coerceAtLeast(4)
        val right = word.left - (lineHeight * 0.05f).toInt()
        val cy = word.centerY()
        return Rect(right - s, cy - s / 2, right, cy - s / 2 + s)
    }

    /** A status icon as tall as the text around it, whatever size the layout chose. */
    class IconSpan(val icon: Bitmap) : ReplacementSpan() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        override fun getSize(p: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
            (p.textSize * 1.05f).toInt() + (p.textSize * 0.1f).toInt()

        override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
            if (icon.isRecycled) return
            val s = p.textSize * 1.05f
            val cy = y + (p.fontMetrics.ascent + p.fontMetrics.descent) / 2f
            c.drawBitmap(icon, null, RectF(x, cy - s / 2, x + s, cy + s / 2), paint)
        }
    }
}
