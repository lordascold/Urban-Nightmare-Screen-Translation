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
        val plan = LabelLayout.plan(src, text, screen, 3)
        assertTrue(plan.dialogue)
        assertTrue(plan.tier in 2..3)
        assertTrue(plan.bounds.top <= 800 && plan.bounds.bottom >= 920)
    }
}
