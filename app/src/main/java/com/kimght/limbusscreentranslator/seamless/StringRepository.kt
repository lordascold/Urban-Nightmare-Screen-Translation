package com.kimght.limbusscreentranslator.seamless

import android.content.Context
import androidx.room.Room
import com.kimght.limbusscreentranslator.data.serialization.PackParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * English strings of the whole game (bundled asset) and the translated strings of installed packs,
 * joined by their path in the localization files.
 */
@Singleton
class StringRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) : PackStringsSink {
    private val db: SeamlessDatabase by lazy {
        Room.databaseBuilder(context, SeamlessDatabase::class.java, SeamlessDatabase.NAME)
            .fallbackToDestructiveMigration(true)
            .build()
    }
    private val dao get() = db.dao()
    private val mutex = Mutex()
    private val prefs by lazy { context.getSharedPreferences("seamless_strings", Context.MODE_PRIVATE) }

    private val downloadedEnglish get() = File(context.filesDir, "en_ref.zip")
    private val refreshMutex = Mutex()

    /**
     * Opens the English reference: the copy downloaded from GitHub when there is one (new Cantos arrive
     * without an app update), otherwise the bundled asset. Returns the zip file, its JSON prefix and
     * whether the file is a temporary copy to delete.
     */
    private fun openEnglish(): Triple<File, String, Boolean> {
        val dl = downloadedEnglish
        if (dl.isFile && prefs.getString(KEY_EN_SHA, null) != null) {
            val prefix = runCatching { ZipFile(dl).use { englishPrefix(it) } }.getOrNull()
            if (prefix != null) return Triple(dl, prefix, false)
        }
        val tmp = File(context.cacheDir, "copy_${System.nanoTime()}_$ASSET")
        context.assets.open(ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        return Triple(tmp, "EN/", true)
    }

    /**
     * Checks GitHub for a newer English dump (the same reference the RU packs are built from) and
     * downloads it. At most once per [CHECK_INTERVAL_MS] unless [force]. Returns true if it changed.
     */
    suspend fun refreshEnglish(force: Boolean = false): Boolean = refreshMutex.withLock {
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (!force && now - prefs.getLong(KEY_EN_CHECKED, 0) < CHECK_INTERVAL_MS) return@withContext false
            runCatching {
                val sha = httpText(LATEST_COMMIT_URL, "application/vnd.github.sha").trim()
                require(sha.length in 40..64 && sha.all { it.isLetterOrDigit() })
                prefs.edit().putLong(KEY_EN_CHECKED, now).apply()
                if (sha == prefs.getString(KEY_EN_SHA, null) && downloadedEnglish.isFile) return@runCatching false
                val tmp = File(context.cacheDir, "en_ref_download.zip")
                download(ARCHIVE_URL, tmp)
                val ok = runCatching {
                    ZipFile(tmp).use { zip ->
                        val prefix = englishPrefix(zip) ?: return@use false
                        zip.entries().asSequence().count { it.name.startsWith(prefix + "StoryData/") } > 300
                    }
                }.getOrDefault(false)
                if (!ok) {
                    tmp.delete(); return@runCatching false
                }
                mutex.withLock {
                    downloadedEnglish.delete()
                    check(tmp.renameTo(downloadedEnglish))
                    prefs.edit().putString(KEY_EN_SHA, sha).apply()
                }
                true
            }.getOrDefault(false)
        }
    }

