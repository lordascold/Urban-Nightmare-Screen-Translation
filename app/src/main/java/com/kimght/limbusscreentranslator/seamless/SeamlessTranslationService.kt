package com.kimght.limbusscreentranslator.seamless

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Built-in translation. Reads everything on the game's screen with on-device OCR, finds each piece
 * of text among the game's English strings and repaints it in place with the active pack's
 * translation: dialogue, names, menus, buttons, battle. The game's files and process are untouched.
 *
 * Android 14+: the game's window is captured on its own, so the translation layer never hides the
 * English text from the recogniser and every tap goes straight to the game.
 * Android 11-13: only the whole screen can be captured, so the layer steps aside for a moment
 * whenever a new frame is read.
 */
@AndroidEntryPoint
class SeamlessTranslationService : AccessibilityService() {

    @Inject
    lateinit var translator: ScreenTranslator

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainExecutor = Executor { Handler(Looper.getMainLooper()).post(it) }
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val passive = Build.VERSION.SDK_INT >= 34
    private var canvas: TranslationCanvas? = null

    @Volatile
    private var foregroundPackage: String? = null
    private var lastThumb: IntArray? = null
    private var lastNorm: String? = null
    private var failedCaptures = 0
    private var prevThumb: IntArray? = null

    /** When the game left the foreground (0 while it is in front). */
    @Volatile
    private var awaySince = 0L

    /** A launcher-only session ends once the game has been away for long. */
    private fun sessionExpired(): Boolean =
        awaySince != 0L && SystemClock.elapsedRealtime() - awaySince > SESSION_AWAY_MS && isLauncherOnly(this)

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        addCanvas()
        scope.launch {
            status = Status.PREPARING
            runCatching { translator.prepare() }.onFailure { Log.e(TAG, "english strings", it) }
            status = Status.READY
            loop()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg.startsWith("com.android.systemui")) return
        if (pkg == GAME_PACKAGE) awaySince = 0L
        else if (foregroundPackage == GAME_PACKAGE) awaySince = SystemClock.elapsedRealtime()
        foregroundPackage = pkg
        diag.foreground = pkg.substringAfterLast('.')
        if (pkg != GAME_PACKAGE) {
            canvas?.clear()
            shown = emptyList()
            lastThumb = null
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        running = false
        scope.cancel()
        canvas?.let { c -> runCatching { getSystemService(WindowManager::class.java).removeView(c) } }
        canvas = null
        runCatching { recognizer.close() }
        super.onDestroy()
    }

    private fun addCanvas() {
        val view = TranslationCanvas(this)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            title = "LimbusTranslation"
        }
        getSystemService(WindowManager::class.java).addView(view, p)
        canvas = view
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun loop() {
        while (scope.isActive) {
            if (sessionExpired()) endSession(this)
            if (!isActive(this)) {
                canvas?.clear()
                shown = emptyList()
                delay(1000)
                continue
            }
            val frame = runCatching { capture() }.onFailure { diag.error = it.toString() }.getOrNull()
            if (frame == null) {
                // Screenshots are rate-limited and fail now and then: keep the translation up
                // through short gaps, clear it only when the game is really gone.
                if (foregroundPackage == GAME_PACKAGE) diag.captureFailures++
                if (++failedCaptures >= 4 || foregroundPackage != GAME_PACKAGE) {
                    canvas?.clear()
                    shown = emptyList()
                    lastThumb = null
                }
                delay(400)
                continue
            }
            failedCaptures = 0
            runCatching { process(frame) }.onFailure { Log.w(TAG, "frame", it) }
            frame.bitmap.recycle()
            // Android 11-13 must hide the layer to look under it: do that rarely while it is up.
            delay(if (!passive && canvas?.hasLabels == true) SLOW_INTERVAL_MS else INTERVAL_MS)
        }
    }

