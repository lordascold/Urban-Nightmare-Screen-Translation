package com.kimght.limbusscreentranslator.seamless

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LineMatcherTest {

    private fun c(code: String, i: Int, text: String) =
        ReferenceCandidate("StoryData/$code|dataList/$i/content", TextNormalizer.normalize(text))

    private val script = listOf(
        c("4D201B", 0, "Flowers fell, and all things began to make busy steps."),
        c("4D201B", 1, "More people are visiting us each day, and twice the noise fills the air."),
        c("4D201B", 2, "This isn't supposed to be a downtown marketplace or anything. It's gotten way too noisy here."),
        c("4D201B", 3, "...Nine was the right amount of people."),
    )

    @Test
    fun normalizeDropsTagsPunctuationAndCase() {
        assertEquals("its gotten way too noisy", TextNormalizer.normalize("<color=#fff>It’s</color> gotten — way too NOISY!"))
    }

    @Test
    fun danteSpeechInAngleBracketsIsText() {
        assertEquals(
            "kngh just wait til i get the the likes of you will be no match for",
            TextNormalizer.normalize("<Kngh… Just wait ‘til I get the ■■■■■■… The likes of you will be no match for…>"),
        )
        assertEquals("hi there", TextNormalizer.normalize("<color=#ff0000>hi</color> <sprite name=\"Charge\">there"))
    }

    @Test
    fun matchesNoisyOcr() {
        val ocr = TextNormalizer.normalize("More peop1e are visiting us each day, and twice the n0ise fills the air")
        val m = LineMatcher.best(ocr, script)!!
        assertEquals(1, m.order)
        assertTrue(!m.partial)
    }

    @Test
    fun matchesTypewriterPrefix() {
        val ocr = TextNormalizer.normalize("This isn't supposed to be a down")
        val m = LineMatcher.best(ocr, script)!!
        assertEquals(2, m.order)
        assertTrue(m.partial)
    }

    @Test
    fun rejectsUnrelatedText() {
        assertNull(LineMatcher.best(TextNormalizer.normalize("Battle start skill power coin"), script))
    }

    @Test
    fun prefersNextLineOfCurrentScenario() {
        val dup = script + c("9X999A", 7, "Nine was the right amount of people.")
        val prev = LineMatch("StoryData/4D201B|dataList/2/content", 1.0, false)
        val m = LineMatcher.best(TextNormalizer.normalize("Nine was the right amount of people."), dup, prev)!!
        assertEquals("StoryData/4D201B", m.file)
    }

    @Test
    fun searchTermsPickLongWords() {
        assertEquals(listOf("marketplace", "supposed", "downtown"), TextNormalizer.searchTerms("this isnt supposed to be a downtown marketplace", 3))
    }
}
