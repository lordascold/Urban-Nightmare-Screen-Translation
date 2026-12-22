package com.kimght.limbusscreentranslator.seamless

import android.graphics.Rect
import com.kimght.limbusscreentranslator.data.datastore.SettingsRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** One recognised word and its box, in screen pixels. */
data class OcrWord(val text: String, val bounds: Rect)

/** A piece of recognised text, in screen pixels ([words] when the recogniser gave them). */
data class OcrText(
    val text: String,
    val bounds: Rect,
    val lineHeight: Int,
    val lineCount: Int,
    val words: List<OcrWord> = emptyList(),
)

/** One recognised block (with its lines, tried one by one when the whole block matches nothing). */
data class OcrBlock(val whole: OcrText, val lines: List<OcrText>)

/** A translated piece to draw over [source]. */
data class Replacement(
    val source: OcrText,
    val text: String,
    val partial: Boolean,
    /** A line of the story script (dialogue or narration), drawn as text that wraps. */
    val storyLine: Boolean = false,
    /** Dante's Notes text: left-aligned like the notebook, never centred. */
    val note: Boolean = false,
    /**
     * Matched for certain (the scene's next line, or an exact match). A line that is not is shown
     * only once two readings in a row agree: animations (shakes, flashes) garble single frames.
     */
    val sure: Boolean = true,
    /** The Identity / E.G.O screens (version 3): their own sizes and colours. */
    val info: Boolean = false,
    /**
     * For [InfoText] markup in [text]: the English name of each keyword and timing tag (by id),
     * normalized, to find its colour and icon among the English words on screen.
     */
    val englishNames: Map<String, String> = emptyMap(),
)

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

    /**
     * A visual-novel scene (not the RPG map) was seen recently: its text sits in the dialogue
     * box, which camera shakes and flashes of the scene behind it do not move.
     */
    fun storyScene(now: Long = System.currentTimeMillis()): Boolean =
        now - storySeenAt <= SCENE_MS && lastStory?.path?.startsWith("RPGSystem/") != true

    suspend fun prepare(): Int {
        // New Cantos come with a newer English dump from GitHub, not with an app update.
        kotlinx.coroutines.withTimeoutOrNull(120_000) { strings.refreshEnglish() }
        return strings.ensureEnglish()
    }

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
            cache.clear(); labelCache.clear(); infoCache.clear(); infoOwner = null; cacheKey = active; lastStory = null
            storySeenAt = Long.MIN_VALUE / 2
        }
        val zones = Zones(area)
        val lines = blocks.flatMap { b -> b.lines.ifEmpty { listOf(b.whole) } }
        notes(active, lines, area, now)?.let { return it }
        if (infoScreen(lines, now)) return info(active, lines, area)
        // Left the Identity / E.G.O screens: the next one may be another Identity.
        infoOwner = null
        // The story log (scrollable list of past lines): entries sit anywhere on screen, names
        // under portraits are tiny and stay as they are.
        val logScreen = lines.any { TextNormalizer.normalize(it.text) == "log" && it.bounds.top < area.top + area.height() / 5 } &&
            lines.any { TextNormalizer.normalize(it.text) == "confirm" }
        val dialogue = ArrayList<Replacement>()
        val used = HashSet<OcrText>()
        fun take(p: OcrText, r: Replacement) {
            dialogue += r
            used += p
            lines.filterTo(used) { Rect.intersects(it.bounds, p.bounds) }
        }

        // 0. The Suicide Vending Machine's screen (Canto 10): its question is one OCR block in
        // the middle of the screen. It is not a scene: the story state stays as it is.
        for (b in blocks) {
            val t = b.whole
            if (words(t) < 4) continue
            val hit = cached(active, TextNormalizer.normalize(t.text)) ?: continue
            val m = hit.second
            if (!StringRepository.isMachine(m.path) || m.score < 0.85 || m.partial) continue
            take(t, replacement(active, t, hit, story = true, sure = m.score >= 0.95))
        }

        // 1. Dialogue: whole paragraphs (rows re-joined), then any longer piece left over.
        val logEntries = if (logScreen) blocks.filter { it.whole.lineCount > 1 }.map { it.whole } else emptyList()
        for (p in logEntries + Paragraphs.build(lines) + lines) {
            if (p in used || words(p) < 4 || zones.label(p.bounds)) continue
            if (lines.any { it in used && Rect.intersects(it.bounds, p.bounds) }) continue
            val norm = TextNormalizer.normalize(p.text)
            if (BLOCKED.any { it in norm }) continue
            val inScene = now - storySeenAt <= SCENE_MS
            val predicted = if (inScene && zones.dialogue(p.bounds)) predict(active, norm) else null
            val hit = predicted ?: cached(active, norm) ?: continue
            val m = hit.second
            if (!StringRepository.isLinePath(m.path)) continue
            val centred = zones.centred(p.bounds) && m.path.startsWith("StoryData/") && m.score >= 0.9 && !m.partial
            val rpg = m.path.startsWith("RPGSystem/")
            val accepted = when {
                // RPG windows sit anywhere on the map: a long line that matches well is enough.
                rpg -> m.score >= 0.85 || (inScene && m.file == lastStory?.file)
                zones.dialogue(p.bounds) ->
                    inScene || (words(p) >= START_WORDS && m.score >= START_SCORE) ||
                        (m.score >= 0.95 && !m.partial)
                // A line alone in the middle of a black screen (the opening of a Canto chapter).
                centred -> true
                // Outside the box (rare full-screen narration): only lines of the running scene.
                else -> inScene && m.file == lastStory?.file && words(p) >= 5
            }
            if (!accepted) continue
            if (!m.partial || lastStory?.file != m.file) lastStory = m
            storySeenAt = now
            take(p, replacement(active, zones.widen(p, m.partial), hit, story = true, sure = predicted != null || (m.score >= 0.95 && !m.partial)))
        }

        // A scene can open with a short line ("<Is everyone okay?>"): accept it without a running
        // scene only when it is a whole story line, exactly, with a speaker plate beside it.
        val plateShown = lines.any { zones.label(it.bounds) && zones.lower(it.bounds) }
        if (now - storySeenAt > SCENE_MS && !plateShown && !logScreen) return dialogue

        // 2. Short pieces in the dialogue box: the typewriter's first words, or a short line.
        for (l in Paragraphs.build(lines.filter { it !in used }) + lines) {
            if (l in used || words(l) >= 4) continue
            val rpgScene = lastStory?.path?.startsWith("RPGSystem/") == true && now - storySeenAt <= SCENE_MS
            if (!zones.dialogue(l.bounds) && !logScreen && !rpgScene) continue
            val norm = TextNormalizer.normalize(l.text)
            if (norm.length < 2 || norm.none { it in 'a'..'z' }) continue
            val inScene = now - storySeenAt <= SCENE_MS
            val predicted = if (inScene && !logScreen) predict(active, norm) else null
            val hit = predicted ?: shortLine(active, norm) ?: continue
            if (!inScene || logScreen) {
                val m = hit.second
                if (m.partial || m.score < 0.97 || words(l) < 2 || norm.length < 8) continue
                if (!inScene) {
                    lastStory = m
                    storySeenAt = now
                }
            }
            take(l, replacement(active, zones.widen(l, hit.second.partial), hit, story = true, sure = predicted != null || hit.second.score >= 0.97))
        }
        if (now - storySeenAt > SCENE_MS || logScreen) return dialogue

        // RPG windows name the speaker just above the line (anywhere on screen).
        val rpgNames = ArrayList<Replacement>()
        for (d in dialogue.filter { it.source.text.isNotEmpty() && lastStory?.path?.startsWith("RPGSystem/") == true }) {
            val lh = d.source.lineHeight
            for (l in lines) {
                if (l in used || words(l) > 3) continue
                val b = l.bounds
                val above = b.bottom <= d.source.bounds.top + lh / 3 && b.bottom >= d.source.bounds.top - lh * 5 / 2
                if (!above || b.right < d.source.bounds.left - lh * 2 || b.left > d.source.bounds.right) continue
                val norm = TextNormalizer.normalize(l.text)
                if (norm.length < 2 || norm.none { it in 'a'..'z' }) continue
                val hit = label(active, norm) ?: continue
                rpgNames += replacement(active, l, hit)
                used += l
            }
        }

        // 3. Speaker plate, its title, and the place caption (left edge): names and places only.
        val labels = ArrayList<Replacement>()
        // Two-row captions and titles ("N Corp., Suicide Vending / Machine Entrance") are one
        // string: a row alone would match some other place, so rows of a stack go together.
        val stacks = Paragraphs.stacks(lines.filter { zones.label(it.bounds) })
        val stacked = stacks.flatMap { it.second }.toSet()
        val labelPieces = blocks.filter { it.whole.lineCount > 1 }.map { it.whole } + stacks.map { it.first } + lines
        for (l in labelPieces) {
            if (l in used || !zones.label(l.bounds) || words(l) > 8) continue
            if (labels.any { Rect.intersects(it.source.bounds, l.bounds) }) continue
            val norm = TextNormalizer.normalize(l.text)
            if (norm.length < 2 || norm.none { it in 'a'..'z' }) continue
            val hit = label(active, norm, exactOnly = l in stacked) ?: continue
            labels += replacement(active, l, hit)
            used += l
        }
        return dialogue + rpgNames + labels
    }

    private var noteSeenAt = Long.MIN_VALUE / 2

    /**
     * Dante's Notes (Theater). Each bullet on a page is matched on its own and replaced by its
     * own translation, so the text keeps the game's layout and follows the scroll. Packs that
     * changed the line breaks only have the whole page: then the page's translation replaces all
     * of its rows at once. Topic titles are translated on the note screen, or when a whole list
     * of them is visible.
     */
    private suspend fun notes(active: String, lines: List<OcrText>, area: Rect, now: Long): List<Replacement>? {
        class Bullet(val start: OcrText, val text: String)
        val bullets = ArrayList<Bullet>()
        val pages = LinkedHashMap<String, Pair<String, MutableList<OcrText>>>()
        // Note text is the wide column of the page; the topic list beside it is narrow and its
        // titles ("The Great Lake") also occur as lines of notes, so list rows never start a bullet.
        val minWidth = (area.width() * 0.11f).toInt()
        val titleRows = lines.filter { isListRow(it) }.toSet()
        for (p in Paragraphs.build(lines.filter { it !in titleRows }) + lines) {
            if (words(p) < 4 || p in titleRows || p.bounds.width() < minWidth) continue
            if (bullets.any { Rect.intersects(it.start.bounds, p.bounds) }) continue
            val hit = cached(active, TextNormalizer.normalize(p.text)) ?: continue
            val m = hit.second
            if (!StringRepository.isNotePath(m.path) || m.score < 0.8) continue
            if ('#' in m.path) {
                val line = strings.exactTranslation(active, m.path)
                if (line != null) {
                    bullets += Bullet(p, line)
                    continue
                }
            }
            if (m.partial) continue
            pages.getOrPut(m.path.substringBefore('#')) { hit.first to ArrayList() }.second += p
        }

        val out = ArrayList<Replacement>()
        val starts = bullets.map { it.start }
        for (b in bullets.sortedBy { it.start.bounds.top }) {
            // The bullet's wrapped rows below its first one, up to the next bullet.
            val r = Rect(b.start.bounds)
            val lh = b.start.lineHeight.coerceAtLeast(1)
            var rows = lines.count { r.contains(it.bounds) }.coerceAtLeast(1)
            for (l in lines.sortedBy { it.bounds.top }) {
                if (l.bounds.top <= r.top || r.contains(l.bounds)) continue
                if (starts.any { it !== b.start && Rect.intersects(it.bounds, l.bounds) }) break
                if (l.bounds.top > r.bottom + lh) break
                if (kotlin.math.abs(l.bounds.left - r.left) > lh * 3 || startsBullet(l.text) || l in titleRows) continue
                r.union(l.bounds); rows++
            }
            // Russian runs longer: give the bullet the empty space down to the next one.
            val next = starts.filter { it !== b.start && it.bounds.top > r.bottom && kotlin.math.abs(it.bounds.left - r.left) <= lh * 3 }
                .minOfOrNull { it.bounds.top }
            r.bottom = maxOf(r.bottom, if (next != null) next - lh / 3 else r.bottom + lh * 3 / 2)
            val src = OcrText(b.text, r, lh, rows)
            out += Replacement(src, StringRepository.expandKeywords(b.text, strings.keywords(active)), false, true, note = true)
        }

        // Whole pages (pack without the English line breaks), when fully in view.
        for ((text, members) in pages.values) {
            if (out.any { o -> members.any { Rect.intersects(it.bounds, o.source.bounds) } }) continue
            val r = Rect(members.first().bounds)
            members.forEach { r.union(it.bounds) }
            val lh = members.map { it.lineHeight }.sorted()[members.size / 2].coerceAtLeast(1)
            var grew = true
            while (grew) {
                grew = false
                for (l in lines) {
                    if (r.contains(l.bounds) || l in titleRows) continue
                    val column = kotlin.math.abs(l.bounds.left - r.left) <= lh * 3
                    val near = l.bounds.top <= r.bottom + lh * 1.6f && l.bounds.bottom >= r.top - lh * 1.6f
                    if (column && near) { r.union(l.bounds); grew = true }
                }
            }
            val rows = lines.count { r.contains(it.bounds) }.coerceAtLeast(1)
            out += Replacement(OcrText(text, r, lh, rows), StringRepository.expandKeywords(text, strings.keywords(active)), false, true, note = true)
        }
        if (out.isNotEmpty()) noteSeenAt = now

        val titles = ArrayList<Pair<Replacement, Double>>()
        for (l in lines) {
            if (out.any { Rect.intersects(it.source.bounds, l.bounds) } || words(l) > 5) continue
            val norm = TextNormalizer.normalize(l.text)
            if (norm.length < 2 || norm.none { it in 'a'..'z' }) continue
            val own = strings.labels()[norm].orEmpty().filter { isNoteTitle(it.path) }
            val hit = translateLabel(active, own, 1.0)
                ?: label(active, norm)?.takeIf { isNoteTitle(it.second.path) }
                ?: continue
            titles += Replacement(l, hit.first, false, note = true) to hit.second.score
        }
        val exact = titles.filter { it.second >= 1.0 }.map { it.first }
        return when {
            out.isNotEmpty() || (now - noteSeenAt <= NOTE_MS && titles.isNotEmpty()) -> out + titles.map { it.first }
            exact.size >= 4 -> {
                noteSeenAt = now
                exact
            }
            else -> null
        }
    }

    private fun startsBullet(text: String) = text.trimStart().let { t -> t.isNotEmpty() && t[0] in "-–—•*·" }

    /** A row of the topic list: a bullet and a short title. */
    private fun isListRow(l: OcrText) = l.text.trimStart().startsWith("•") || l.text.trimStart().startsWith("·")

    private fun isNoteTitle(path: String) =
        StringRepository.isNote(path) && !path.startsWith("StoryTheaterDanteNoteDetail")

    /** Screen zones of the story scene, as fractions of the game picture. */
    private class Zones(val area: Rect) {
        private fun fx(x: Int) = (x - area.left).toFloat() / area.width().coerceAtLeast(1)
        private fun fy(y: Int) = (y - area.top).toFloat() / area.height().coerceAtLeast(1)

        /**
         * The dialogue box: lower half of the screen, text in the left-aligned column, or
         * narration centred in the box.
         */
        fun dialogue(b: Rect) = fy(b.top) >= 0.50f && fx(b.left) in 0.14f..0.62f && fx(b.right) <= 0.92f

        /**
         * The typewriter keeps revealing the line to the right of what was read: cover the rest of
         * the box row too, so no English shows up beside the translation.
         */
        fun widen(t: OcrText, partial: Boolean): OcrText {
            if (!partial) return t
            val w = area.width()
            val b = Rect(t.bounds)
            if (fx(b.left) < 0.34f) {
                b.right = maxOf(b.right, area.left + (w * 0.80f).toInt())
            } else {
                val half = maxOf(b.width() / 2, (w * 0.30f).toInt())
                b.left = area.centerX() - half
                b.right = area.centerX() + half
            }
            return t.copy(bounds = b)
        }

        /** Centred in the middle of the screen, the way a chapter opens on black. */
        fun centred(b: Rect) = kotlin.math.abs(fx(b.centerX()) - 0.5f) <= 0.06f && fy(b.centerY()) in 0.25f..0.75f

        /** Speaker plate and place caption, hugging the left edge. */
        fun label(b: Rect) = fx(b.left) < 0.14f && fx(b.right) < 0.30f

        /** Lower half: where the speaker plate sits (the place caption is at the top). */
        fun lower(b: Rect) = fy(b.top) >= 0.50f
    }

    private fun words(t: OcrText) = TextNormalizer.normalize(t.text).split(' ').count { it.isNotEmpty() }

    private suspend fun replacement(
        active: String,
        piece: OcrText,
        hit: Pair<String, LineMatch>,
        story: Boolean = false,
        sure: Boolean = true,
    ): Replacement {
        val text = StringRepository.expandKeywords(hit.first, strings.keywords(active))
        return Replacement(piece, text, hit.second.partial, story, sure = sure)
    }

    private suspend fun cached(active: String, norm: String): Pair<String, LineMatch>? {
        if (norm.length < 2 || norm.none { it in 'a'..'z' }) return null
        return if (cache.containsKey(norm)) cache[norm] else fuzzy(active, norm).also { cache[norm] = it }
    }

    /**
     * One of the next lines of the running scene: the whole line, or its beginning while the
     * typewriter is still revealing it. Lines repeat across the story ("Ah...", "Why?"), so the
     * scene's own order decides before any search does.
     */
    private suspend fun predict(active: String, norm: String): Pair<String, LineMatch>? {
        val last = lastStory ?: return null
        if (last.rowId <= 0 || norm.length < 2) return null
        val next = strings.englishRows(last.rowId, last.rowId + NEXT_LINES)
            .filter { it.path.substringBefore('|') == last.file && StringRepository.isLinePath(it.path) }
            .sortedBy { it.rowId }
        for (c in next) {
            val ref = c.normalized
            val whole = LineMatcher.similarity(norm, ref)
            val start = if (norm.length < ref.length) LineMatcher.similarity(norm, ref.take(norm.length)) else 0.0
            val m = when {
                whole >= 0.85 -> LineMatch(c.path, whole, false, c.rowId)
                norm.length >= 3 && start >= 0.85 -> LineMatch(c.path, start, true, c.rowId)
                else -> continue
            }
            val tr = strings.translations(active, listOf(c.path))[c.path] ?: continue
            return tr to m
        }
        return null
    }

    /** A short line said exactly so somewhere in the story ("Ah...", "Huh?"). */
    private suspend fun shortLine(active: String, norm: String): Pair<String, LineMatch>? {
        val hit = if (cache.containsKey(norm)) cache[norm] else exact(active, norm, story = true).also { cache[norm] = it }
        return hit?.takeIf { StringRepository.isLinePath(it.second.path) }
    }

    /**
     * Speaker names, titles and places, from the in-memory table of all of them (a full-text
     * search for a short common word like "Me" would drown in dialogue lines). Exact first, then
     * the closest one: names drawn in decorative fonts come out of OCR slightly wrong.
     */
    private suspend fun label(active: String, norm: String, exactOnly: Boolean = false): Pair<String, LineMatch>? {
        val table = strings.labels()
        if (exactOnly) return translateLabel(active, table[norm].orEmpty(), 1.0)
        if (labelCache.containsKey(norm)) return labelCache[norm]
        val hit = translateLabel(active, table[norm].orEmpty(), 1.0) ?: run {
            if (norm.length < 4) return@run null
            table.keys.asSequence()
                .filter { kotlin.math.abs(it.length - norm.length) <= 3 }
                .map { it to LineMatcher.similarity(norm, it) }
                .filter { (k, sim) -> sim >= if (k.length <= 6) 0.80 else 0.72 }
                .sortedByDescending { it.second }
                .take(5)
                .toList()
                .firstNotNullOfOrNull { (k, sim) -> translateLabel(active, table.getValue(k), sim) }
        } ?: run {
            // A caption partly hidden behind the frame's lamp: the read words end (or start) a
            // known caption. Only for three words or more, and only when one caption fits.
            if (norm.count { it == ' ' } < 2) return@run null
            val fits = table.keys.filter { it.endsWith(" $norm") || it.startsWith("$norm ") }
            fits.singleOrNull()?.let { translateLabel(active, table.getValue(it), 0.9) }
        }
        labelCache[norm] = hit
        return hit
    }

    /** The most common translation of one English label among its uses. */
    private suspend fun translateLabel(
        active: String,
        rows: List<ReferenceCandidate>,
        score: Double,
    ): Pair<String, LineMatch>? {
        if (rows.isEmpty()) return null
        val ordered = rows.sortedByDescending { it.path.startsWith("ScenarioModelCodes") }.take(80)
        val tr = strings.translations(active, ordered.map { it.path })
        val best = tr.values.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return null
        val row = ordered.first { tr[it.path] == best }
        return best to LineMatch(row.path, score, false, row.rowId)
    }

    /** Exact story line (all its uses), the most common translation wins. */
    private suspend fun exact(active: String, norm: String, story: Boolean): Pair<String, LineMatch>? {
        val rows = strings.searchEnglish("\"$norm\"", 300)
            .filter { it.normalized == norm }
            .filter { if (story) StringRepository.isLinePath(it.path) else true }
        if (rows.isEmpty()) return null
        val tr = strings.translations(active, rows.take(80).map { it.path })
        val best = tr.values.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return null
        val row = rows.first { tr[it.path] == best }
        return best to LineMatch(row.path, 1.0, false, row.rowId)
    }

    /** Sentences: fuzzy + typewriter-prefix matching, preferring the next line of the scene. */
    private suspend fun fuzzy(active: String, norm: String, info: Boolean = false): Pair<String, LineMatch>? {
        val terms = TextNormalizer.searchTerms(norm)
        if (terms.isEmpty()) return null
        // Story and the Identity screens never borrow each other's strings.
        val cands = retrieve(terms) { StringRepository.isInfo(it.path.substringBefore('|')) == info }
        val scored = cands.mapNotNull { LineMatcher.score(norm, it, lastStory) }
            .filter { it.score >= LineMatcher.ACCEPT_SCORE }
            .sortedByDescending { it.score }
        return pick(active, scored)
    }

    /**
     * Candidate strings: all search words present (AND); with OCR typos, any two of the most
     * distinctive words; as a last resort any word. FTS returns rows unranked, so narrow first.
     */
    private suspend fun retrieve(terms: List<String>, keep: (ReferenceCandidate) -> Boolean): List<ReferenceCandidate> {
        val all = strings.searchEnglish(terms.joinToString(" "), 400).filter(keep)
        if (all.isNotEmpty()) return all
        val out = LinkedHashMap<String, ReferenceCandidate>()
        val top = terms.take(4)
        for (i in top.indices) for (j in i + 1 until top.size) {
            for (c in strings.searchEnglish("${top[i]} ${top[j]}", 160)) if (keep(c)) out.putIfAbsent(c.path, c)
        }
        if (out.isNotEmpty()) return out.values.toList()
        return strings.searchEnglish(terms.joinToString(" OR "), 300).filter(keep)
    }

    // ---- Version 3 (test): the Identity and E.G.O screens -------------------------------------

    private var infoSeenAt = Long.MIN_VALUE / 2

    /**
     * The Identity or E.G.O on screen (its id, "10116"), from its title or a skill already
     * recognised. Its own skills and passives are matched first: OCR slips in common words
     * ("Charge", "Count", "Skill") would lose them among thousands of look-alike lines.
     */
    private var infoOwner: String? = null
    private val infoCache = object : LinkedHashMap<String, Pair<String, LineMatch>?>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, LineMatch>?>) = size > 800
    }

    /**
     * The Identity screen (tabs Summary / Skill / E.G.O / Sanity) or an E.G.O list (grades
     * ZAYIN...ALEPH). Pop-ups over it (passives, a status effect) keep the mode for a while.
     */
    private fun infoScreen(lines: List<OcrText>, now: Long): Boolean {
        val norms = lines.map { TextNormalizer.normalize(it.text) }
        val tabs = tabsSeen(norms)
        val ego = norms.any { it.startsWith("sanity cost") } && norms.any { it.startsWith("threadspin") }
        val has = { w: String -> norms.any { it == w } }
        // An Identity at max level shows MAX / IV / MAX instead of Level Up / Uptie: the panels
        // under the portrait (Status, Resistances) and the Passives button name it as well.
        val identity = (norms.any { it.startsWith("level up") } && has("uptie")) ||
            (has("passives") && (has("resistances") || has("status"))) ||
            (has("defense") && norms.any { SKILL_TAB.matches(it) })
        if (tabs >= 3 || ego || identity) infoSeenAt = now
        return now - infoSeenAt <= INFO_MS
    }

    /**
     * Tab names among short lines (OCR may join the tabs into one line, misread a letter or
     * read "E.G.O" as "E.G.0" / "EGO"): how many of the four are there.
     */
    private fun tabsSeen(norms: List<String>): Int {
        val found = HashSet<String>()
        for (n in norms) {
            val words = n.split(' ').filter { it.isNotEmpty() }
            if (words.isEmpty() || words.size > 8) continue
            // Letters of "E.G.O" come as separate words: glue single characters back together.
            val glued = ArrayList<String>()
            var single = false
            for (w in words) {
                if (w.length == 1 && single) glued[glued.size - 1] = glued.last() + w else glued += w
                single = w.length == 1
            }
            val named = glued.map { w -> TAB_NAMES.firstOrNull { t -> w == t || (w.length >= 5 && w.length == t.length && LineMatcher.similarity(w, t) >= 0.75) } ?: TAB_EGO[w] }
            // Only lines made of tab names (else "Skill" in a sentence would count).
            if (named.any { it == null }) continue
            named.filterNotNullTo(found)
        }
        return found.size
    }

    private suspend fun info(active: String, allLines: List<OcrText>, area: Rect): List<Replacement> {
        val out = ArrayList<Replacement>()
        val lines = allLines
        // Keyword icons inside a sentence cut it into pieces: whole rows are tried first, then
        // the pieces on their own ("Dimensional Slice" beside "x3").
        val joined = joinRows(lines)
        val rows = (joined + lines).distinct().sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }, { -it.bounds.width() }))
        val used = HashSet<OcrText>()
        val taken = ArrayList<Rect>()
        fun free(t: OcrText) = t !in used && taken.none { covers(it, t.bounds) || covers(t.bounds, it) }
        val keywords = strings.infoKeywords(active)
        for ((i, first) in rows.withIndex()) {
            if (!free(first)) continue
            // A description wraps: try this row alone and with the rows that continue it below.
            val group = arrayListOf(first)
            var best: Triple<List<OcrText>, Pair<String, LineMatch>, Boolean>? = null
            var k = i
            var misses = 0
            while (group.size <= 8) {
                val text = group.joinToString(" ") { it.text }
                val norm = TextNormalizer.normalize(text).let { if (group.size == 1) canonicalTab(it) else it }
                // One short row: a name, button or tab (else a short description such as
                // "Targets randomly"); several rows: a description.
                val short = group.size == 1 && norm.split(' ').size <= 4
                // "Sanity Cost 10": a label with its number beside it; the number stays as drawn.
                val bare = if (group.size == 1) withoutTrailingNumber(group[0]).takeIf { it !== group[0] } else null
                var label = if (short) infoLabel(active, norm, isCaps(text)) else null
                if (label == null && short && bare != null) {
                    label = infoLabel(active, TextNormalizer.normalize(bare.text), isCaps(bare.text))
                    if (label != null) {
                        best = Triple(listOf(bare), label, true)
                        break
                    }
                }
                val hit = if (norm in SINNERS || norm.count { it in 'a'..'z' } < 3) null else label ?: infoLine(active, norm)
                if (hit != null && (best == null || hit.second.score >= best.second.second.score - 0.01)) {
                    best = Triple(group.toList(), hit, label != null)
                    misses = 0
                } else if (best != null && ++misses >= 2) {
                    break
                }
                val last = group.last()
                val next = rows.drop(k + 1).firstOrNull { free(it) && it !in group && continues(last, first, it) } ?: break
                k = rows.indexOf(next)
                group += next
            }
            val (pieces, hit, short) = best ?: continue
            // E.G.O names also stand in the Identity's E.G.O list: only a title (top of the
            // screen) names the owner.
            val title = pieces[0].bounds.top < area.top + area.height() / 5
            ownerOf(hit.second, title)?.let { infoOwner = it }
            used += pieces
            pieces.forEach { taken += it.bounds }
            val bounds = Rect(pieces[0].bounds).apply { pieces.forEach { union(it.bounds) } }
            val lh = pieces.map { it.lineHeight }.sorted()[pieces.size / 2]
            val source = OcrText(pieces.joinToString(" ") { it.text }, bounds, lh, pieces.size, pieces.flatMap { it.words }.distinct())
            // Descriptions wrap and stay left-aligned; names, buttons and tabs keep one line.
            out += if (short) {
                val text = fillNumbers(StringRepository.expandInfoKeywords(hit.first, keywords), source.text)
                Replacement(source, text.replace('\n', ' '), false, info = true)
            } else {
                // Tags and statuses keep their identity, to be drawn in the game's colours with icons.
                val en = strings.englishKeywords()
                val raw = fillNumbers(hit.first, source.text)
                val marked = InfoText.mark(raw, keywords, en.tags)
                val names = InfoText.ids(raw).mapNotNull { id -> en.names[id]?.let { id to TextNormalizer.normalize(it) } }.toMap()
                Replacement(source, marked, false, storyLine = true, note = true, info = true, englishNames = names)
            }
        }
        return out
    }

    /** "Sanity Cost 10": the label without the number beside it (the number stays as drawn). */
    private fun withoutTrailingNumber(t: OcrText): OcrText {
        val w = t.words
        if (w.size !in 2..5 || !w.last().text.all { it.isDigit() }) return t
        val keep = w.dropLastWhile { x -> x.text.all { it.isDigit() } }
        if (keep.isEmpty() || keep.none { x -> x.text.count { it.isLetter() } >= 3 }) return t
        val box = Rect(keep[0].bounds).apply { keep.forEach { union(it.bounds) } }
        return OcrText(keep.joinToString(" ") { it.text }, box, t.lineHeight, t.lineCount, keep)
    }

    /** Pieces of one row that stand close together (split by an icon) joined left to right. */
    private fun joinRows(lines: List<OcrText>): List<OcrText> {
        val out = ArrayList<OcrText>()
        val left = lines.sortedBy { it.bounds.left }.toMutableList()
        while (left.isNotEmpty()) {
            var row = left.removeAt(0)
            var grew = true
            while (grew) {
                grew = false
                val lh = row.lineHeight.coerceAtLeast(1)
                val next = left.firstOrNull { o ->
                    val overlap = minOf(row.bounds.bottom, o.bounds.bottom) - maxOf(row.bounds.top, o.bounds.top)
                    overlap * 2 >= minOf(row.bounds.height(), o.bounds.height()) &&
                        o.bounds.left - row.bounds.right in -lh / 2..lh * 5 / 2
                } ?: break
                left.remove(next)
                row = OcrText(row.text + " " + next.text, Rect(row.bounds).apply { union(next.bounds) }, maxOf(row.lineHeight, next.lineHeight), 1, row.words + next.words)
                grew = true
            }
            out += row
        }
        return out
    }

    /** More than a third of [b] lies inside [a]. */
    private fun covers(a: Rect, b: Rect): Boolean {
        val i = Rect()
        if (!i.setIntersect(a, b)) return false
        return i.width() * i.height() * 3 > b.width() * b.height()
    }

    /** [next] is the row under [last] in the same column ([first] is where the text starts). */
    private fun continues(last: OcrText, first: OcrText, next: OcrText): Boolean {
        val lh = last.lineHeight.coerceAtLeast(1)
        val gap = next.bounds.top - last.bounds.bottom
        // Up to an empty line between them: a passive's paragraphs are one string.
        return gap in -lh / 2..lh * 9 / 4 && kotlin.math.abs(next.bounds.left - first.bounds.left) <= lh * 2
    }

    /** Placeholders ("Unlocked at Tier {0}") take the numbers read on screen, in order. */
    private fun fillNumbers(text: String, seen: String): String {
        if ('{' !in text) return text
        val numbers = Regex("\\d+").findAll(seen).map { it.value }.toList()
        return Regex("\\{(\\d)}").replace(text) { m -> numbers.getOrNull(m.groupValues[1].toInt()) ?: numbers.lastOrNull() ?: "" }
    }

    /** A name, button or tab: exactly, or close for longer ones (decorative fonts). */
    private suspend fun infoLabel(active: String, norm: String, caps: Boolean = false): Pair<String, LineMatch>? {
        if (norm.length < 3 || norm.none { it in 'a'..'z' }) return null
        // The sinner's name, drawn huge and faded behind the title, stays as it is.
        if (norm in SINNERS) return null
        val key = "l:$caps:$norm"
        if (infoCache.containsKey(key)) return infoCache[key]
        val table = strings.infoLabels()
        // "Skill1", "Unlocked at Tier 3": the strings say "Skill {0}", "Unlocked at Tier {0}".
        val numbered = NUMBER.replace(norm.replace(LETTER_DIGIT, "$1 $2"), "0")
        val hit = translateInfo(active, table[norm].orEmpty(), 1.0, caps)
            ?: translateInfo(active, table[numbered].orEmpty().takeIf { numbered != norm }.orEmpty(), 0.99, caps)
            ?: run {
            if (norm.length < 8) return@run null
            table.keys.asSequence()
                .filter { kotlin.math.abs(it.length - norm.length) <= 3 }
                .map { it to LineMatcher.similarity(norm, it) }
                .filter { it.second >= 0.85 }
                .sortedByDescending { it.second }
                .take(5)
                .toList()
                .firstNotNullOfOrNull { (k, sim) -> translateInfo(active, table.getValue(k), sim, caps) }
        }
        infoCache[key] = hit
        return hit
    }

    /**
     * One English word is used by many strings ("Skill", "Passives"): the screens' own file first,
     * then the translation most of them agree on.
     */
    private suspend fun translateInfo(active: String, uses: List<ReferenceCandidate>, score: Double, caps: Boolean = false): Pair<String, LineMatch>? {
        if (uses.isEmpty()) return null
        val tr = strings.translations(active, uses.map { it.path })
        val found = uses.filter { it.path in tr }
        if (found.isEmpty()) return null
        val rank = { c: ReferenceCandidate -> INFO_RANK.indexOfFirst { c.path.startsWith(it) }.let { if (it < 0) INFO_RANK.size else it } }
        val bestRank = found.minOf(rank)
        val pool = found.filter { rank(it) == bestRank }
        // Ties: the letter case the screen shows ("Passives", not "PASSIVES"; "E.G.O" in capitals).
        val votes = pool.groupBy { cleanInfo(tr.getValue(it.path)) }
        val c = votes.entries.maxWith(compareBy({ it.value.size }, { (it.key == it.key.uppercase()) == caps })).value.first()
        val text = cleanInfo(tr.getValue(c.path))
        if (caps && text != text.uppercase()) return text.uppercase() to LineMatch(c.path, score, false, c.rowId)
        return text to LineMatch(c.path, score, false, c.rowId)
    }

    /** A tab name read with a wrong letter ("skil", "e g 0") as the name itself. */
    private fun canonicalTab(norm: String): String {
        val glued = norm.replace(" ", "")
        TAB_EGO[glued]?.let { return "e g o" }
        if (' ' in norm || norm.length < 4 || norm.any { it.isDigit() }) return norm
        return TAB_NAMES.firstOrNull { it != norm && kotlin.math.abs(it.length - norm.length) <= 1 && LineMatcher.similarity(norm, it) >= 0.8 } ?: norm
    }

    /** Text written in capitals only ("E.G.O", "MAX"). */
    private fun isCaps(text: String): Boolean = text.count { it.isLetter() } >= 2 && text.none { it.isLowerCase() }

    /** Pack-only markup the game would draw differently ("[font=...]"). */
    private fun cleanInfo(text: String) = FONT_TAG.replace(text, "").trim()

    /**
     * A description: a whole skill, coin, passive or status text. The same words recur across
     * hundreds of skills, so the exact phrase is looked up first.
     */
    private suspend fun infoLine(active: String, norm: String): Pair<String, LineMatch>? {
        val owner = infoOwner
        val key = "d:$owner:$norm"
        if (infoCache.containsKey(key)) return infoCache[key]
        if (owner != null) {
            val own = strings.ownedStrings(owner)
                .mapNotNull { LineMatcher.score(norm, it, null) }
                .filter { it.score >= 0.80 && !it.partial }
                .sortedByDescending { it.score }
                .take(12)
            val trs = strings.translations(active, own.map { it.path })
            own.firstOrNull { it.path in trs }?.let { m ->
                val hit = cleanInfo(trs.getValue(m.path)) to m
                infoCache[key] = hit
                return hit
            }
        }
        val phrase = strings.searchEnglish("\"$norm\"", 300)
            .filter { StringRepository.isInfo(it.path.substringBefore('|')) }
            .mapNotNull { LineMatcher.score(norm, it, null) }
            .filter { it.score >= 0.85 && !it.partial }
            .sortedByDescending { it.score }
        // Identical lines of many skills: any of them the pack translates will do.
        val top = phrase.take(400)
        val trs = strings.translations(active, top.map { it.path })
        val hit = top.firstOrNull { it.path in trs }?.let { cleanInfo(trs.getValue(it.path)) to it }
            ?: fuzzy(active, norm, info = true)?.takeIf { !it.second.partial && it.second.score >= 0.85 }
                ?.let { cleanInfo(it.first) to it.second }
        infoCache[key] = hit
        return hit
    }

    /** "Personalities|dataList/10116/title" or "Skills_personality-01|dataList/1011601/..." -> "10116". */
    private fun ownerOf(m: LineMatch, title: Boolean): String? {
        val file = m.file
        val id = m.path.substringAfter('|').split('/').getOrNull(1) ?: return null
        if (id.length < 5 || !id.all { it.isDigit() }) return null
        return when {
            file.startsWith("Personalities") || file.startsWith("Egos") -> id.takeIf { title }
            (file.startsWith("Skills_personality") || file.startsWith("Skills_Ego") || file.startsWith("Passive")) &&
                m.score >= 0.95 && id.length >= 7 -> id.take(5)
            else -> null
        }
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
        private const val NOTE_MS = 15_000L
        private const val INFO_MS = 8_000L
        private val TAB_NAMES = listOf("summary", "skill", "sanity")
        private val TAB_EGO = mapOf("ego" to "ego", "eg0" to "ego", "e60" to "ego", "eco" to "ego", "ec0" to "ego", "e6o" to "ego")
        private val SKILL_TAB = Regex("skill ?[1-3]")
        private val SINNERS = setOf(
            "yi sang", "faust", "don quixote", "ryoshu", "meursault", "hong lu", "heathcliff",
            "ishmael", "rodion", "sinclair", "outis", "gregor", "dante",
        )
        private val INFO_RANK = listOf(
            "Personalities", "Egos", "Skills", "Passive", "MainUIText", "ResistText", "PanicInfo",
            "Bufs", "BattleKeywords", "MentalCondition", "BattleUIText",
        )
        private val FONT_TAG = Regex("\\[font=[^\\]]*\\]")
        private val NUMBER = Regex("\\d+")
        private val LETTER_DIGIT = Regex("([a-z])(\\d)")
        private val LABEL_FIELDS = setOf("teller", "title", "place", "name", "nickName")

        /** Slogans and captions outside the story that also occur in a story file. */
        private val BLOCKED = listOf("face the sin", "save the ego", "touch to start")
    }
}
