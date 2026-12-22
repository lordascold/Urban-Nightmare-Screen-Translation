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
    private val notifier by lazy { StatusNotifier(this) }
    private var lastReadKey: String? = null
    private var lastReplacements: List<Replacement>? = null
    private var lastTranslatedAt = 0L
    private var ocrFailures = 0
    /** Checked now and then (it reads the database), not every round. */
    @Volatile private var packMissing = false
    private var packCheckedAt = 0L

    /** What the notification says: from the service's own state, once per round. */
    private fun updateNotification() {
        val state = when {
            !isEnabled(this) -> StatusNotifier.State.PAUSED
            !isActive(this) -> StatusNotifier.State.WAITING_LAUNCH
            status == Status.PREPARING -> StatusNotifier.State.PREPARING
            packMissing -> StatusNotifier.State.NO_PACK
            foregroundPackage != GAME_PACKAGE -> StatusNotifier.State.NO_GAME
            failedCaptures >= 4 -> StatusNotifier.State.CAPTURE_FAILS
            ocrFailures >= 3 -> StatusNotifier.State.OCR_FAILS
            shown.isNotEmpty() -> StatusNotifier.State.TRANSLATING
            else -> StatusNotifier.State.NOTHING_HERE
        }
        notifier.show(state, isLite(this))
    }
    @Volatile private var lastCaptureAt = 0L

    /** When the game left the foreground (0 while it is in front). */
    @Volatile
    private var awaySince = 0L

    /** A launcher-only session ends once the game has been away for long. */
    private fun sessionExpired(): Boolean =
        awaySince != 0L && SystemClock.elapsedRealtime() - awaySince > SESSION_AWAY_MS && isLauncherOnly(this)

    override fun onServiceConnected() {
        super.onServiceConnected()
        LabelLayout.init(this)
        running = true
        notifier.show(StatusNotifier.State.PREPARING, isLite(this))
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
        // Turned off by the user or stopped by the system: say so, the overlay is gone.
        runCatching { notifier.stopped() }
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
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - packCheckedAt > PACK_CHECK_MS) {
                packCheckedAt = nowMs
                packMissing = runCatching { !translator.activePackReady() }.getOrDefault(false)
            }
            runCatching { updateNotification() }
            if (!isActive(this)) {
                canvas?.clear()
                shown = emptyList()
                delay(1000)
                continue
            }
            val started = SystemClock.elapsedRealtime()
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
            diag.captureMs = SystemClock.elapsedRealtime() - started
            runCatching { process(frame) }.onFailure { Log.w(TAG, "frame", it) }
            diag.roundMs = SystemClock.elapsedRealtime() - started
            diag.lite = isLite(this)
            frame.bitmap.recycle()
            // Android 11-13 must hide the layer to look under it: do that rarely while it is up.
            // Otherwise read again as soon as the system allows another screenshot: the time spent
            // reading this frame counts towards the wait.
            val lite = isLite(this)
            if (!passive) {
                delay(
                    if (canvas?.hasLabels == true) (if (lite) LITE_SLOW_INTERVAL_MS else SLOW_INTERVAL_MS)
                    else (if (lite) LITE_INTERVAL_MS else INTERVAL_MS),
                )
            } else {
                val gap = if (lite) LITE_SHOT_GAP_MS else SHOT_GAP_MS
                val sinceShot = SystemClock.elapsedRealtime() - maxOf(started, lastCaptureAt)
                delay((gap - sinceShot).coerceIn(MIN_PAUSE_MS, gap))
            }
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
                // Read the new text in this same round (a new speaker, a new line), not the next.
                shown = still
                canvas?.show(still.map { it.label })
                lastThumb = null
            }
        }
        val diff = FrameTools.frameDiff(lastThumb, thumb)
        if (diff <= 4) {
            // Reading a line takes time: a still screen with the story up keeps the scene going.
            if (shown.any { it.story }) translator.keepScene()
            return
        }
        lastThumb = thumb

        val ocrStart = SystemClock.elapsedRealtime()
        val text = recognize(frame.bitmap)
        if (text == null) {
            ocrFailures++
            return
        }
        ocrFailures = 0
        diag.ocrMs = SystemClock.elapsedRealtime() - ocrStart
        val blocks = text.textBlocks.mapNotNull { b ->
            val box = b.boundingBox ?: return@mapNotNull null
            val lines = b.lines.mapNotNull { l ->
                val lb = l.boundingBox ?: return@mapNotNull null
                OcrText(l.text, toScreen(lb, frame), (lb.height() / frame.sy).roundToInt(), 1)
            }
            val heights = lines.map { it.lineHeight }.sorted()
            val lh = if (heights.isEmpty()) (box.height() / frame.sy).roundToInt() else heights[heights.size / 2]
            OcrBlock(OcrText(b.text.replace('\n', ' '), toScreen(box, frame), lh, lines.size.coerceAtLeast(1)), lines)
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
        val trStart = SystemClock.elapsedRealtime()
        // The same text in the same places as last round (a page being read): the same answer.
        val readKey = blocks.joinToString("\u0000") { b -> b.whole.text + "@" + b.whole.bounds.left / 8 + "," + b.whole.bounds.top / 8 }
        // (Lite mode only: the normal mode searches every reading, as before.)
        val same = isLite(this) && readKey == lastReadKey && lastReplacements != null && trStart - lastTranslatedAt < REUSE_READ_MS
        val replacements = if (same) {
            if (lastReplacements!!.any { it.storyLine }) translator.keepScene()
            lastReplacements!!
        } else {
            lastTranslatedAt = trStart
            withContext(Dispatchers.Default) { translator.translate(blocks, gameArea(frame)) }
        }
        lastReadKey = readKey
        lastReplacements = replacements
        diag.translateMs = SystemClock.elapsedRealtime() - trStart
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

        val paintStart = SystemClock.elapsedRealtime()
        val labels = withContext(Dispatchers.Default) {
            // One size for all dialogue on screen: the median of the dialogue blocks, snapped.
            val dialogueLh = accepted.filter { it.storyLine && !it.note }
                .map { it.source.lineHeight }
                .sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
            newPlans.clear()
            // Dialogue first; a name or caption that would cover an already placed label is dropped.
            val placed = ArrayList<Shown>()
            for (r in accepted) {
                val reused = reusable(r, frame)
                val l = reused ?: paint(r, frame, dialogueLh)
                if (reused != null) newPlans[r.text] = r.source.bounds to reused.plan
                if (placed.any { overlaps(it.label.plan.bounds, l.plan.bounds) }) {
                    if (reused == null) l.patch.recycle()
                    continue
                }
                // Short labels (names, topic titles) sit in lists that scroll on their own; story
                // and note text is followed by the whole-screen motion check instead.
                val watched = !r.storyLine || r.note
                val sig = signature(r.source.bounds, frame)
                // Names and captions, like story lines, are kept through a missed reading while
                // the game's text under them is unchanged.
                placed += Shown(l, r.source.bounds, if (watched) sig else null, r.text, r.storyLine && !r.note, sig, 0, fresh = reused == null, keep = true)
            }
            // A reading that missed a line still on screen (animation over the text, OCR hiccup):
            // keep its translation while the game's text under it is unchanged, a few times at most.
            for (old in shown) {
                if (!old.keep || old.misses >= MAX_MISSES) continue
                if (placed.any { overlaps(it.label.plan.bounds, old.label.plan.bounds) }) continue
                if (FrameTools.signatureDiff(old.keepSig, signature(old.source, frame)) > 14) continue
                placed += Shown(old.label, old.source, old.sig, old.text, old.story, old.keepSig, old.misses + 1, fresh = false, keep = true)
                lastPlans[old.text]?.let { newPlans.putIfAbsent(old.text, it) }
            }
            lastPlans.clear(); lastPlans.putAll(newPlans)
            placed
        }
        diag.paintMs = SystemClock.elapsedRealtime() - paintStart
        // Reading the screen takes a moment: if a list moved meanwhile, labels painted from the
        // old frame would sit on the wrong rows. Check against a fresh frame before showing.
        var ready: List<Shown> = labels
        // (Only when the system allows another screenshot yet: a refused one costs a whole slot.)
        if (passive && !isLite(this) && labels.any { it.sig != null && it.fresh } && SystemClock.elapsedRealtime() - lastCaptureAt >= SHOT_GAP_MS) {
            val fresh = runCatching { capture() }.getOrNull()
            if (fresh != null) {
                ready = withContext(Dispatchers.Default) { labels.filter { unchanged(it, fresh) } }
                fresh.bitmap.recycle()
                if (ready.size < labels.size) lastThumb = null
            }
        }
        labels.filter { it !in ready && shown.none { s -> s.label === it.label } }.forEach { it.label.patch.recycle() }
        // The screen may have been cleared meanwhile (the game left): never show a freed patch.
        ready = ready.filter { !it.label.patch.isRecycled }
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
        /** Painted from this frame (not kept from the last one). */
        val fresh: Boolean = true,
        /** Kept through a missed reading while the game's text under it is unchanged. */
        val keep: Boolean = false,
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
        val text = TextStyler.render(r.text)
        // Same text in (almost) the same place as last frame: keep its exact box and size,
        // so OCR jitter never makes labels twitch.
        val previous = lastPlans[r.text]?.takeIf { (src, _) -> near(src, r.source.bounds, r.source.lineHeight) }
        val plan = previous?.second ?: LabelLayout.plan(r.source, text, frame.screen, if (r.note || !r.storyLine) null else dialogueLh, r.storyLine, r.note)
        newPlans[r.text] = r.source.bounds to plan
        val textBox = toBitmap(r.source.bounds, frame)
        val palette = FrameTools.palette(frame.bitmap, FrameTools.clampRect(textBox, frame.bitmap.width, frame.bitmap.height))
        return PaintedLabel(
            plan = plan,
            patch = FrameTools.inpaint(frame.bitmap, toBitmap(plan.bounds, frame)),
            text = text,
            color = palette.text,
        )
    }

    /**
     * The label already on screen for this same text in the same place, when the game's text
     * under it has not changed: kept as it is (no new patch, size or colour), so it never twitches.
     */
    private fun reusable(r: Replacement, frame: Frame): PaintedLabel? {
        val old = shown.firstOrNull { it.text == r.text && near(it.source, r.source.bounds, r.source.lineHeight) } ?: return null
        if (old.label.patch.isRecycled) return null
        return old.label.takeIf { FrameTools.signatureDiff(old.keepSig, signature(r.source.bounds, frame)) <= 10 }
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
            lastCaptureAt = SystemClock.elapsedRealtime()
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
            val (small, _) = if (isLite(this@SeamlessTranslationService)) FrameTools.downscale(full, LITE_MAX_SIDE) else FrameTools.downscale(full)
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
        /** Last OCR and last whole round, in ms (to compare phones). */
        @Volatile var ocrMs = 0L
        @Volatile var captureMs = 0L
        @Volatile var translateMs = 0L
        @Volatile var paintMs = 0L
        @Volatile var roundMs = 0L
        @Volatile var lite = false

        fun summary(): String = buildString {
            append("frames=").append(frames).append(" fail=").append(captureFailures)
            append(" window=").append(window).append(" fg=").append(foreground)
            append("\nocr=").append(ocrMs).append("ms round=").append(roundMs).append("ms lite=").append(lite)
            append("\ncapture=").append(captureMs).append("ms find=").append(translateMs).append("ms paint=").append(paintMs).append("ms")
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
        /** The system allows a screenshot about every 333 ms. */
        private const val SHOT_GAP_MS = 360L
        private const val MIN_PAUSE_MS = 20L
        private const val PACK_CHECK_MS = 15_000L
        /** A repeated reading reuses the last answer for at most this long (pack or scene changes). */
        private const val REUSE_READ_MS = 5_000L
        private const val SLOW_INTERVAL_MS = 1200L
        private const val MOTION_SHARE = 0.18f
        private const val DIALOGUE_TOP = 0.6f
        private const val DIALOGUE_MOTION_SHARE = 0.45f
        private const val MAX_MISSES = 3
        private const val SCENE_CHANGE_DIFF = 28
        private const val PREFS = "seamless"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_LAUNCHER_ONLY = "launcher_only"
        private const val KEY_LITE = "lite"
        // 4 GB phones report a little less than 4 GiB.
        private const val WEAK_MEMORY_BYTES = 4_500_000_000L
        private const val LITE_MAX_SIDE = 1280
        private const val LITE_SHOT_GAP_MS = 700L
        private const val LITE_INTERVAL_MS = 600L
        private const val LITE_SLOW_INTERVAL_MS = 1800L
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

        /**
         * Lite mode for weak phones (e.g. Galaxy A05): smaller frames for OCR, fewer screenshots,
         * no second check frame. On by default when the phone has little memory or few fast cores.
         */
        fun isLite(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LITE, isWeakDevice(context))

        fun setLite(context: Context, value: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LITE, value).apply()
        }

        /** 4 GB of memory or less, or the system calls the phone low-memory. */
        @Volatile private var weak: Boolean? = null

        fun isWeakDevice(context: Context): Boolean = weak ?: measureWeak(context).also { weak = it }

        private fun measureWeak(context: Context): Boolean {
            val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return false
            if (am.isLowRamDevice) return true
            val info = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            return info.totalMem in 1..WEAK_MEMORY_BYTES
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