    /**
     * A captured frame. [sx]/[sy] convert screen pixels to bitmap pixels: the game's surface is
     * often rendered below screen resolution (e.g. Samsung Game Booster), so they are measured
     * from the window bounds, never assumed to be 1.
     */
    private class Frame(val bitmap: Bitmap, val sx: Float, val sy: Float, val offsetX: Int, val offsetY: Int, val screen: Rect)

    private suspend fun process(frame: Frame) {
        diag.frames++
        val thumb = withContext(Dispatchers.Default) { FrameTools.thumbnail(frame.bitmap) }
        // Scrolling or a screen transition: anything drawn now would land in the wrong place.
        // Take the translation down and read the screen again once it holds still.
        // In a story scene only the dialogue box matters: a camera shake or flash behind it must
        // not hold the translation back until the animation ends.
        val moving = if (translator.storyScene()) {
            FrameTools.changedShare(prevThumb, thumb, fromTop = DIALOGUE_TOP) > DIALOGUE_MOTION_SHARE
        } else {
            FrameTools.changedShare(prevThumb, thumb) > MOTION_SHARE
        }
        prevThumb = thumb
        if (moving) {
            canvas?.clear()
            shown = emptyList()
            lastPlans.clear()
            lastThumb = null
            return
        }
        // A list scrolled under a label (too small to count as motion): that label now covers
        // other text. Take it down at once; the screen is read again when it holds still.
        if (shown.isNotEmpty()) {
            val (still, moved) = withContext(Dispatchers.Default) { shown.partition { unchanged(it, frame) } }
            if (moved.isNotEmpty()) {
                shown = still
                canvas?.show(still.map { it.label })
                lastThumb = null
                return
            }
        }
        val diff = FrameTools.frameDiff(lastThumb, thumb)
        if (diff <= 4) return
        lastThumb = thumb

        val text = recognize(frame.bitmap) ?: return
        val blocks = text.textBlocks.mapNotNull { b ->
            val box = b.boundingBox ?: return@mapNotNull null
            // A row of separate buttons or tabs ("Summary  Skill  E.G.O  Sanity") can come back as
            // one line: cut it where the words stand far apart.
            val lines = b.lines.flatMap { l ->
                val lb = l.boundingBox ?: return@flatMap emptyList()
                val words = l.elements.mapNotNull { e -> e.boundingBox?.let { e.text to it } }
                val lh = (lb.height() / frame.sy).roundToInt()
                val complete = words.isNotEmpty() && words.size == l.elements.size
                val groups = if (complete && words.size > 1) Paragraphs.groupAtGaps(words, lb.height()) else emptyList()
                if (groups.size > 1) {
                    groups.map { g ->
                        val box = Rect(g[0].second).apply { g.forEach { union(it.second) } }
                        OcrText(g.joinToString(" ") { it.first }, toScreen(box, frame), lh, 1, g.map { OcrWord(it.first, toScreen(it.second, frame)) })
                    }
                } else {
                    listOf(OcrText(l.text, toScreen(lb, frame), lh, 1, if (complete) words.map { OcrWord(it.first, toScreen(it.second, frame)) } else emptyList()))
                }
            }
            val heights = lines.map { it.lineHeight }.sorted()
            val lh = if (heights.isEmpty()) (box.height() / frame.sy).roundToInt() else heights[heights.size / 2]
            OcrBlock(OcrText(b.text.replace('\n', ' '), toScreen(box, frame), lh, b.lines.size.coerceAtLeast(1)), lines)
        }
        // The game's start-up warning: it was started again. If not from the launcher just now,
        // a launcher-only session is over.
        if (isLauncherOnly(this) && blocks.any { STARTUP_MARK in it.whole.text.uppercase() } &&
            System.currentTimeMillis() - sessionStartedAt(this) > SESSION_START_GRACE_MS
        ) {
            endSession(this)
            canvas?.clear()
            shown = emptyList()
            return
        }
        val replacements = withContext(Dispatchers.Default) { translator.translate(blocks, gameArea(frame)) }
        diag.blocks = blocks.size
        diag.translated = replacements.size
        diag.sample = blocks.maxByOrNull { it.whole.text.length }?.whole?.text?.take(60) ?: ""
        diag.packReady = translator.activePackReady()

        // Full-screen capture: wait for the typewriter reveal to settle before painting.
        val norm = replacements.joinToString("|") { it.source.text }
        if (!passive && replacements.any { it.partial } && norm != lastNorm) {
            lastNorm = norm
            lastThumb = null
            return
        }
        lastNorm = norm

        // A new story line that was not matched for certain must read the same twice in a row
        // before it replaces anything: a shake or flash garbles one frame, not two.
        val shownTexts = shown.map { it.text }.toSet()
        val unconfirmed = replacements.filter { it.storyLine && !it.note && !it.sure && it.text !in shownTexts }
        val pendingNow = unconfirmed.joinToString("|") { it.text }
        val accepted = if (unconfirmed.isEmpty() || pendingNow == pendingKey) replacements else replacements - unconfirmed.toSet()
        if (unconfirmed.isNotEmpty() && pendingNow != pendingKey) {
            pendingKey = pendingNow
            lastThumb = null
        } else {
            pendingKey = null
        }

        val labels = withContext(Dispatchers.Default) {
            // One size for all dialogue on screen: the median of the dialogue blocks, snapped.
            val dialogueLh = accepted.filter { it.storyLine && !it.note }
                .map { it.source.lineHeight }
                .sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
            newPlans.clear()
            // Dialogue first; a name or caption that would cover an already placed label is dropped.
            val placed = ArrayList<Shown>()
            for (r in accepted) {
                val l = paint(r, frame, dialogueLh)
                if (placed.any { overlaps(it.label.plan.bounds, l.plan.bounds) }) continue
                // Short labels (names, topic titles) sit in lists that scroll on their own; story
                // and note text is followed by the whole-screen motion check instead.
                // On the Identity / E.G.O screens names and tabs shimmer: they are kept through a
                // missed reading. Skill text scrolls and changes with the tab: it is watched, and a
                // description no longer read is taken down, never left over the new text.
                val watched = !r.storyLine || r.note
                val sig = signature(r.source.bounds, frame)
                val keep = (r.storyLine && !r.note) || (r.info && !r.storyLine)
                placed += Shown(l, r.source.bounds, if (watched) sig else null, r.text, keep, sig, 0)
            }
            // A reading that missed a line still on screen (animation over the text, OCR hiccup):
            // keep its translation while the game's text under it is unchanged, a few times at most.
            for (old in shown) {
                if (!old.story || old.misses >= MAX_MISSES) continue
                if (placed.any { overlaps(it.label.plan.bounds, old.label.plan.bounds) }) continue
                if (FrameTools.signatureDiff(old.keepSig, signature(old.source, frame)) > 14) continue
                placed += Shown(old.label, old.source, old.sig, old.text, true, old.keepSig, old.misses + 1)
            }
            lastPlans.clear(); lastPlans.putAll(newPlans)
            placed
        }
        // Reading the screen takes a moment: if a list moved meanwhile, labels painted from the
        // old frame would sit on the wrong rows. Check against a fresh frame before showing.
        var ready: List<Shown> = labels
        if (passive && labels.any { it.sig != null }) {
            val fresh = runCatching { capture() }.getOrNull()
            if (fresh != null) {
                ready = withContext(Dispatchers.Default) { labels.filter { unchanged(it, fresh) } }
                fresh.bitmap.recycle()
                if (ready.size < labels.size) lastThumb = null
            }
        }
        labels.filter { it !in ready && shown.none { s -> s.label === it.label } }.forEach { it.label.patch.recycle() }
        shown = ready
        canvas?.show(ready.map { it.label })
    }