    private fun httpText(url: String, accept: String): String {
        val c = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 15_000
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "UrbanNightmare")
        }
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }

    private fun download(url: String, out: File) {
        val c = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "UrbanNightmare")
        }
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            c.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
        } finally {
            c.disconnect()
        }
    }

    /** Imports the English strings once per app version and English dump. Returns the number of strings. */
    suspend fun ensureEnglish(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val appVersion = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            val version = "$appVersion:${prefs.getString(KEY_EN_SHA, null) ?: "asset"}"
            // The keyword names file arrived with 3.0: an index built before it is built again.
            if (prefs.getString(KEY_EN_SOURCE, null) == version && dao.enCount() > 0 && englishKeywordFile.isFile) return@withContext dao.enCount()
            dao.clearEn()
            labelCache = null
            infoLabelCache = null
            ownedCache.clear()
            val (file, prefix, temporary) = openEnglish()
            ZipFile(file).use { zip ->
                // [Keyword] tokens are shown by the game as their names ("[OnSucceedAttack]" -> "[On Hit]").
                val keywords = HashMap<String, String>()
                // Skills and passives show keywords as the plain name ("Charge") and timings as
                // the tag ("[On Hit]").
                val infoKeywords = HashMap<String, String>()
                val infoRank = HashMap<String, Int>()
                forEachJson(zip, prefix) { file, json ->
                    if (file.startsWith("BattleKeywords")) {
                        for ((path, text) in JsonFlattener.flatten(file, json)) {
                            keywordId(path)?.let { keywords.putIfAbsent(it, text) }
                        }
                    }
                    if (isKeywordFile(file)) {
                        // The base files name a keyword the way the Identity screen shows it; event
                        // variants only fill in what they lack.
                        val rank = when (file) { "SkillTag" -> 0; "Bufs", "BattleKeywords" -> 1; else -> 2 }
                        for ((path, text) in JsonFlattener.flatten(file, json)) {
                            val id = nameId(path) ?: continue
                            if (rank < (infoRank[id] ?: 3)) {
                                infoKeywords[id] = text; infoRank[id] = rank
                            }
                        }
                    }
                }
                val batch = ArrayList<EnStringEntity>(4096)
                forEachJson(zip, prefix) { file, json ->
                    val info = isInfo(file)
                    if (!isStory(file) && !info && !file.startsWith(UI_FILE)) return@forEachJson
                    for ((path, raw) in JsonFlattener.flatten(file, json)) {
                        if (file.startsWith(UI_FILE) && !isNotePath(path)) continue
                        if (info && !isInfoPath(path)) continue
                        val text = if (info) expandInfoKeywords(raw, infoKeywords) else expandKeywords(raw, keywords)
                        val norm = TextNormalizer.normalize(text)
                        if (norm.none { it in 'a'..'z' }) continue
                        batch += EnStringEntity(path = path, normalized = norm)
                        // Dante's Notes: each bullet is shown as its own paragraph, index them one by one
                        // ("path#2"); packs that keep the same line breaks get line-by-line translations.
                        if (isNotePath(path) && '\n' in text) {
                            text.split('\n').forEachIndexed { i, line ->
                                val n = TextNormalizer.normalize(line)
                                if (n.count { it == ' ' } >= 2) batch += EnStringEntity(path = "$path#$i", normalized = n)
                            }
                        }
                    }
                    if (batch.size >= 4000) {
                        dao.insertEn(batch); batch.clear()
                    }
                }
                if (batch.isNotEmpty()) dao.insertEn(batch)
                // Names of keywords and timing tags (by id), kept to find them among the words on screen.
                runCatching {
                    englishKeywordFile.writeText(infoKeywords.entries.joinToString("\n") { (id, name) ->
                        "$id\t${infoRank[id]}\t${name.replace('\n', ' ').replace('\t', ' ')}"
                    })
                }
                englishKeywordCache = null
            }
            if (temporary) file.delete()
            prefs.edit().putString(KEY_EN_SOURCE, version).apply()
            dao.enCount()
        }
    }

    /** Called by the pack installer while the downloaded archive is open. */
    override suspend fun storePack(localizationId: String, archive: ZipFile, languageDirPrefix: String) {
        withContext(Dispatchers.IO) {
            keywordCache.remove(localizationId)
            infoKeywordCache.remove(localizationId)
            dao.clearTr(localizationId)
            val batch = ArrayList<TrStringEntity>(4096)
            val enLines = englishNoteLineCounts()
            forEachJson(archive, languageDirPrefix) { file, json ->
                for ((path, text) in JsonFlattener.flatten(file, json)) {
                    if (text.none { it.isLetter() }) continue
                    batch += TrStringEntity(localizationId, path, text)
                    // Dante's Notes line by line, when the pack kept the English line breaks.
                    val canon = canonicalPath(path)
                    if ('\n' in text && isNotePath(canon)) {
                        val parts = text.split('\n')
                        if (parts.size == enLines[canon]) {
                            parts.forEachIndexed { i, line ->
                                if (line.any { it.isLetter() }) batch += TrStringEntity(localizationId, "$canon#$i", line)
                            }
                        }
                    }
                }
                if (batch.size >= 4000) {
                    dao.insertTr(batch); batch.clear()
                }
            }
            if (batch.isNotEmpty()) dao.insertTr(batch)
        }
    }

    /** Number of lines of every multi-line English note string, by path. */
    private fun englishNoteLineCounts(): Map<String, Int> {
        val out = HashMap<String, Int>()
        var opened: Triple<File, String, Boolean>? = null
        runCatching {
            val (file, prefix, _) = openEnglish().also { opened = it }
            ZipFile(file).use { zip ->
                forEachJson(zip, prefix) { file, json ->
                    if (!isNote(file) && !file.startsWith(UI_FILE)) return@forEachJson
                    for ((path, text) in JsonFlattener.flatten(file, json)) {
                        if ('\n' in text && isNotePath(path)) out[path] = text.split('\n').size
                    }
                }
            }
        }
        opened?.let { (file, _, temporary) -> if (temporary) file.delete() }
        return out
    }

    /** Exact translation of one path (no line-to-string fallback). */
    suspend fun exactTranslation(localizationId: String, path: String): String? =
        withContext(Dispatchers.IO) { dao.trFor(localizationId, listOf(path)).firstOrNull()?.text }

    private val keywordCache = HashMap<String, Map<String, String>>()

    /** Translated keyword names of a pack, by token id. */
    suspend fun keywords(localizationId: String): Map<String, String> = keywordCache[localizationId]
        ?: withContext(Dispatchers.IO) {
            val map = HashMap<String, String>()
            for (row in dao.trKeywords(localizationId)) keywordId(row.path)?.let { map.putIfAbsent(it, row.text) }
            map
        }.also { keywordCache[localizationId] = it }

    private val infoKeywordCache = HashMap<String, Map<String, String>>()

    /** Translated keyword and timing names of a pack, as skills and passives show them. */
    suspend fun infoKeywords(localizationId: String): Map<String, String> = infoKeywordCache[localizationId]
        ?: withContext(Dispatchers.IO) {
            val map = HashMap<String, String>()
            // SkillTag ("[On Hit]") wins over a status of the same id.
            val rows = dao.trInfoKeywords(localizationId).sortedBy {
                val file = canonicalPath(it.path).substringBefore('|')
                when (file) { "SkillTag" -> 0; "Bufs", "BattleKeywords" -> 1; else -> 2 }
            }
            for (row in rows) nameId(canonicalPath(row.path))?.let { map.putIfAbsent(it, row.text) }
            map
        }.also { infoKeywordCache[localizationId] = it }

    private val englishKeywordFile get() = File(context.filesDir, "en_keywords.tsv")
    @Volatile private var englishKeywordCache: EnglishKeywords? = null

    /** English names of keywords and timing tags as the game shows them, and which ids are tags. */
    class EnglishKeywords(val names: Map<String, String>, val tags: Set<String>)

    fun englishKeywords(): EnglishKeywords = englishKeywordCache ?: run {
        val names = HashMap<String, String>()
        val tags = HashSet<String>()
        runCatching {
            englishKeywordFile.forEachLine { line ->
                val parts = line.split('\t')
                if (parts.size == 3) {
                    names[parts[0]] = parts[2]
                    if (parts[1] == "0") tags += parts[0]
                }
            }
        }
        EnglishKeywords(names, tags).also { englishKeywordCache = it }
    }

    private var infoLabelCache: Map<String, List<ReferenceCandidate>>? = null
    private val ownedCache = HashMap<String, List<ReferenceCandidate>>()

    /** Every skill and passive string of one Identity or E.G.O, kept in memory. */
    suspend fun ownedStrings(owner: String): List<ReferenceCandidate> = ownedCache[owner]
        ?: withContext(Dispatchers.IO) {
            dao.enOwned(owner).map { ReferenceCandidate(it.path, it.normalized, it.rowId) }
        }.also { if (ownedCache.size > 40) ownedCache.clear(); ownedCache[owner] = it }

    /** Names, titles, buttons and tabs of the Identity / E.G.O screens, by normalized text. */
    suspend fun infoLabels(): Map<String, List<ReferenceCandidate>> = infoLabelCache
        ?: withContext(Dispatchers.IO) {
            val map = HashMap<String, MutableList<ReferenceCandidate>>()
            for (row in dao.enInfoLabels()) {
                val uses = map.getOrPut(row.normalized) { ArrayList(2) }
                if (uses.size < 40) uses += ReferenceCandidate(row.path, row.normalized, row.rowId)
            }
            map as Map<String, List<ReferenceCandidate>>
        }.also { if (it.isNotEmpty()) infoLabelCache = it }

    suspend fun hasPack(localizationId: String): Boolean =
        withContext(Dispatchers.IO) { dao.trCount(localizationId) > 0 }

    suspend fun searchEnglish(query: String, limit: Int): List<ReferenceCandidate> =
        withContext(Dispatchers.IO) {
            runCatching { dao.searchEn(query, limit) }.getOrDefault(emptyList())
                .map { ReferenceCandidate(it.path, it.normalized, it.rowId) }
        }

    /** Reference rows [from]..[to] (the lines that follow a story line). */
    suspend fun englishRows(from: Int, to: Int): List<ReferenceCandidate> =
        withContext(Dispatchers.IO) {
            dao.enRows(from, to).map { ReferenceCandidate(it.path, it.normalized, it.rowId) }
        }

    private var labelCache: Map<String, List<ReferenceCandidate>>? = null

    /**
     * Speaker names and titles, story titles and places, by normalized text (each with up to
     * 80 of its uses), kept in memory.
     */
    suspend fun labels(): Map<String, List<ReferenceCandidate>> = labelCache
        ?: withContext(Dispatchers.IO) {
            val map = HashMap<String, MutableList<ReferenceCandidate>>()
            for (row in dao.enLabels()) {
                val uses = map.getOrPut(row.normalized) { ArrayList(2) }
                if (uses.size < 80) uses += ReferenceCandidate(row.path, row.normalized, row.rowId)
            }
            map as Map<String, List<ReferenceCandidate>>
        }.also { if (it.isNotEmpty()) labelCache = it }

    suspend fun translations(localizationId: String, paths: List<String>): Map<String, String> =
        withContext(Dispatchers.IO) {
            if (paths.isEmpty()) return@withContext emptyMap()
            // "path#i" is one line of a longer string: its translation is the whole string's.
            val base = paths.associateWith { it.substringBefore('#') }
            val byPath = (paths + base.values).distinct().chunked(400).flatMap { dao.trFor(localizationId, it) }
                .associate { it.path to it.text }
            val found = HashMap<String, String>()
            for (p in paths) (byPath[p] ?: byPath[base.getValue(p)])?.let { found[p] = it }
            // Packs name the speaker table differently ("ScenarioModelCodes", "...-AutoCreated", "RU_..."):
            // look such strings up by their id inside any file of that kind.
            // Dante's Notes may carry a language prefix too ("RU_StoryTheaterDanteNote").
            for (p in paths) {
                if (p in found) continue
                val b = base.getValue(p)
                val tail = b.substringAfter('|').replace("%", "")
                val pattern = when {
                    b.startsWith("ScenarioModelCodes") -> "%ScenarioModelCodes%|$tail"
                    isNotePath(b) -> "%" + b.substringBefore('|') + "|" + tail
                    else -> continue
                }
                dao.trLike(localizationId, pattern).firstOrNull()?.let { found[p] = it.text }
            }
            found
        }

    private inline fun forEachJson(zip: ZipFile, prefix: String, block: (String, JsonElement) -> Unit) {
        for (entry in zip.entries()) {
            if (entry.isDirectory || !entry.name.startsWith(prefix)) continue
            if (!entry.name.endsWith(".json", ignoreCase = true)) continue
            val rel = entry.name.removePrefix(prefix)
            val json = runCatching {
                val raw = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
                PackParser.json.parseToJsonElement(raw.removePrefix("\uFEFF"))
            }.getOrNull() ?: continue
            block(JsonFlattener.fileKey(rel), json)
        }
    }

    companion object {
        private val TOKEN = Regex("\\[([A-Za-z0-9_]+)\\]")

        /** "BattleKeywords|dataList/Burst/name" -> "Burst". */
        fun keywordId(path: String): String? {
            if (!path.startsWith("BattleKeywords") || !path.endsWith("/name")) return null
            val parts = path.substringAfter('|').split('/')
            return parts.getOrNull(1)?.takeIf { parts.size == 3 }
        }

        /**
         * Story only: Cantos, Intervallos and Identity stories (StoryData) plus the speaker-name
         * table. Menus, battle and other UI stay as the game shows them.
         */
        fun isStory(file: String): Boolean =
            file.startsWith("StoryData/") || file.startsWith("ScenarioModelCodes") || isNote(file) || isRpg(file) ||
                isMachine(file)

        /** Canto 10's Suicide Vending Machine screen (its question and announcements). */
        fun isMachine(file: String): Boolean = file.startsWith("RPGSuicideBoxUI")

        /** Canto 10's RPG exploration: dialogue, narration and answer choices. */
        fun isRpg(file: String): Boolean =
            file.startsWith("RPGSystem/rpg-loc-dialogue") || file.startsWith("RPGSystem/rpg-loc-narration")

        /** A spoken or narrated line (not a name or caption) of the story or of the RPG part. */
        fun isLinePath(path: String): Boolean =
            (path.startsWith("StoryData/") && path.endsWith("/content")) ||
                (path.startsWith("RPGSystem/") && path.endsWith("/text"))

        /**
         * Version 3 (test): the Identity and E.G.O screens. Identity and E.G.O names, skills
         * (names and descriptions), passives, status effects, and the screen's buttons and tabs.
         */
        fun isInfo(file: String): Boolean = INFO_FILE.matches(file)

        /** Base files and their event variants ("Egos-a1c9p3"), never enemies' or Abnormalities'. */
        private val INFO_FILE = Regex(
            "(?:Personalities|Egos|Skills_Ego|Passive_Ego|Passives?|Bufs|BattleKeywords)(?:-(?:a\\d|x\\d)[^_]*)?|" +
                "Skills_personality-.*|Skills_Ego_Personality-.*|" +
                "Skills|MainUIText|BattleUIText|ResistText|PanicInfo|MentalCondition",
        )
        private val UI_FILES = listOf("MainUIText|", "BattleUIText|", "ResistText|", "PanicInfo|", "MentalCondition|")

        /** The strings of those files that the screens show (not the sinner's own name). */
        fun isInfoPath(path: String): Boolean {
            val field = path.substringAfterLast('/')
            if (path.startsWith("Personalities")) return field == "title"
            if (UI_FILES.any { path.startsWith(it) }) return true
            return field == "name" || field == "desc" || field == "title" || field == "abName"
        }

        /** Files whose entries name the [Token]s of skill and passive descriptions. */
        fun isKeywordFile(file: String): Boolean =
            file.startsWith("BattleKeywords") || file.startsWith("Bufs") || file.startsWith("SkillTag")

        /** "Bufs|dataList/Charge/name" -> "Charge". */
        fun nameId(path: String): String? {
            if (!path.endsWith("/name")) return null
            val parts = path.substringAfter('|').split('/')
            return parts.getOrNull(1)?.takeIf { parts.size == 3 }
        }

        /** "[Charge]" -> "Charge"; packs may give the inflected form inline: "[Charge:`Заряда`]". */
        fun expandInfoKeywords(text: String, keywords: Map<String, String>): String =
            if ('[' !in text) text else INFO_TOKEN.replace(text) { m ->
                m.groups[2]?.value ?: keywords[m.groupValues[1]] ?: m.value
            }

        private val INFO_TOKEN = Regex("\\[([A-Za-z0-9_]+)(?::`([^`]*)`)?\\]")

        /** Dante's Notes (Theater): topic titles and their pages. */
        fun isNote(file: String): Boolean = file.startsWith("StoryTheaterDanteNote")

        private const val UI_FILE = "StoryTheaterUIText"

        /** Note strings, including the notebook's opening page (kept in the Theater UI file). */
        fun isNotePath(path: String): Boolean =
            isNote(path) || (path.startsWith(UI_FILE) && "/DanteNote_Main/" in path)

        private val LANG_PREFIX = Regex("^[A-Z]{2}_")

        /** "RU_StoryTheaterDanteNoteDetail|..." -> "StoryTheaterDanteNoteDetail|...". */
        fun canonicalPath(path: String): String = LANG_PREFIX.replace(path, "")

        fun expandKeywords(text: String, keywords: Map<String, String>): String =
            if ('[' !in text) text else TOKEN.replace(text) { m -> keywords[m.groupValues[1]]?.let { "[$it]" } ?: m.value }

        const val ASSET = "en_all.zip"
        private const val KEY_EN_SOURCE = "en_source"
        private const val KEY_EN_SHA = "en_ref_sha"
        private const val KEY_EN_CHECKED = "en_ref_checked"
        private const val CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000

        /** English game text, kept current by the RuMTL authors' reference repository. */
        private const val LATEST_COMMIT_URL =
            "https://api.github.com/repos/x1bViolet/Limbus-Localization-Files/commits/English"
        private const val ARCHIVE_URL =
            "https://codeload.github.com/x1bViolet/Limbus-Localization-Files/zip/refs/heads/English"

        /** "Repo-English/" for a GitHub archive, "" for a flat zip: whatever sits before StoryData/. */
        fun englishPrefix(zip: ZipFile): String? {
            for (e in zip.entries()) {
                val i = e.name.indexOf("StoryData/")
                if (i >= 0 && (i == 0 || e.name[i - 1] == '/')) return e.name.substring(0, i)
            }
            return null
        }
    }
}
