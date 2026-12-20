package com.kimght.limbusscreentranslator.seamless

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** End-to-end over the bundled English script: index it, then find lines from noisy "OCR". */
@RunWith(RobolectricTestRunner::class)
class ReferenceRepositoryTest {

    @Test
    fun findsLinesInBundledScript() = runTest(timeout = kotlin.time.Duration.parse("5m")) {
        val repo = ReferenceRepository(ApplicationProvider.getApplicationContext())
        val count = repo.ensureReady()
        assertTrue("indexed $count lines", count > 50_000)

        val ocr = TextNormalizer.normalize("This isnt supposed to be a downtovvn marketplace or anything. Its gotten way too n0isy here.")
        val match = LineMatcher.best(ocr, repo.candidates(ocr, null))!!
        assertEquals("4D201B", match.scenarioCode)
        assertEquals(2, match.lineIndex)

        // Next line, with the previous match as context and a typewriter-cut prefix.
        val next = TextNormalizer.normalize("...Nine was the right amou")
        val m2 = LineMatcher.best(next, repo.candidates(next, match), match)!!
        assertEquals("4D201B", m2.scenarioCode)
        assertEquals(3, m2.lineIndex)
    }
}
