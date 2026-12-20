package com.kimght.limbusscreentranslator.seamless

import android.graphics.Rect
import com.kimght.limbusscreentranslator.data.datastore.SettingsRepository
import com.kimght.limbusscreentranslator.data.db.dao.ScenarioDao
import com.kimght.limbusscreentranslator.data.db.entity.ScenarioLineEntity
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** One block of recognised on-screen text, in screen pixels. */
data class OcrBlock(val text: String, val bounds: Rect, val lineHeight: Int)

/** What to draw: the translated line and where the original sits on screen. */
data class Resolved(
    val match: LineMatch,
    val textBounds: Rect,
    val lineHeight: Int,
    val nameBounds: Rect?,
    val text: String,
    val speaker: String?,
)

/** Turns OCR output into the translated line from the active localization pack. */
@Singleton
class SeamlessEngine @Inject constructor(
    private val reference: ReferenceRepository,
    private val scenarios: ScenarioDao,
    private val settings: SettingsRepository,
) {
    @Volatile
    var last: LineMatch? = null
        private set

    private var cache: Triple<String, String, List<ScenarioLineEntity>>? = null

    suspend fun prepare(): Int = reference.ensureReady()

    suspend fun resolve(blocks: List<OcrBlock>): Resolved? {
        val previous = last
        var best: Pair<LineMatch, OcrBlock>? = null
        for (block in blocks) {
            val norm = TextNormalizer.normalize(block.text)
            if (norm.length < 8 || ' ' !in norm) continue
            val candidates = reference.candidates(norm, previous)
            val m = LineMatcher.best(norm, candidates, previous) ?: continue
            if (best == null || m.score > best.first.score) best = m to block
        }
        val (match, block) = best ?: return null
        val line = translatedLine(match.scenarioCode, match.lineIndex) ?: return null
        last = match
        return Resolved(
            match = match,
            textBounds = block.bounds,
            lineHeight = block.lineHeight,
            nameBounds = findNamePlate(block, blocks),
            text = line.content,
            speaker = line.speakerName,
        )
    }

    fun reset() {
        last = null
    }

    private suspend fun translatedLine(code: String, index: Int): ScenarioLineEntity? {
        val active = settings.settings.first().activeLocalizationId ?: return null
        val cached = cache
        val lines = if (cached != null && cached.first == active && cached.second == code) {
            cached.third
        } else {
            scenarios.linesFor(active, code).also { cache = Triple(active, code, it) }
        }
        return lines.firstOrNull { it.lineIndex == index }
    }

    companion object {
        /**
         * The speaker's name plate: a short block just above the dialogue text, overlapping it
         * horizontally.
         */
        fun findNamePlate(text: OcrBlock, blocks: List<OcrBlock>): Rect? {
            val maxGap = text.lineHeight * 3
            return blocks.asSequence()
                .filter { it !== text }
                .filter { it.text.trim().split(Regex("\\s+")).size <= 4 && it.text.length <= 32 }
                .filter { it.bounds.bottom <= text.bounds.top + text.lineHeight / 2 }
                .filter { text.bounds.top - it.bounds.bottom <= maxGap }
                .filter { it.bounds.right > text.bounds.left - text.lineHeight * 4 && it.bounds.left < text.bounds.right }
                .minByOrNull { text.bounds.top - it.bounds.bottom }
                ?.bounds
        }
    }
}
