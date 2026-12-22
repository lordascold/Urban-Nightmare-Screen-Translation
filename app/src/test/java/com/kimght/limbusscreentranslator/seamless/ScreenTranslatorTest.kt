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

    /** Game picture 1000x500: dialogue box from x=190, y>=300; plates and captions at the left edge. */
    private val area = Rect(0, 0, 1000, 500)
    private fun at(text: String, l: Int, t: Int, r: Int, b: Int, lines: Int = 1) =
        OcrBlock(OcrText(text, Rect(l, t, r, b), (b - t) / lines, lines), emptyList())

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

        // Title screen and menus: nothing, even with a slogan that also occurs in the story.
        val menu = translator.translate(
            listOf(
                at("FACE THE SIN, SAVE THE E.G.O", 350, 360, 650, 380),
                at("Guard", 450, 100, 520, 120),
                at("Hohenheim", 60, 330, 140, 350),
                at("Every skill consists of at least 1 Coin.", 190, 400, 600, 420),
            ),
            area, now = 1_000,
        )
        assertTrue("menu translated: $menu", menu.isEmpty())

        // A story scene: the first line, its place caption.
        val first = translator.translate(
            listOf(
                at("District 4 - LC Branch Entryway", 20, 10, 140, 30),
                at("Gregor lights his cigarette and takes a drag bef", 190, 400, 800, 440, lines = 2),
                at("12,450", 900, 10, 960, 30),
            ),
            area, now = 2_000,
        ).associate { it.source.text to InfoText.plain(it.text) }
        assertEquals("Внутри филиала «Лоботомии» 4-го Района", first["District 4 - LC Branch Entryway"])
        assertEquals(
            "Грегор поджигает сигарету, затягивается и медленно выдыхает дым.",
            first["Gregor lights his cigarette and takes a drag bef"],
        )
        assertEquals(null, first["12,450"])

        // Next line just starting (typewriter), speaker plate in a decorative font, its title.
        val second = translator.translate(
            listOf(
                at("They'd have", 190, 400, 300, 420),
                at("Hohenhelm", 60, 330, 140, 350),
                at("Grade 8 Fixer", 40, 310, 130, 322),
            ),
            area, now = 3_000,
        ).associate { it.source.text to InfoText.plain(it.text) }
        assertEquals("Их жизнь сложилась бы гораздо лучше, пойди они работать на какую-нибудь охранную компанию…", second["They'd have"])
        assertEquals("Гогенгейм", second["Hohenhelm"])
        assertEquals("Корректировщица 8 ранга", second["Grade 8 Fixer"])

        // Narration centred in the box, the next line of the scene; a short speaker name.
        val third = translator.translate(
            listOf(
                at("Being a soldier is all they've ever known.", 380, 400, 620, 420),
                at("Yuri", 70, 330, 110, 350),
            ),
            area, now = 4_000,
        )
        val narration = third.first { it.source.text.startsWith("Being") }
        assertTrue(narration.text.startsWith("Всю свою жизнь они были военными."))
        assertTrue(narration.storyLine && narration.partial)
        assertTrue("typewriter area covered", narration.source.bounds.width() >= 500)
        assertEquals("Юри", third.first { it.source.text == "Yuri" }.text)

        // Long after the scene: back in the menus, a name on the left edge stays English.
        val later = translator.translate(listOf(at("Hohenheim", 60, 330, 140, 350)), area, now = 60_000)
        assertTrue(later.isEmpty())

        // Dante's Notes: the list of topics, then a page (bullets plus a wrapped tail row).
        val notes = ScreenTranslator(strings, settings)
        val list = notes.translate(
            listOf(
                at("The City", 60, 60, 160, 80), at("Limbus Company", 60, 100, 200, 120),
                at("The LCB", 60, 140, 150, 160), at("The LCC", 60, 180, 150, 200),
            ),
            area, now = 100_000,
        ).associate { it.source.text to InfoText.plain(it.text) }
        assertEquals("Город", list["The City"])
        assertEquals("ЛКБ", list["The LCB"])

        val page = notes.translate(
            listOf(
                at("Limbus Company", 60, 100, 200, 120),
                at("- Limbus Company: The place I work for.", 400, 100, 800, 120),
                at("- It's a name that should be the most closely related to me... but it's", 400, 130, 900, 150),
                at("also the hardest to describe for me.", 400, 160, 700, 180),
                at("Cause... they won't tell me anything. I didn't join the company of my own accord.", 400, 190, 950, 210),
            ),
            area, now = 101_000,
        )
        // Line by line: each bullet gets its own translation, the wrapped tail row included.
        val byText = page.filter { it.storyLine }.associate { it.source.bounds.top to it }
        assertEquals("- Limbus Company: место, где я работаю.", byText[100]?.text)
        val bullet2 = byText[130]!!
        assertTrue(bullet2.text.startsWith("- Название, которое"))
        assertTrue("wrapped row covered: ${bullet2.source.bounds}", bullet2.source.bounds.bottom >= 180)
        assertTrue(byText[190]!!.text.startsWith("Потому что…"))
        assertTrue(page.all { !it.storyLine || it.note })
        assertEquals("Limbus Company", page.first { !it.storyLine }.text)

        // The topic list beside the page: its rows are titles, never the start of a note page,
        // even when a note has a line that reads the same.
        val listed = notes.translate(
            listOf(
                at("• The City", 52, 57, 100, 64), at("• Limbus Company", 52, 74, 120, 81),
                at("• The LCB", 52, 91, 100, 98), at("• The LCC", 52, 108, 100, 115),
                at("- Limbus Company: The place I work for.", 400, 100, 800, 120),
            ),
            area, now = 102_000,
        )
        assertTrue("list rows stay separate: $listed", listed.filter { it.source.bounds.left < 100 }.all { it.source.bounds.height() < 20 })

        // Leaving the notes for a story scene still works.
        val back = notes.translate(
            listOf(at("Gregor lights his cigarette and takes a drag bef", 190, 400, 800, 440, lines = 2)),
            area, now = 130_000,
        )
        assertEquals(1, back.size)

        assertEquals("[Удар] Ок", StringRepository.expandKeywords("[OnSucceedAttack] Ок", mapOf("OnSucceedAttack" to "Удар")))
        assertEquals("Урон x", TextStyler.clean("Урон <sprite name=\"Charge\"> x"))
    }

    @Test
    fun englishReferenceHasCantoTenAndGithubArchiveLayout() = runTest(timeout = 5.minutes) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = StringRepository(context)
        strings.ensureEnglish()
        val hits = strings.searchEnglish("A floor bristling with nails entered my vision", 5)
        assertTrue("canto 10 line not indexed: $hits", hits.any { "S1001B" in it.path })

        val zipFile = File.createTempFile("ghzip", ".zip")
        java.util.zip.ZipOutputStream(zipFile.outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("Limbus-Localization-Files-English/"))
            out.putNextEntry(java.util.zip.ZipEntry("Limbus-Localization-Files-English/StoryData/S1001B.json"))
            out.write("{}".toByteArray())
        }
        ZipFile(zipFile).use { assertEquals("Limbus-Localization-Files-English/", StringRepository.englishPrefix(it)) }
    }

    @Test
    fun sceneOpeningShortLineAndTwoRowCaption() = runTest(timeout = 5.minutes) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = StringRepository(context)
        strings.ensureEnglish()
        val key = PackKey.of("test", "c10")
        val sample = File(javaClass.classLoader!!.getResource("seamless/ru_s1044b.zip").toURI())
        ZipFile(sample).use { strings.storePack(key, it, "localize/") }
        val dir = Files.createTempDirectory("ds").toFile()
        val settings = SettingsRepository(PreferenceDataStoreFactory.create { File(dir, "s.preferences_pb") })
        settings.setActiveLocalizationId(key)
        val translator = ScreenTranslator(strings, settings)
        val game = Rect(0, 0, 1040, 480)

        // First frame of the scene (Canto 10): caption on two rows, half of row one under the lamp.
        val out = translator.translate(
            listOf(
                at("Suicide Vending", 75, 20, 198, 36),
                at("Machine Entrance", 72, 38, 196, 56),
                at("Dante", 100, 365, 140, 382),
                at("<Is everyone okay?>", 205, 390, 338, 407),
            ),
            game, now = 1_000,
        )
        val texts = out.map { it.text }
        assertTrue("short opening line: $texts", "<Все в порядке?>" in texts)
        assertTrue("caption: $texts", "Корпорация N, Вход в Автомат Самоубийств" in texts)
        val caption = out.first { it.text.startsWith("Корпорация") }
        assertTrue("caption covers both rows: ${caption.source.bounds}", caption.source.bounds.top <= 20 && caption.source.bounds.bottom >= 56)
    }

    @Test
    fun rpgDialogueWindowAndSpeaker() = runTest(timeout = 5.minutes) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = StringRepository(context)
        strings.ensureEnglish()
        val key = PackKey.of("test", "rpg")
        val sample = File(javaClass.classLoader!!.getResource("seamless/ru_rpg.zip").toURI())
        ZipFile(sample).use { strings.storePack(key, it, "localize/") }
        val dir = Files.createTempDirectory("ds").toFile()
        val settings = SettingsRepository(PreferenceDataStoreFactory.create { File(dir, "s.preferences_pb") })
        settings.setActiveLocalizationId(key)
        val translator = ScreenTranslator(strings, settings)

        // A speech window over the map, upper middle of the screen.
        val out = translator.translate(
            listOf(
                at("Yi Sang", 400, 80, 470, 98),
                OcrBlock(
                    OcrText(
                        "Dante. I am well aware that circumstances weigh heavily upon us... But ought we not hasten to find Meursault?",
                        Rect(400, 105, 800, 145), 20, 2,
                    ),
                    listOf(
                        OcrText("Dante. I am well aware that circumstances weigh heavily upon us...", Rect(400, 105, 800, 125), 20, 1),
                        OcrText("But ought we not hasten to find Meursault?", Rect(400, 125, 700, 145), 20, 1),
                    ),
                ),
            ),
            area, now = 1_000,
        )
        val texts = out.map { it.text }
        assertTrue("rpg line: $texts", texts.any { it.startsWith("Данте. Мне ведомо") })
        assertTrue("speaker: $texts", "И Сан" in texts)
    }

    @Test
    fun rpgFloorBoxAndBubble() = runTest(timeout = 5.minutes) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = StringRepository(context)
        strings.ensureEnglish()
        val key = PackKey.of("test", "rpg2")
        val sample = File(javaClass.classLoader!!.getResource("seamless/ru_rpg.zip").toURI())
        ZipFile(sample).use { strings.storePack(key, it, "localize/") }
        val dir = Files.createTempDirectory("ds").toFile()
        val settings = SettingsRepository(PreferenceDataStoreFactory.create { File(dir, "s.preferences_pb") })
        settings.setActiveLocalizationId(key)
        val translator = ScreenTranslator(strings, settings)
        val game = Rect(0, 0, 1040, 480)

        // Speech bubble over the map (frame of video 132501, t=4 s).
        val bubble = translator.translate(listOf(at("Intuition... reinforced by reason...", 750, 285, 860, 299)), game, now = 1_000)
        assertTrue("bubble: ${bubble.map { it.text }}", bubble.any { "Интуиция" in it.text })

        // Bottom box: portrait, name plate, two-row line.
        val box = translator.translate(
            listOf(
                at("Heathcliff", 280, 293, 340, 305),
                OcrBlock(
                    OcrText("Hah! That's child's play, lass! Lookee, it ain't no trouble reaching my elbo—", Rect(242, 330, 740, 368), 18, 2),
                    listOf(
                        OcrText("Hah! That's child's play, lass! Lookee, it ain't no trouble reaching my", Rect(242, 330, 740, 348), 18, 1),
                        OcrText("elbo—", Rect(242, 350, 280, 368), 18, 1),
                    ),
                ),
            ),
            game, now = 3_000,
        )
        val texts = box.map { it.text }
        assertTrue("box line: $texts", texts.any { it.startsWith("Ха! Да это раз плюнуть") })
        assertTrue("plate: $texts", "Хитклиф" in texts)
    }
    @Test
    fun cantoOpeningAndSuicideMachine() = runTest(timeout = 5.minutes) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = StringRepository(context)
        strings.ensureEnglish()
        val zipFile = File.createTempFile("pack", ".zip")
        java.util.zip.ZipOutputStream(zipFile.outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("localize/StoryData/S1003B.json"))
            out.write("""{"dataList":[{"id":0,"content":"<color=#293b95>Память плещется в жестяном ведре с ярлыком.</color>"}]}""".toByteArray())
            out.putNextEntry(java.util.zip.ZipEntry("localize/RPGSuicideBoxUI.json"))
            out.write(
                """{"dataList":[{"id":"rpg_suicidebox_main_screen_desc_default","content":"Покончить с собой значит признать, что жизнь так и не была понята.\nКаким же способом вы убьёте себя во имя самой жизни?"}]}""".toByteArray(),
            )
        }
        val key = PackKey.of("test", "machine")
        ZipFile(zipFile).use { strings.storePack(key, it, "localize/") }
        val dir = Files.createTempDirectory("ds").toFile()
        val settings = SettingsRepository(PreferenceDataStoreFactory.create { File(dir, "s.preferences_pb") })
        settings.setActiveLocalizationId(key)
        val translator = ScreenTranslator(strings, settings)
        val game = Rect(0, 0, 1280, 576)

        // A chapter opens with one line in the middle of a black screen (screenshot 132570).
        val opening = translator.translate(listOf(at("Memory sloshes within a tin bucket bearing a label.", 373, 277, 907, 300)), game, now = 1_000)
        assertTrue("opening: ${opening.map { it.text }}", opening.any { "Память плещется" in it.text })

        // The machine's red screen: the question is one four-row block (screenshot 132569).
        val machine = translator.translate(
            listOf(
                at(
                    "To end one's own life is to confess that life was never truly understood. By what means, then, will you kill yourself as a dedication to life itself?",
                    380, 142, 900, 238, lines = 4,
                ),
                at("Liquidation (Reset)", 300, 410, 380, 445, lines = 2),
            ),
            game, now = 60_000,
        )
        assertTrue("machine: ${machine.map { it.text }}", machine.any { it.text.startsWith("Покончить с собой") })
    }
    @Test
    fun identityScreen() = runTest(timeout = 5.minutes) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = StringRepository(context)
        strings.ensureEnglish()
        val key = PackKey.of("test", "info")
        val sample = File(javaClass.classLoader!!.getResource("seamless/ru_info.zip").toURI())
        ZipFile(sample).use { strings.storePack(key, it, "localize/") }
        val dir = Files.createTempDirectory("ds").toFile()
        val settings = SettingsRepository(PreferenceDataStoreFactory.create { File(dir, "s.preferences_pb") })
        settings.setActiveLocalizationId(key)
        val translator = ScreenTranslator(strings, settings)
        val game = Rect(0, 0, 2000, 923)
        fun line(text: String, l: Int, t: Int, r: Int, b: Int) = OcrText(text, Rect(l, t, r, b), b - t, 1)
        fun block(vararg ls: OcrText) = OcrBlock(
            OcrText(ls.joinToString(" ") { it.text }, Rect(ls[0].bounds).apply { ls.forEach { union(it.bounds) } }, ls[0].lineHeight, ls.size),
            ls.toList(),
        )

        // Screenshot 132642: the Skill tab of Yi Sang's "LCE E.G.O:: Dimension Shredder".
        val tabs = listOf(
            block(line("Summary", 1055, 296, 1180, 330)), block(line("Skill", 1272, 298, 1335, 330)),
            block(line("E.G.O", 1457, 298, 1522, 330)), block(line("Sanity", 1630, 296, 1718, 330)),
        )
        val shown = translator.translate(
            tabs + listOf(
                block(line("Yi Sang", 1030, 40, 1290, 90)),
                block(line("LCE E.G.O:: Dimension Shredder", 1145, 88, 1860, 140)),
                block(line("Level Up", 1458, 198, 1572, 232)),
                block(line("Uptie", 1712, 198, 1778, 232)),
                block(line("Passives", 866, 452, 990, 486)),
                block(line("Skill1", 1110, 390, 1165, 412)),
                block(line("Defense", 1718, 390, 1805, 412)),
                block(line("Atk Weight", 1318, 560, 1418, 582)),
                block(line("Dimensional Slice", 1210, 500, 1445, 532)),
                block(line("[On Use] Consume 2 Charge Count to gain Coin Power +1", 1035, 625, 1705, 655)),
                block(
                    line("[On Hit] Gain +6 Charge Count (once per Skill)", 1104, 685, 1678, 715),
                    line("[On Hit] Inflict 1", 1104, 717, 1290, 747),
                    line("Rupture", 1319, 717, 1412, 747),
                    line("[On Hit] Consume 1 Dimensional Castaway to Reuse this", 1104, 748, 1797, 778),
                    line("Coin (once per Skill)", 1104, 780, 1340, 810),
                ),
            ),
            game, now = 1_000,
        )
        val byText = shown.associate { it.source.text to InfoText.plain(it.text) }
        println("INFO " + byText)
        assertEquals("Вкратце", byText["Summary"])
        assertEquals("Пассивки", byText["Passives"])
        assertEquals("Атака 1", byText["Skill1"])
        assertTrue(byText.toString(), byText.values.any { "Наносит 1 Разрыв" in it })
        assertTrue(byText.toString(), byText.keys.none { it == "Rupture" })

        // OCR slips in the common words of skills ("Charqe", "Skil", "Dimensiona1"), and the
        // passive with its two paragraphs: the Identity's own strings are matched first.
        val noisy = translator.translate(
            tabs + listOf(
                block(line("LCE E.G.O:: Dimension Shredder", 1145, 88, 1860, 140)),
                block(
                    line("[On Hit] Gain +6 Charqe Count (once per Skil)", 1104, 685, 1678, 715),
                    line("[On Hit] Consume 1 Dimensiona1 Castaway to Reuse this", 1104, 717, 1797, 747),
                    line("Coin (once per Skill)", 1104, 749, 1340, 779),
                ),
            ),
            game, now = 1_500,
        ).associate { it.source.text to InfoText.plain(it.text) }
        assertTrue(noisy.toString(), noisy.values.any { it.startsWith("[При ударе] Повышает счётчик своего Заряда на 6") })
        assertTrue(noisy.toString(), noisy.values.any { "вновь подкинуть эту монету" in it })
        val passive = translator.translate(
            tabs + listOf(
                block(line("Open Alley", 1062, 532, 1186, 560)),
                block(
                    line("Gain 1 Charge Potency every time this unit consumes 10 cumulative", 1043, 585, 1822, 615),
                    line("Charge Count in this Encounter", 1043, 622, 1417, 652),
                ),
                block(
                    line("When another ally's Skill hits an enemy: At Attack End, consume 1", 1043, 697, 1771, 727),
                    line("Dimensional Castaway to activate \"Dimensional Slice\" against the said", 1068, 733, 1852, 763),
                    line("target; then, gain 1 Quadricolor Dimensions", 1043, 770, 1549, 800),
                ),
            ),
            game, now = 1_800,
        ).associate { it.source.text to InfoText.plain(it.text) }
        assertTrue(passive.toString(), passive.values.any { it.startsWith("Получает 1 силу Заряда") && "Четырёхцветные измерения" in it })

        // OCR joined the tabs into one line and cut "Level Up" off its arrow: still this screen.
        val joinedTabs = translator.translate(
            listOf(
                block(line("Summary Skill E.G.O Sanity", 1055, 296, 1718, 330)),
                block(line("Level Up", 1458, 198, 1572, 232)), block(line("Uptie", 1712, 198, 1778, 232)),
            ),
            game, now = 2_000,
        ).associate { it.source.text to InfoText.plain(it.text) }
        assertEquals("Связать", joinedTabs["Uptie"])
        assertTrue(joinedTabs.toString(), joinedTabs.values.none { '\n' in it })
        assertEquals("Рассечение пространства", byText["Dimensional Slice"])
        assertTrue(byText.toString(), byText.keys.none { it == "Yi Sang" })
        assertTrue(byText.toString(), byText.values.any { "Разрыв измерений" in it })
        assertTrue(byText.toString(), byText.values.any { it.startsWith("[При использовании] Тратит 2 единицы счётчика своего Заряда") })
        val reuse = shown.firstOrNull { "Пространственный выброс" in InfoText.plain(it.text) }
        assertTrue(byText.toString(), reuse != null && reuse.source.lineCount == 2)

        // The story is untouched by these strings, and the mode ends once the screen is gone.
        val later = translator.translate(listOf(block(line("Dimensional Slice", 1210, 500, 1445, 532))), game, now = 30_000)
        assertTrue(later.toString(), later.isEmpty())
    }
    @Test
    fun egoSanityAndStatusPopup() = runTest(timeout = 5.minutes) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = StringRepository(context)
        strings.ensureEnglish()
        val key = PackKey.of("test", "info2")
        val sample = File(javaClass.classLoader!!.getResource("seamless/ru_info.zip").toURI())
        ZipFile(sample).use { strings.storePack(key, it, "localize/") }
        val dir = Files.createTempDirectory("ds").toFile()
        val settings = SettingsRepository(PreferenceDataStoreFactory.create { File(dir, "s.preferences_pb") })
        settings.setActiveLocalizationId(key)
        val translator = ScreenTranslator(strings, settings)
        val game = Rect(0, 0, 2000, 923)
        fun line(text: String, l: Int, t: Int, r: Int, b: Int) = OcrText(text, Rect(l, t, r, b), b - t, 1)
        fun one(text: String, l: Int, t: Int, r: Int, b: Int) = OcrBlock(line(text, l, t, r, b), listOf(line(text, l, t, r, b)))
        fun many(vararg ls: OcrText) = OcrBlock(
            OcrText(ls.joinToString(" ") { it.text }, Rect(ls[0].bounds).apply { ls.forEach { union(it.bounds) } }, ls[0].lineHeight, ls.size),
            ls.toList(),
        )
        val tabs = listOf(
            one("Summary", 1055, 296, 1180, 330), one("Skill", 1272, 298, 1335, 330),
            one("E.G.O", 1457, 298, 1522, 330), one("Sanity", 1630, 296, 1718, 330),
        )

        // Screenshot 132654: Wishing Cairn's Corrosion.
        val corrosion = translator.translate(
            tabs + listOf(
                one("Wishing Cairn", 1605, 92, 1860, 130),
                one("Sanity Cost", 1398, 198, 1548, 228), one("Threadspin", 1690, 200, 1808, 228),
                one("Awakening", 856, 452, 1000, 482), one("Corrosion", 862, 536, 996, 566),
                one("Ineff.", 536, 682, 588, 706), one("Fatal", 782, 682, 836, 706),
                many(line("[Indiscriminate]", 1035, 625, 1210, 653), line("Targets randomly", 1035, 662, 1234, 690)),
                many(line("[On Hit] Inflict 1 Sloth Fragility", 1104, 722, 1480, 752), line("[Heads Hit] Inflict 2 Paralyze", 1104, 754, 1467, 784)),
            ),
            game, now = 1_000,
        ).associate { it.source.text to InfoText.plain(it.text) }
        println("EGO $corrosion")
        assertEquals("Камни желаний", corrosion["Wishing Cairn"])
        assertEquals("Коррозия", corrosion["Corrosion"])
        assertEquals("Пробуждение", corrosion["Awakening"])
        assertTrue(corrosion.toString(), corrosion.values.any { "Случайная цель" in it })
        assertTrue(corrosion.toString(), corrosion.values.any { "Уязвимость к Лености" in it })
        assertTrue(corrosion.toString(), corrosion.values.any { "Паралича" in it })

        // Screenshot 132656: the Sanity tab.
        val sanity = translator.translate(
            tabs + listOf(
                one("Panic Types", 1050, 406, 1198, 436),
                many(line("·Panic Effects", 1225, 467, 1375, 495), line("Does not act for this turn.", 1225, 504, 1498, 532)),
                one("Panic", 1080, 612, 1166, 644),
                one("Base factors increasing Sanity", 1048, 716, 1400, 744),
                many(
                    line("·Increases after winning a Clash based on the Clash count", 1032, 776, 1678, 806),
                    line("(Base Value is 10, raised by 20% per Clash count after 1)", 1032, 812, 1620, 842),
                ),
            ),
            game, now = 2_000,
        ).associate { it.source.text to InfoText.plain(it.text) }
        println("SANITY $sanity")
        assertTrue(sanity.toString(), sanity.values.any { "Не действует" in it })
        assertTrue(sanity.toString(), sanity.values.any { "Базовое количество: 10, увеличивается на 20%" in it })

        // Video 132661: an Identity at max level (MAX / IV / MAX, no Level Up / Uptie), the tabs
        // misread ("E.G.0", "Skil"), "Sanity Cost 10" read as one line with its number.
        val translator2 = ScreenTranslator(strings, settings)
        fun worded(text: String, l: Int, t: Int, r: Int, b: Int): OcrText {
            val parts = text.split(' ')
            val w = (r - l) / parts.size
            val words = parts.mapIndexed { i, p -> OcrWord(p, Rect(l + i * w, t, l + (i + 1) * w - 8, b)) }
            return OcrText(text, Rect(l, t, r, b), b - t, 1, words)
        }
        val maxLevel = translator2.translate(
            listOf(
                one("MAX", 1440, 100, 1520, 130), one("IV", 1600, 95, 1650, 135),
                one("Summary", 1055, 296, 1180, 330), one("Skil", 1272, 298, 1335, 330),
                one("E.G.0", 1457, 298, 1522, 330), one("Sanity", 1630, 296, 1718, 330),
                one("Passives", 856, 452, 1000, 482), one("Status", 60, 760, 160, 790), one("Resistances", 520, 760, 680, 790),
            ),
            game, now = 50_000,
        ).associate { it.source.text to InfoText.plain(it.text) }
        println("MAX $maxLevel")
        assertEquals("Вкратце", maxLevel["Summary"])
        assertEquals("Пассивки", maxLevel["Passives"])
        assertTrue(maxLevel.toString(), maxLevel["Skil"] != null && maxLevel["E.G.0"] != null)
        assertEquals(maxLevel["E.G.0"], maxLevel["E.G.0"]!!.uppercase())
        val cost = translator2.translate(
            tabs.map { it } + listOf(OcrBlock(worded("Sanity Cost 10", 1398, 198, 1600, 228), listOf(worded("Sanity Cost 10", 1398, 198, 1600, 228)))),
            game, now = 51_000,
        )
        val costLabel = cost.firstOrNull { it.source.text == "Sanity Cost" }
        assertTrue(cost.map { it.source.text to it.text }.toString(), costLabel != null && costLabel.source.bounds.right < 1600)

        // Screenshot 132646: the Charge pop-up over the passives.
        val popup = translator.translate(
            tabs + listOf(
                one("Charge", 1270, 414, 1372, 444),
                many(
                    line("Resource used by certain skills for", 1241, 460, 1603, 488),
                    line("additional effects. Its Count can go up to", 1241, 492, 1669, 520),
                    line("20. Count lowers by 1 at the end of each", 1241, 524, 1665, 552),
                    line("turn.", 1241, 556, 1290, 584),
                ),
                one("Open Alley", 1062, 532, 1186, 560),
                many(
                    line("When another ally's Skill hits an enemy: At Attack End, consume 1", 1043, 697, 1771, 727),
                    line("Dimensional Castaway to activate \"Dimensional Slice\" against the said", 1068, 733, 1852, 763),
                    line("target; then, gain 1 Quadricolor Dimensions", 1043, 770, 1549, 800),
                ),
            ),
            game, now = 3_000,
        ).associate { it.source.text to InfoText.plain(it.text) }
        println("POPUP $popup")
        assertEquals("Заряд", popup["Charge"])
        assertEquals("Открытая аллея", popup["Open Alley"])
        assertTrue(popup.toString(), popup.values.any { it.startsWith("Максимальный счётчик: 20") })
    }
}
