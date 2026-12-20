package com.kimght.limbusscreentranslator.seamless

import android.graphics.Rect
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.kimght.limbusscreentranslator.data.datastore.SettingsRepository
import com.kimght.limbusscreentranslator.domain.model.PackKey
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.time.Duration.Companion.minutes

/**
 * End-to-end over the bundled English strings and a sample of a real Russian pack
 * (Crescent Corporation): UI label, battle hint and a story line with OCR noise / typewriter cut.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenTranslatorTest {

    private fun piece(text: String, lines: Int = 1) = OcrText(text, Rect(0, 0, 100, 20), 20, lines)
    private var y = 0
    private fun block(text: String, lines: Int = 1): OcrBlock {
        // Each block on its own row far apart, so paragraphs don't merge them.
        val p = OcrText(text, Rect(0, y, 100, y + 20), 20, lines)
        y += 200
        return OcrBlock(p, emptyList())
    }

    @Test
    fun translatesWholeScreen() = runTest(timeout = 5.minutes) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = StringRepository(context)
        val count = strings.ensureEnglish()
        assertTrue("indexed $count strings", count > 50_000)

        val key = PackKey.of("test", "ru")
        val sample = File(javaClass.classLoader!!.getResource("seamless/ru_sample.zip").toURI())
        ZipFile(sample).use { strings.storePack(key, it, "localize/") }
        assertTrue(strings.hasPack(key))

        val dir = Files.createTempDirectory("ds").toFile()
        val settings = SettingsRepository(PreferenceDataStoreFactory.create { File(dir, "s.preferences_pb") })
        settings.setActiveLocalizationId(key)

        val translator = ScreenTranslator(strings, settings)
        val out = translator.translate(
            listOf(
                block("Guard"),
                block("District 4 - LC Branch Entryway"),
                block("Gregor lights his cigarette and takes a drag bef", lines = 2),
                block("Every skill consists of at least 1 Coin."),
                block("12,450"),
            ),
        ).associate { it.source.text to it.text }

        // Story only: menus and battle text stay as the game shows them.
        assertEquals(null, out["Guard"])
        assertEquals(null, out["Every skill consists of at least 1 Coin."])
        assertEquals("Внутри филиала «Лоботомии» 4-го Района", out["District 4 - LC Branch Entryway"])
        assertEquals(
            "Грегор поджигает сигарету, затягивается и медленно выдыхает дым.",
            out["Gregor lights his cigarette and takes a drag bef"],
        )
        assertEquals(null, out["12,450"])

        assertEquals("[Удар] Ок", StringRepository.expandKeywords("[OnSucceedAttack] Ок", mapOf("OnSucceedAttack" to "Удар")))
        assertEquals("Урон x", TextStyler.clean("Урон <sprite name=\"Charge\"> x"))
    }
}
