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
 * Maps story text the recogniser read on screen to the active pack's lines: whole dialogue
 * paragraphs first, then speaker names and places, but those only while a story line is on
 * screen (so menus that happen to share a word with the script are left alone).
 */
@Singleton
class ScreenTranslator @Inject constructor(
    private val strings: StringRepository,
    private val settings: SettingsRepository,
) {
    private var lastStory: LineMatch? = null
    private var cacheKey: String? = null
    private val cache = object : LinkedHashMap<String, Pair<String, LineMatch>?>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, LineMatch>?>) = size > 1500
    }

    suspend fun prepare(): Int = strings.ensureEnglish()

    suspend fun activePackReady(): Boolean {
        val id = settings.settings.first().activeLocalizationId ?: return false
        return strings.hasPack(id)
    }

    private var storySeenAt = 0L

    suspend fun translate(blocks: List<OcrBlock>, now: Long = System.currentTimeMillis()): List<Replacement> {
        val active = settings.settings.first().activeLocalizationId ?: return emptyList()
        if (cacheKey != active) {
            cache.clear(); cacheKey = active; lastStory = null
        }
        val lines = blocks.flatMap { b -> b.lines.ifEmpty { listOf(b.whole) } }
        val out = ArrayList<Replacement>()
        val used = HashSet<OcrText>()

        // 1. Dialogue: whole paragraphs (rows re-joined), then any longer piece left over.
        for (p in Paragraphs.build(lines) + lines) {
            if (p in used || words(p) < 4) continue
            if (lines.any { it in used && Rect.intersects(it.bounds, p.bounds) }) continue
            val r = lookup(active, p) ?: continue
            out += r.r
            used += p
            lines.filterTo(used) { Rect.intersects(it.bounds, p.bounds) }
        }
        if (out.isNotEmpty()) storySeenAt = now

        // 2. Names, places and short lines, only during a story scene (never in menus).
        if (now - storySeenAt <= STORY_GRACE_MS) {
            for (l in lines) {
                if (l in used || words(l) > 3) continue
                lookup(active, l)?.let { out += it.r }
            }
        }
        return out
    }

    private fun words(t: OcrText) = TextNormalizer.normalize(t.text).split(' ').count { it.isNotEmpty() }

    private class Hit(val r: Replacement, val path: String)

    private suspend fun lookup(active: String, piece: OcrText): Hit? {
        val norm = TextNormalizer.normalize(piece.text)
        if (norm.length < 2 || norm.none { it in 'a'..'z' }) return null
        val hit = if (cache.containsKey(norm)) cache[norm] else find(active, norm).also { cache[norm] = it }
        hit ?: return null
        if (hit.second.path.substringAfterLast('/') == "content") lastStory = hit.second
        val text = StringRepository.expandKeywords(hit.first, strings.keywords(active))
        return Hit(Replacement(piece, text, hit.second.partial), hit.second.path)
    }

    private suspend fun find(active: String, norm: String): Pair<String, LineMatch>? {
        val words = norm.count { it == ' ' } + 1
        return if (words <= 3) exact(active, norm) ?: fuzzyShort(active, norm) else fuzzy(active, norm)
    }

    /** Names and places: the exact English string; the most common translation wins. */
    private suspend fun exact(active: String, norm: String): Pair<String, LineMatch>? {
        val rows = strings.searchEnglish("\"$norm\"", 300)
            .filter { it.normalized == norm }
            .sortedByDescending { it.path.substringAfterLast('/') in LABEL_FIELDS }
        if (rows.isEmpty()) return null
        val tr = strings.translations(active, rows.take(80).map { it.path })
        val best = tr.values.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return null
        val path = tr.entries.first { it.value == best }.key
        return best to LineMatch(path, 1.0, false)
    }

    /** OCR noise in a short label: only near-identical strings count. */
    private suspend fun fuzzyShort(active: String, norm: String): Pair<String, LineMatch>? {
        if (norm.length < 5) return null
        val terms = TextNormalizer.searchTerms(norm)
        if (terms.isEmpty()) return null
        val cands = retrieve(terms)
            .filter { kotlin.math.abs(it.normalized.length - norm.length) <= 2 }
        val scored = cands.map { it to LineMatcher.similarity(norm, it.normalized) }
            .filter { it.second >= 0.86 }
            .sortedByDescending { it.second }
        return pick(active, scored.map { LineMatch(it.first.path, it.second, false) })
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
        private const val STORY_GRACE_MS = 2500L
        private val LABEL_FIELDS = setOf("teller", "title", "place", "name", "nickName")
    }
}