    /** A label on screen, with a fingerprint of the game text under it (null: not watched). */
    private class Shown(
        val label: PaintedLabel,
        val source: Rect,
        val sig: IntArray?,
        val text: String = "",
        val story: Boolean = false,
        val keepSig: IntArray = IntArray(0),
        val misses: Int = 0,
    )

    private var pendingKey: String? = null

    @Volatile private var shown: List<Shown> = emptyList()

    private fun signature(screenBox: Rect, f: Frame): IntArray =
        FrameTools.regionSignature(f.bitmap, FrameTools.clampRect(toBitmap(screenBox, f), f.bitmap.width, f.bitmap.height))

    private fun unchanged(s: Shown, f: Frame): Boolean {
        val sig = s.sig ?: return true
        return FrameTools.signatureDiff(sig, signature(s.source, f)) <= 14
    }

    private fun paint(r: Replacement, frame: Frame, dialogueLh: Int?): PaintedLabel {
        val text = if (r.info && r.storyLine) infoText(r, frame) else TextStyler.render(r.text)
        // Same text in (almost) the same place as last frame: keep its exact box and size,
        // so OCR jitter never makes labels twitch.
        val previous = lastPlans[r.text]?.takeIf { (src, _) -> near(src, r.source.bounds, r.source.lineHeight) }
        val plan = previous?.second ?: LabelLayout.plan(r.source, text, frame.screen, if (r.note || !r.storyLine) null else dialogueLh, r.storyLine, r.note, r.info)
        newPlans[r.text] = r.source.bounds to plan
        val textBox = toBitmap(r.source.bounds, frame)
        val palette = FrameTools.palette(frame.bitmap, FrameTools.clampRect(textBox, frame.bitmap.width, frame.bitmap.height))
        return PaintedLabel(
            plan = plan,
            patch = FrameTools.inpaint(frame.bitmap, toBitmap(plan.bounds, frame)),
            text = text,
            // Skill and passive text carries its own colours (spans); this is the plain colour.
            color = if (r.info && r.storyLine) INFO_TEXT else palette.text,
        )
    }

