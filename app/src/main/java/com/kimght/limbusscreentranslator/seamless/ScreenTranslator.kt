package com.kimght.limbusscreentranslator.seamless

import android.graphics.Rect
import com.kimght.limbusscreentranslator.data.datastore.SettingsRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** A piece of recognised text, in screen pixels. */
data class OcrText(val text: String, val bounds: Rect, val lineHeight: Int, val lineCount: Int)

/** One recognised block (with its lines, tried one by one when the whole block matches nothing). */
data class OcrBlock(val whole: OcrText, val lines: List<OcrText>)

/** A translated piece to draw over [source]. */
data class Replacement(val source: OcrText, val text: String, val partial: Boolean)

/**
 * Maps story text the recogniser read on screen to the active pack's lines. Only the story scene
 * is translated (Cantos, Intervallos, Identity stories):
 *
 * - a scene starts with a long dialogue line in the dialogue box (bottom, left-aligned column);
 * - while a scene runs, short lines in the box are matched against the lines that follow the last
 *   one (so the typewriter's first word already shows Russian), and the speaker plate and the
 *   place caption (left edge) are matched against speaker names, titles and places only.
 *
 * Menus, the title screen and battle are never touched: their text is either outside these zones
 * or matches nothing of the story.
 */
@Singleton
class ScreenTranslator @Inject constructor(
    private val strings: StringRepository,
    private val settings: SettingsRepository,
) {
    private var lastStory: LineMatch? = null
    private var storySeenAt = Long.MIN_VALUE / 2
    private var cacheKey: String? = null
    private val cache = object : LinkedHashMap<String, Pair<String, LineMatch>?>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, LineMatch>?>) = size > 1500
    }
    private val labelCache = HashMap<String, Pair<String, LineMatch>?>()

    suspend fun prepare(): Int = strings.ensureEnglish()

    suspend fun activePackReady(): Boolean {
        val id = settings.settings.first().activeLocalizationId ?: return false
        return strings.hasPack(id)
    }

    /** [area] is the game's picture on screen, in the same pixels as the OCR boxes. */
    suspend fun translate(
        blocks: List<OcrBlock>,
        area: Rect,
        now: Long = System.currentTimeMillis(),
    ): List<Replacement> {
        val active = settings.settings.first().activeLocalizationId ?: return emptyList()
        if (cacheKey != active) {
            cache.clear(); labelCache.clear(); cacheKey = active; lastStory = null
            storySeenAt = Long.MIN_VALUE / 2
        }
        val zones = Zones(area)
        val lines = blocks.flatMap { b -> b.lines.ifEmpty { listOf(b.whole) } }
        val dialogue = ArrayList<Replacement>()
        val used = HashSet<OcrText>()
        fun take(p: OcrText, r: Replacement) {
            dialogue += r
            used += p
            lines.filterTo(used) { Rect.intersects(it.bounds, p.bounds) }
        }

        // 1. Dialogue: whole paragraphs (rows re-joined), then any longer piece left over.
        for (p in Paragraphs.build(lines) + lines) {
            if (p in used || words(p) < 4 || zones.label(p.bounds)) continue
            if (lines.any { it in used && Rect.intersects(it.bounds, p.bounds) }) continue
            val norm = TextNormalizer.normalize(p.text)
            if (BLOCKED.any { it in norm }) continue
            val hit = cached(active, norm) ?: continue
            val m = hit.second
            if (!m.path.startsWith("StoryData/") || m.field != "content") continue
            val inScene = now - storySeenAt <= SCENE_MS
            val accepted = when {
                zones.dialogue(p.bounds) ->
                    inScene || (words(p) >= START_WORDS && m.score >= START_SCORE) ||
                        (m.score >= 0.95 && !m.partial)
                // Outside the box (rare full-screen narration): only lines of the running scene.
                else -> inScene && m.file == lastStory?.file && words(p) >= 5
            }
            if (!accepted) continue
            lastStory = m
            storySeenAt = now
            take(p, replacement(active, p, hit))
        }

        if (now - storySeenAt > SCENE_MS) return dialogue

        // 2. Short pieces in the dialogue box: the typewriter's first words, or a short line.
        for (l in Paragraphs.build(lines.filter { it !in used }) + lines) {
            if (l in used || !zones.dialogue(l.bounds) || words(l) >= 4) continue
            val norm = TextNormalizer.normalize(l.text)
            if (norm.length < 2 || norm.none { it in 'a'..'z' }) continue
            val hit = nextLine(active, norm) ?: continue
            take(l, replacement(active, l, hit))
        }

        // 3. Speaker plate, its title, and the place caption (left edge): names and places only.
        val labels = ArrayList<Replacement>()
        val labelPieces = blocks.filter { it.whole.lineCount > 1 }.map { it.whole } + lines
        for (l in labelPieces) {
            if (l in used || !zones.label(l.bounds) || words(l) > 6) continue
            if (labels.any { Rect.intersects(it.source.bounds, l.bounds) }) continue
            val norm = TextNormalizer.normalize(l.text)
            if (norm.length < 2 || norm.none { it in 'a'..'z' }) continue
            val hit = label(active, norm) ?: continue
            labels += replacement(active, l, hit)
            used += l
        }
        return dialogue + labels
    }

    /** Screen zones of the story scene, as fractions of the game picture. */
    private class Zones(val area: Rect) {
        private fun fx(x: Int) = (x - area.left).toFloat() / area.width().coerceAtLeast(1)
        private fun fy(y: Int) = (y - area.top).toFloat() / area.height().coerceAtLeast(1)

        /** The dialogue box: lower part of the screen, text starting in the left-aligned column. */
        fun dialogue(b: Rect) = fy(b.top) >= 0.50f && fx(b.left) in 0.14f..0.34f

        /** Speaker plate and place caption, hugging the left edge. */
        fun label(b: Rect) = fx(b.left) < 0.14f && fx(b.right) < 0.30f
    }

    private fun words(t: OcrText) = TextNormalizer.normalize(t.text).split(' ').count { it.isNotEmpty() }

    private suspend fun replacement(active: String, piece: OcrText, hit: Pair<String, LineMatch>): Replacement {
        val text = StringRepository.expandKeywords(hit.first, strings.keywords(active))
        return Replacement(piece, text, hit.second.partial)
    }

    private suspend fun cached(active: String, norm: String): Pair<String, LineMatch>? {
        if (norm.length < 2 || norm.none { it in 'a'..'z' }) return null
        return if (cache.containsKey(norm)) cache[norm] else fuzzy(active, norm).also { cache[norm] = it }
    }

    /**
     * A short piece in the dialogue box: the start of one of the next lines of the scene
     * (typewriter), or, failing that, a short line said exactly so somewhere in the story.
     */
    private suspend fun nextLine(active: String, norm: String): Pair<String, LineMatch>? {
        val last = lastStory
        if (last != null && last.rowId > 0) {
            val next = strings.englishRows(last.rowId + 1, last.rowId + NEXT_LINES)
                .filter { it.path.substringBefore('|') == last.file && it.path.endsWith("/content") }
            for (c in next) {
                val ref = c.normalized
                val whole = LineMatcher.similarity(norm, ref)
                val start = LineMatcher.similarity(norm, ref.take(norm.length))
                val partial = whole < 0.9
                if (whole < 0.9 && (start < 0.85 || norm.length < 3)) continue
                val m = LineMatch(c.path, if (partial) start else whole, partial, c.rowId)
                val tr = strings.translations(active, listOf(c.path))[c.path] ?: continue
                if (!partial) lastStory = m
                return tr to m
            }
        }
        val hit = if (cache.containsKey(norm)) cache[norm] else exact(active, norm, story = true).also { cache[norm] = it }
        hit ?: return null
        if (hit.second.field != "content") return null
        return hit
    }

    /** Speaker names, titles and places: exact, then the closest speaker name (stylised fonts). */
    private suspend fun label(active: String, norm: String): Pair<String, LineMatch>? {
        if (labelCache.containsKey(norm)) return labelCache[norm]
        val hit = exact(active, norm, story = false)?.takeIf { it.second.field in LABEL_FIELDS }
            ?: nearestSpeaker(active, norm)
        labelCache[norm] = hit
        return hit
    }

    private suspend fun exact(active: String, norm: String, story: Boolean): Pair<String, LineMatch>? {
        val rows = strings.searchEnglish("\"$norm\"", 300)
            .filter { it.normalized == norm }
            .filter { if (story) it.path.endsWith("/content") else it.path.substringAfterLast('/') in LABEL_FIELDS }
            .sortedByDescending { it.path.startsWith("ScenarioModelCodes") }
        if (rows.isEmpty()) return null
        val tr = strings.translations(active, rows.take(80).map { it.path })
        val best = tr.values.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return null
        val row = rows.first { tr[it.path] == best }
        return best to LineMatch(row.path, 1.0, false, row.rowId)
    }

    /** Names drawn in decorative fonts come out of OCR slightly wrong ("Hohenhelm", "Alvssa"). */
    private suspend fun nearestSpeaker(active: String, norm: String): Pair<String, LineMatch>? {
        if (norm.length < 4) return null
        val scored = strings.speakers()
            .filter { kotlin.math.abs(it.normalized.length - norm.length) <= 3 }
            .map { it to LineMatcher.similarity(norm, it.normalized) }
            .filter { (c, s) -> s >= if (c.normalized.length <= 6) 0.80 else 0.72 }
            .sortedByDescending { it.second }
            .take(10)
        if (scored.isEmpty()) return null
        val tr = strings.translations(active, scored.map { it.first.path })
        val (c, s) = scored.firstOrNull { tr.containsKey(it.first.path) } ?: return null
        return tr.getValue(c.path) to LineMatch(c.path, s, false, c.rowId)
    }

    /** Sentences: fuzzy + typewriter-prefix matching, preferring the next line of the scene. */
    private suspend fun fuzzy(active: String, norm: String): Pair<String, LineMatch>? {
        val terms = TextNormalizer.searchTerms(norm)
        if (terms.isEmpty()) return null
        val cands = retrieve(terms)
        val scored = cands.mapNotNull { LineMatcher.score(norm, it, lastStory) }
            .filter { it.score >= LineMatcher.ACCEPT_SCORE }
            .sortedByDescending { it.score }
        return pick(active, scored)
    }

    /**
     * Candidate strings: all search words present (AND); with OCR typos, any two of the most
     * distinctive words; as a last resort any word. FTS returns rows unranked, so narrow first.
     */
    private suspend fun retrieve(terms: List<String>): List<ReferenceCandidate> {
        val all = strings.searchEnglish(terms.joinToString(" "), 200)
        if (all.isNotEmpty()) return all
        val out = LinkedHashMap<String, ReferenceCandidate>()
        val top = terms.take(4)
        for (i in top.indices) for (j in i + 1 until top.size) {
            for (c in strings.searchEnglish("${top[i]} ${top[j]}", 80)) out.putIfAbsent(c.path, c)
        }
        if (out.isNotEmpty()) return out.values.toList()
        return strings.searchEnglish(terms.joinToString(" OR "), 150)
    }

    private suspend fun pick(active: String, ranked: List<LineMatch>): Pair<String, LineMatch>? {
        if (ranked.isEmpty()) return null
        val top = ranked.take(12)
        val tr = strings.translations(active, top.map { it.path })
        val m = top.firstOrNull { tr.containsKey(it.path) } ?: return null
        return tr.getValue(m.path) to m
    }

    companion object {
        /** A scene stays "on" this long after its last recognised dialogue line. */
        private const val SCENE_MS = 20_000L
        private const val START_WORDS = 6
        private const val START_SCORE = 0.80
        private const val NEXT_LINES = 6
        private val LABEL_FIELDS = setOf("teller", "title", "place", "name", "nickName")

        /** Slogans and captions outside the story that also occur in a story file. */
        private val BLOCKED = listOf("face the sin", "save the ego", "touch to start")
    }
}
