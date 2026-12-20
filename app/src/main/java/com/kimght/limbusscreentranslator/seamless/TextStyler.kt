package com.kimght.limbusscreentranslator.seamless

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import com.kimght.limbusscreentranslator.domain.markup.DialogueMarkup

/** Game rich text (<color>, <b>, <i>, ...) rendered as Android spans. */
object TextStyler {
    /**
     * Rich-text tags except bold/italic/colour (sprites, links, sizes...) are dropped; the game
     * draws icons there. Dante's "<...>" speech is not a tag and is kept.
     */
    fun clean(raw: String): String = TextNormalizer.TAG.replace(raw) { m ->
        val name = m.value.trimStart('<', '/').takeWhile { it.isLetter() }.lowercase()
        if (name == "b" || name == "i" || name == "color") m.value else ""
    }.replace(Regex("[ \\t]{2,}"), " ").trim()

    fun render(raw: String): CharSequence {
        val out = SpannableStringBuilder()
        for (seg in DialogueMarkup.parse(clean(raw))) {
            val start = out.length
            out.append(seg.text)
            val end = out.length
            if (start == end) continue
            val style = when {
                seg.bold && seg.italic -> Typeface.BOLD_ITALIC
                seg.bold -> Typeface.BOLD
                seg.italic -> Typeface.ITALIC
                else -> null
            }
            style?.let { out.setSpan(StyleSpan(it), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            seg.color?.let { out.setSpan(ForegroundColorSpan(it.toInt()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
        return out
    }
}