    /** Colours seen last for each tag and status (by id), for when its English word is not read. */
    private val inkMemory = HashMap<String, Int>()

    /**
     * A skill, coin or passive text as the game draws it: each timing tag and status in the
     * colour of its English word on screen, statuses underlined with their icon copied from
     * just left of the English word, the rest in the plain text colour.
     */
    private fun infoText(r: Replacement, frame: Frame): CharSequence {
        val src = r.source
        val found = HashMap<String, android.graphics.Rect>()
        for ((id, name) in r.englishNames) InfoText.find(src, name)?.let { found[id] = it }
        val wb = frame.bitmap.width
        val hb = frame.bitmap.height
        // Plain colour: from words that are not a tag or status.
        val plainWords = src.words.filter { w -> found.values.none { android.graphics.Rect.intersects(it, w.bounds) } }
            .filter { w -> w.text.count { it.isLetter() } >= 3 }
        val plain = plainWords.take(6).mapNotNull { w ->
            FrameTools.palette(frame.bitmap, FrameTools.clampRect(toBitmap(w.bounds, frame), wb, hb)).text
        }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: INFO_TEXT
        val iconSize = (src.lineHeight * 1.0f).roundToInt()
        return InfoText.render(r.text, plain, iconSize) { id, keyword ->
            val box = found[id]
            val ink = box?.let { FrameTools.inkColor(frame.bitmap, toBitmap(it, frame)) }
            if (ink != null) inkMemory[id] = ink
            val icon = if (keyword && box != null) {
                FrameTools.iconAt(frame.bitmap, toBitmap(InfoText.iconBox(box, src.lineHeight), frame))
            } else null
            InfoText.Look(ink ?: inkMemory[id] ?: defaultInk(id, keyword), icon)
        }
    }

    private fun defaultInk(id: String, keyword: Boolean): Int = when {
        keyword -> KEYWORD_INK
        id.startsWith("OnSucceedAttack") || id.startsWith("WinDuelAttack") || id.startsWith("Critical") -> HIT_INK
        else -> USE_INK
    }

