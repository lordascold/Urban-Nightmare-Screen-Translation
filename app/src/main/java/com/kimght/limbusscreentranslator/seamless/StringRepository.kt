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

    /** Imports the English strings once per app version. Returns the number of strings. */
    suspend fun ensureEnglish(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            if (prefs.getLong(KEY_EN_VERSION, -1) == version && dao.enCount() > 0) return@withContext dao.enCount()
            dao.clearEn()
            labelCache = null
            val tmp = File(context.cacheDir, ASSET)
            context.assets.open(ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            ZipFile(tmp).use { zip ->
                // [Keyword] tokens are shown by the game as their names ("[OnSucceedAttack]" -> "[On Hit]").
                val keywords = HashMap<String, String>()
                forEachJson(zip, "EN/") { file, json ->
                    if (file.startsWith("BattleKeywords")) {
                        for ((path, text) in JsonFlattener.flatten(file, json)) {
                            keywordId(path)?.let { keywords.putIfAbsent(it, text) }
                        }
                    }
                }
                val batch = ArrayList<EnStringEntity>(4096)
                forEachJson(zip, "EN/") { file, json ->
                    if (!isStory(file) && !file.startsWith(UI_FILE)) return@forEachJson
                    for ((path, raw) in JsonFlattener.flatten(file, json)) {
                        if (file.startsWith(UI_FILE) && !isNotePath(path)) continue
                        val text = expandKeywords(raw, keywords)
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
            }
            tmp.delete()
            prefs.edit().putLong(KEY_EN_VERSION, version).apply()
            dao.enCount()
        }
    }

    /** Called by the pack installer while the downloaded archive is open. */
    override suspend fun storePack(localizationId: String, archive: ZipFile, languageDirPrefix: String) {
        withContext(Dispatchers.IO) {
            keywordCache.remove(localizationId)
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
        val tmp = File(context.cacheDir, "notes_$ASSET")
        runCatching {
            context.assets.open(ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            ZipFile(tmp).use { zip ->
                forEachJson(zip, "EN/") { file, json ->
                    if (!isNote(file) && !file.startsWith(UI_FILE)) return@forEachJson
                    for ((path, text) in JsonFlattener.flatten(file, json)) {
                        if ('\n' in text && isNotePath(path)) out[path] = text.split('\n').size
                    }
                }
            }
        }
        tmp.delete()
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
            file.startsWith("StoryData/") || file.startsWith("ScenarioModelCodes") || isNote(file)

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
        private const val KEY_EN_VERSION = "en_version"
    }
}
