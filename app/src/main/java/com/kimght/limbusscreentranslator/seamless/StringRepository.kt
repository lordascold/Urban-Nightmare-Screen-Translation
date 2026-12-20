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
            val tmp = File(context.cacheDir, ASSET)
            context.assets.open(ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            ZipFile(tmp).use { zip ->
                val batch = ArrayList<EnStringEntity>(4096)
                forEachJson(zip, "EN/") { file, json ->
                    for ((path, text) in JsonFlattener.flatten(file, json)) {
                        val norm = TextNormalizer.normalize(text)
                        if (norm.none { it in 'a'..'z' }) continue
                        batch += EnStringEntity(path = path, normalized = norm)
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
            dao.clearTr(localizationId)
            val batch = ArrayList<TrStringEntity>(4096)
            forEachJson(archive, languageDirPrefix) { file, json ->
                for ((path, text) in JsonFlattener.flatten(file, json)) {
                    if (text.none { it.isLetter() }) continue
                    batch += TrStringEntity(localizationId, path, text)
                }
                if (batch.size >= 4000) {
                    dao.insertTr(batch); batch.clear()
                }
            }
            if (batch.isNotEmpty()) dao.insertTr(batch)
        }
    }

    suspend fun hasPack(localizationId: String): Boolean =
        withContext(Dispatchers.IO) { dao.trCount(localizationId) > 0 }

    suspend fun searchEnglish(query: String, limit: Int): List<ReferenceCandidate> =
        withContext(Dispatchers.IO) {
            runCatching { dao.searchEn(query, limit) }.getOrDefault(emptyList())
                .map { ReferenceCandidate(it.path, it.normalized) }
        }

    suspend fun translations(localizationId: String, paths: List<String>): Map<String, String> =
        withContext(Dispatchers.IO) {
            if (paths.isEmpty()) return@withContext emptyMap()
            paths.chunked(400).flatMap { dao.trFor(localizationId, it) }.associate { it.path to it.text }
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
        const val ASSET = "en_all.zip"
        private const val KEY_EN_VERSION = "en_version"
    }
}
