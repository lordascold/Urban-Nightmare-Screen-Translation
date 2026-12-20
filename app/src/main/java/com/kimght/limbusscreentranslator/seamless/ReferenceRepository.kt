package com.kimght.limbusscreentranslator.seamless

import android.content.Context
import androidx.room.Room
import com.kimght.limbusscreentranslator.data.install.PackContentParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/** Builds (once per asset version) and queries the English reference index. */
@Singleton
class ReferenceRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val db: ReferenceDatabase by lazy {
        Room.databaseBuilder(context, ReferenceDatabase::class.java, ReferenceDatabase.NAME)
            .fallbackToDestructiveMigration(true)
            .build()
    }
    private val dao get() = db.referenceDao()
    private val mutex = Mutex()
    private val prefs by lazy { context.getSharedPreferences("seamless_reference", Context.MODE_PRIVATE) }

    suspend fun ensureReady(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val version = assetVersion()
            if (prefs.getLong(KEY_VERSION, -1) == version && dao.count() > 0) return@withContext dao.count()
            dao.clear()
            val tmp = File(context.cacheDir, "en_story.zip")
            context.assets.open(ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            ZipFile(tmp).use { zip ->
                val batch = ArrayList<ReferenceLineEntity>(4096)
                for (scenario in PackContentParser.parse(zip, "EN/")) {
                    for (line in scenario.lines) {
                        val norm = TextNormalizer.normalize(line.text)
                        if (norm.isEmpty()) continue
                        batch += ReferenceLineEntity(
                            scenarioCode = scenario.code,
                            lineIndex = line.index,
                            normalized = norm,
                        )
                    }
                    if (batch.size >= 4000) {
                        dao.insert(batch); batch.clear()
                    }
                }
                if (batch.isNotEmpty()) dao.insert(batch)
            }
            tmp.delete()
            prefs.edit().putLong(KEY_VERSION, version).apply()
            dao.count()
        }
    }

    /** Candidate lines sharing distinctive words with [normalized], plus the current scenario. */
    suspend fun candidates(normalized: String, previous: LineMatch?): List<ReferenceCandidate> =
        withContext(Dispatchers.IO) {
            val terms = TextNormalizer.searchTerms(normalized)
            val out = LinkedHashMap<Long, ReferenceCandidate>()
            if (terms.isNotEmpty()) {
                val query = terms.joinToString(" OR ")
                for (e in dao.search(query, 60)) out[key(e)] = e.toCandidate()
            }
            if (previous != null) {
                // Lines right after the last one shown, even when OCR missed every search word.
                val window = (previous.lineIndex - 2)..(previous.lineIndex + 8)
                for (e in scenarioCache(previous.scenarioCode)) {
                    if (e.lineIndex in window) out.putIfAbsent(key(e), e.toCandidate())
                }
            }
            out.values.toList()
        }

    private var cachedScenario: Pair<String, List<ReferenceLineEntity>>? = null

    private suspend fun scenarioCache(code: String): List<ReferenceLineEntity> {
        cachedScenario?.let { if (it.first == code) return it.second }
        return dao.scenario(code).also { cachedScenario = code to it }
    }

    private fun key(e: ReferenceLineEntity) = e.scenarioCode.hashCode().toLong() shl 32 or e.lineIndex.toLong()

    private fun ReferenceLineEntity.toCandidate() = ReferenceCandidate(scenarioCode, lineIndex, normalized)

    private fun assetVersion(): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime

    companion object {
        private const val ASSET = "en_story.zip"
        private const val KEY_VERSION = "asset_version"
    }
}
