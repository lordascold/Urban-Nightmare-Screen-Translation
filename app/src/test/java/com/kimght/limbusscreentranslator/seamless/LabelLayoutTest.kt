package com.kimght.limbusscreentranslator.seamless

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LabelLayoutTest {
    private val screen = Rect(0, 0, 2400, 1080)

    @Test
    fun jitteryLineHeightsSnapToOneSize() {
        // OCR boxes of same-sized text differ by a few pixels ("Today" vs "one").
        val tiers = listOf(36, 38, 40, 41).map { LabelLayout.tierFor(it, 1080) }.toSet()
        assertEquals(1, tiers.size)
    }

    @Test
    fun longerTranslationWidensBeforeShrinking() {
        val src = OcrText("Confirm", Rect(1000, 900, 1160, 940), 40, 1)
        val plan = LabelLayout.plan(src, "Подтвердить", screen, null)
        assertEquals(LabelLayout.tierFor(40, 1080), plan.tier)
        assertTrue(plan.bounds.width() > src.bounds.width())
        assertTrue(plan.centered)
    }

    @Test
    fun dialogueUsesSharedTierAndGrowsDown() {
        val src = OcrText("x".repeat(120), Rect(300, 800, 2100, 920), 44, 2)
        val text = "Грегор поджигает сигарету, затягивается и медленно выдыхает дым. ".repeat(3)
        val plan = LabelLayout.plan(src, text, screen, 44)
        assertTrue(plan.dialogue)
        assertTrue(plan.textSize in 38f..45f)
        assertTrue(plan.bounds.top <= 800 && plan.bounds.bottom >= 920)
    }

    @Test
    fun newDialogueLineIsDetectedAsChange() {
        // Same scene, only one text strip differs: must count as a change.
        val a = IntArray(160 * 90) { 20 }
        val b = a.copyOf()
        for (y in 70 until 76) for (x in 20 until 120) b[y * 160 + x] = 200
        assertTrue(FrameTools.frameDiff(a, b) > 4)
        assertEquals(0, FrameTools.frameDiff(a, a.copyOf()))
    }

    @Test
    fun nameNeverWraps() {
        val src = OcrText("Older Brother", Rect(60, 700, 200, 740), 36, 1)
        val plan = LabelLayout.plan(src, "Старший Брат", screen, null)
        val layout = LabelLayout.layout("Старший Брат", plan.textSize, plan.bounds.width() - 2 * plan.padX + 4, false, plan.centered)
        assertEquals(1, layout.lineCount)
    }

    @Test
    fun splitDialogueRowsBecomeOneParagraph() {
        val l1 = OcrText("You got lucky we caught you before you ran. If you had", Rect(200, 800, 1500, 840), 40, 1)
        val l1b = OcrText("punishment", Rect(1540, 800, 1760, 840), 40, 1)
        val l2 = OcrText("would've been doubled by the time we caught up to you.", Rect(200, 850, 1400, 890), 40, 1)
        val name = OcrText("Sinclair", Rect(60, 760, 160, 790), 30, 1)
        val paragraphs = Paragraphs.build(listOf(l1, l2, l1b, name))
        val big = paragraphs.maxByOrNull { it.text.length }!!
        assertEquals("You got lucky we caught you before you ran. If you had punishment would've been doubled by the time we caught up to you.", big.text)
        assertEquals(Rect(200, 800, 1760, 890), big.bounds)
        assertEquals(2, paragraphs.size)
    }

    @Test
    fun scrolledListIsSeenUnderALabel() {
        val bmp = android.graphics.Bitmap.createBitmap(200, 100, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.BLACK)
        for (y in 40 until 50) for (x in 20 until 180) bmp.setPixel(x, y, android.graphics.Color.WHITE)
        val box = Rect(10, 30, 190, 60)
        val before = FrameTools.regionSignature(bmp, box)
        assertEquals(0, FrameTools.signatureDiff(before, FrameTools.regionSignature(bmp, box)))
        bmp.eraseColor(android.graphics.Color.BLACK)
        for (y in 52 until 62) for (x in 20 until 180) bmp.setPixel(x, y, android.graphics.Color.WHITE)
        assertTrue(FrameTools.signatureDiff(before, FrameTools.regionSignature(bmp, box)) > 14)
    }
}
