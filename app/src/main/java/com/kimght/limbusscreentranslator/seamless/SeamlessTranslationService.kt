package com.kimght.limbusscreentranslator.seamless

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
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
        foregroundPackage = pkg
        diag.foreground = pkg.substringAfterLast('.')
        if (pkg != GAME_PACKAGE) {
            canvas?.clear()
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
            if (!isEnabled(this)) {
                canvas?.clear()
                delay(1000)
                continue
            }
            val frame = runCatching { capture() }.onFailure { diag.error = it.toString() }.getOrNull()
            if (frame == null) {
                if (foregroundPackage == GAME_PACKAGE) diag.captureFailures++
                canvas?.clear()
                lastThumb = null
                delay(800)
                continue
            }
            runCatching { process(frame) }.onFailure { Log.w(TAG, "frame", it) }
            frame.bitmap.recycle()
            // Android 11-13 must hide the layer to look under it: do that rarely while it is up.
            delay(if (!passive && canvas?.hasLabels == true) SLOW_INTERVAL_MS else INTERVAL_MS)
        }
    }

    private class Frame(val bitmap: Bitmap, val scale: Float, val offsetX: Int, val offsetY: Int, val screen: Rect)

    private suspend fun process(frame: Frame) {
        diag.frames++
        val thumb = withContext(Dispatchers.Default) { FrameTools.thumbnail(frame.bitmap) }
        val diff = FrameTools.frameDiff(lastThumb, thumb)
        if (diff <= 3) return
        lastThumb = thumb
        // A different screen: drop stale labels at once rather than after recognition.
        if (passive && diff >= SCENE_CHANGE_DIFF) canvas?.clear()

        val text = recognize(frame.bitmap) ?: return
        val blocks = text.textBlocks.mapNotNull { b ->
            val box = b.boundingBox ?: return@mapNotNull null
            val lines = b.lines.mapNotNull { l ->
                val lb = l.boundingBox ?: return@mapNotNull null
                OcrText(l.text, toScreen(lb, frame), (lb.height() / frame.scale).roundToInt(), 1)
            }
            val heights = lines.map { it.lineHeight }.sorted()
            val lh = if (heights.isEmpty()) (box.height() / frame.scale).roundToInt() else heights[heights.size / 2]
            OcrBlock(OcrText(b.text.replace('\n', ' '), toScreen(box, frame), lh, lines.size.coerceAtLeast(1)), lines)
        }
        val replacements = withContext(Dispatchers.Default) { translator.translate(blocks) }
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

        val labels = withContext(Dispatchers.Default) {
            replacements.map { r -> paint(r, frame) }
        }
        canvas?.show(labels)
    }

    private fun paint(r: Replacement, frame: Frame): PaintedLabel {
        val dialogue = r.source.lineCount >= 2 || r.source.text.length > 60
        val pad = (r.source.lineHeight * 0.22f).roundToInt().coerceAtLeast(2)
        val screenBox = Rect(r.source.bounds).apply {
            inset(-pad, -pad / 2)
            if (dialogue) bottom += (height() * 0.18f).roundToInt()
            intersect(frame.screen)
        }
        val inBitmap = Rect(
            ((screenBox.left - frame.offsetX) * frame.scale).roundToInt(),
            ((screenBox.top - frame.offsetY) * frame.scale).roundToInt(),
            ((screenBox.right - frame.offsetX) * frame.scale).roundToInt(),
            ((screenBox.bottom - frame.offsetY) * frame.scale).roundToInt(),
        )
        val textBox = Rect(
            ((r.source.bounds.left - frame.offsetX) * frame.scale).roundToInt(),
            ((r.source.bounds.top - frame.offsetY) * frame.scale).roundToInt(),
            ((r.source.bounds.right - frame.offsetX) * frame.scale).roundToInt(),
            ((r.source.bounds.bottom - frame.offsetY) * frame.scale).roundToInt(),
        )
        val palette = FrameTools.palette(frame.bitmap, FrameTools.clampRect(textBox, frame.bitmap.width, frame.bitmap.height))
        val centered = !dialogue && r.source.bounds.width() < frame.screen.width() / 4
        return PaintedLabel(
            bounds = screenBox,
            patch = FrameTools.inpaint(frame.bitmap, inBitmap),
            text = TextStyler.render(r.text),
            color = palette.text,
            lineHeight = r.source.lineHeight,
            dialogue = dialogue,
            centered = centered,
        )
    }

    private fun toScreen(r: Rect, f: Frame) = Rect(
        (r.left / f.scale).roundToInt() + f.offsetX,
        (r.top / f.scale).roundToInt() + f.offsetY,
        (r.right / f.scale).roundToInt() + f.offsetX,
        (r.bottom / f.scale).roundToInt() + f.offsetY,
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
            diag.window = "${bounds.width()}x${bounds.height()}"
            val id = window.id
            val bmp = suspendCancellableCoroutine<Bitmap?> { cont ->
                takeScreenshotOfWindow(id, mainExecutor, screenshotCallback { cont.resume(it) })
            } ?: return null
            return frameOf(bmp, bounds.left, bounds.top, screen)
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
        return frameOf(bmp, 0, 0, screen)
    }

    private suspend fun frameOf(full: Bitmap, ox: Int, oy: Int, screen: Rect): Frame =
        withContext(Dispatchers.Default) {
            val (small, scale) = FrameTools.downscale(full)
            if (small !== full) full.recycle()
            Frame(small, scale, ox, oy, screen)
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
        private const val SCENE_CHANGE_DIFF = 28
        private const val PREFS = "seamless"
        private const val KEY_ENABLED = "enabled"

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
    }
}