    /** True when the two boxes share more than a quarter of the smaller one. */
    private fun overlaps(a: Rect, b: Rect): Boolean {
        val i = Rect()
        if (!i.setIntersect(a, b)) return false
        val smaller = minOf(a.width() * a.height(), b.width() * b.height()).coerceAtLeast(1)
        return i.width() * i.height() * 4 > smaller
    }

    private fun gameArea(f: Frame) = Rect(
        f.offsetX,
        f.offsetY,
        f.offsetX + (f.bitmap.width / f.sx).roundToInt(),
        f.offsetY + (f.bitmap.height / f.sy).roundToInt(),
    )

    private val lastPlans = HashMap<String, Pair<Rect, LabelPlan>>()
    private val newPlans = HashMap<String, Pair<Rect, LabelPlan>>()

    private fun near(a: Rect, b: Rect, lineHeight: Int): Boolean {
        val t = maxOf(4, lineHeight / 3)
        return kotlin.math.abs(a.left - b.left) <= t && kotlin.math.abs(a.top - b.top) <= t &&
            kotlin.math.abs(a.right - b.right) <= t * 2 && kotlin.math.abs(a.bottom - b.bottom) <= t
    }

    private fun toBitmap(r: Rect, f: Frame) = Rect(
        ((r.left - f.offsetX) * f.sx).roundToInt(),
        ((r.top - f.offsetY) * f.sy).roundToInt(),
        ((r.right - f.offsetX) * f.sx).roundToInt(),
        ((r.bottom - f.offsetY) * f.sy).roundToInt(),
    )

    private fun toScreen(r: Rect, f: Frame) = Rect(
        (r.left / f.sx).roundToInt() + f.offsetX,
        (r.top / f.sy).roundToInt() + f.offsetY,
        (r.right / f.sx).roundToInt() + f.offsetX,
        (r.bottom / f.sy).roundToInt() + f.offsetY,
    )

    private suspend fun recognize(bitmap: Bitmap): Text? = suspendCancellableCoroutine { cont ->
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { cont.resume(it) }
            .addOnFailureListener { cont.resume(null) }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun capture(): Frame? {
        val screen = screenRect()
        if (passive) {
            val window = gameWindow() ?: return null
            val bounds = Rect().also { window.getBoundsInScreen(it) }
            val id = window.id
            val bmp = suspendCancellableCoroutine<Bitmap?> { cont ->
                takeScreenshotOfWindow(id, mainExecutor, screenshotCallback { cont.resume(it) })
            } ?: return null
            return frameOf(bmp, bounds, screen)
        }
        if (foregroundPackage != GAME_PACKAGE) return null
        val c = canvas
        val hide = c != null && c.hasLabels
        if (hide) {
            c!!.visibility = View.INVISIBLE
            delay(48)
        }
        val bmp = suspendCancellableCoroutine<Bitmap?> { cont ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, screenshotCallback { cont.resume(it) })
        }
        if (hide) c!!.visibility = View.VISIBLE
        bmp ?: return null
        return frameOf(bmp, screen, screen)
    }

    private suspend fun frameOf(full: Bitmap, bounds: Rect, screen: Rect): Frame =
        withContext(Dispatchers.Default) {
            val (small, _) = FrameTools.downscale(full)
            if (small !== full) full.recycle()
            val w = if (bounds.width() > 0) bounds.width() else screen.width()
            val h = if (bounds.height() > 0) bounds.height() else screen.height()
            diag.window = "${w}x$h@${small.width}x${small.height}"
            Frame(small, small.width / w.toFloat(), small.height / h.toFloat(), bounds.left, bounds.top, screen)
        }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun screenshotCallback(done: (Bitmap?) -> Unit) = object : TakeScreenshotCallback {
        override fun onSuccess(result: ScreenshotResult) {
            val hb = result.hardwareBuffer
            val bmp = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
            hb.close()
            done(bmp)
        }

        override fun onFailure(errorCode: Int) {
            diag.error = "screenshot error $errorCode"
            done(null)
        }
    }

