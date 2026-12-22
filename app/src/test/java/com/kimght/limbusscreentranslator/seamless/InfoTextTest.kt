package com.kimght.limbusscreentranslator.seamless

import android.graphics.Rect
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class InfoTextTest {
    private val names = mapOf("OnSucceedAttack" to "[При ударе]", "Burst" to "Разрыв")

    @Test
    fun marksTagsAndKeywords() {
        val m = InfoText.mark("[OnSucceedAttack] Наносит 1 [Burst:`Разрыва`] и [Unknown]", names, setOf("OnSucceedAttack"))
        assertEquals("[При ударе] Наносит 1 Разрыва и [Unknown]", InfoText.plain(m))
        assertEquals(setOf("OnSucceedAttack", "Burst", "Unknown"), InfoText.ids("[OnSucceedAttack] [Burst:`x`] [Unknown]"))
    }

    @Test
    fun rendersColoursAndUnderline() {
        val m = InfoText.mark("[OnSucceedAttack] Наносит 1 [Burst]", names, setOf("OnSucceedAttack"))
        val out = InfoText.render(m, 0xFFFFFFFF.toInt(), 0) { id, _ -> InfoText.Look(if (id == "Burst") 0xFFFF0000.toInt() else 0xFF00FF00.toInt(), null) } as Spanned
        assertEquals("[При ударе] Наносит 1 Разрыв", out.toString())
        val colours = out.getSpans(0, out.length, ForegroundColorSpan::class.java)
            .filter { !(out.getSpanStart(it) == 0 && out.getSpanEnd(it) == out.length) }
            .associate { out.subSequence(out.getSpanStart(it), out.getSpanEnd(it)).toString() to it.foregroundColor }
        assertEquals(0xFF00FF00.toInt(), colours["[При ударе]"])
        assertEquals(0xFFFF0000.toInt(), colours["Разрыв"])
        val under = out.getSpans(0, out.length, UnderlineSpan::class.java).single()
        assertEquals("Разрыв", out.subSequence(out.getSpanStart(under), out.getSpanEnd(under)).toString())
    }

    @Test
    fun findsEnglishWordsOnScreen() {
        val words = listOf("[On", "Hit]", "Inflict", "1", "Rupture").mapIndexed { i, w -> OcrWord(w, Rect(i * 100, 0, i * 100 + 80, 30)) }
        val src = OcrText(words.joinToString(" ") { it.text }, Rect(0, 0, 480, 30), 30, 1, words)
        assertEquals(Rect(0, 0, 180, 30), InfoText.find(src, "on hit"))
        assertEquals(Rect(400, 0, 480, 30), InfoText.find(src, "rupture"))
        assertNull(InfoText.find(src, "burn"))
        assertNotNull(InfoText.iconBox(Rect(400, 0, 480, 30), 30).let { b -> b.takeIf { it.right <= 400 && it.width() > 20 } })
        assertTrue(true)
    }
}
