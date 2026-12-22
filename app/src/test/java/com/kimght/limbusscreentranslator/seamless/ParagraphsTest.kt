package com.kimght.limbusscreentranslator.seamless

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ParagraphsTest {
    @Test
    fun splitsFarApartWords() {
        val words = listOf(
            "Summary" to Rect(0, 0, 120, 30), "Skill" to Rect(210, 0, 270, 30),
            "E.G.O" to Rect(390, 0, 460, 30), "Sanity" to Rect(570, 0, 660, 30),
            "Inflict" to Rect(700, 0, 780, 30), "1" to Rect(790, 0, 800, 30),
            "Rupture" to Rect(830, 0, 920, 30),
        )
        val parts = Paragraphs.splitAtGaps(words, 30).map { it.first }
        assertEquals(listOf("Summary", "Skill", "E.G.O", "Sanity Inflict 1 Rupture"), parts)
    }
}