    private fun gameWindow(): AccessibilityWindowInfo? {
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        apps.firstOrNull { w -> w.root?.packageName?.toString() == GAME_PACKAGE }?.let { return it }
        if (foregroundPackage == GAME_PACKAGE) return apps.firstOrNull { it.isActive } ?: apps.firstOrNull()
        return null
    }

    private fun screenRect(): Rect {
        val wm = getSystemService(WindowManager::class.java)
        return Rect(wm.maximumWindowMetrics.bounds)
    }

    enum class Status { OFF, PREPARING, READY }

    /** Live counters shown in Settings so a player can tell what the service sees. */
    class Diagnostics {
        @Volatile var frames = 0
        @Volatile var captureFailures = 0
        @Volatile var blocks = 0
        @Volatile var translated = 0
        @Volatile var sample = ""
        @Volatile var window = "-"
        @Volatile var error = ""
        @Volatile var packReady = true
        @Volatile var foreground = ""

        fun summary(): String = buildString {
            append("frames=").append(frames).append(" fail=").append(captureFailures)
            append(" window=").append(window).append(" fg=").append(foreground)
            append("\nblocks=").append(blocks).append(" translated=").append(translated)
            if (!packReady) append(" PACK-NOT-IMPORTED")
            if (sample.isNotEmpty()) append("\nocr: \"").append(sample).append('"')
            if (error.isNotEmpty()) append("\nerr: ").append(error)
        }
    }

    companion object {
        const val GAME_PACKAGE = "com.ProjectMoon.LimbusCompany"
        private const val TAG = "SeamlessTranslation"
        private const val INTERVAL_MS = 300L
        private const val SLOW_INTERVAL_MS = 1200L
        private const val MOTION_SHARE = 0.18f
        private const val INFO_TEXT = 0xFFE8E3D8.toInt()
        // Guesses for tags and statuses whose English word was not read on screen (from screenshots).
        private const val KEYWORD_INK = 0xFFE0B341.toInt()
        private const val HIT_INK = 0xFF8BD45E.toInt()
        private const val USE_INK = 0xFF5FC8E0.toInt()
        private const val DIALOGUE_TOP = 0.6f
        private const val DIALOGUE_MOTION_SHARE = 0.45f
        private const val MAX_MISSES = 3
        private const val SCENE_CHANGE_DIFF = 28
        private const val PREFS = "seamless"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_LAUNCHER_ONLY = "launcher_only"
        private const val KEY_SESSION_AT = "session_at"
        private const val SESSION_AWAY_MS = 3 * 60_000L
        private const val SESSION_START_GRACE_MS = 120_000L
        private const val STARTUP_MARK = "TRIGGER WARNING"

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var status: Status = Status.OFF
            private set

        val diag = Diagnostics()

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        }

        /** Translate only in a game started from this app (its "Play" button, shortcut or tile). */
        fun isLauncherOnly(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LAUNCHER_ONLY, true)

        fun setLauncherOnly(context: Context, value: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LAUNCHER_ONLY, value).apply()
        }

        private fun sessionStartedAt(context: Context): Long =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_SESSION_AT, 0L)

        /** The game is being started from this app: translate it. */
        fun startSession(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ENABLED, true)
                .putLong(KEY_SESSION_AT, System.currentTimeMillis())
                .apply()
        }

        fun endSession(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_SESSION_AT, 0L).apply()
        }

        private fun inSession(context: Context): Boolean = sessionStartedAt(context) != 0L

        /** Whether the translation is drawn now: the switch is on and, in launcher-only mode, a session runs. */
        fun isActive(context: Context): Boolean =
            isEnabled(context) && (!isLauncherOnly(context) || inSession(context))
    }
}
