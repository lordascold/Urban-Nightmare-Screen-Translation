package com.kimght.limbusscreentranslator.seamless

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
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

/**
 * Built-in translation mode. Reads the game's dialogue off the screen (on-device OCR), finds the
 * line in the English script, and paints the active pack's Russian line over the original text
 * box. The game's files and process are never touched.
 *
 * Android 14+: the game's window is captured on its own, so our overlay never hides the English
 * text from the recogniser and taps fall straight through to the game.
 * Android 11-13: only the whole screen can be captured, so the overlay takes the tap, steps aside,
 * replays the tap to the game and reappears with the next line.
 */
@AndroidEntryPoint
class SeamlessTranslationService : AccessibilityService() {

    @Inject
    lateinit var engine: SeamlessEngine

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainExecutor = Executor { Handler(Looper.getMainLooper()).post(it) }
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val passive = Build.VERSION.SDK_INT >= 34
    private var overlay: SeamlessOverlay? = null

    @Volatile
    private var foregroundPackage: String? = null
    private var lastThumb: IntArray? = null
    private var lastNorm: String? = null
    private var misses = 0

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        overlay = SeamlessOverlay(this, if (passive) null else ::onOverlayTap)
        scope.launch {
            runCatching { engine.prepare() }.onFailure { Log.e(TAG, "reference index", it) }
            loop()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg.startsWith("com.android.systemui")) return
        foregroundPackage = pkg
        if (pkg != GAME_PACKAGE) {
            overlay?.hide()
            lastThumb = null
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        running = false
        scope.cancel()
        overlay?.destroy()
        overlay = null
        runCatching { recognizer.close() }
        super.onDestroy()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun loop() {
        while (scope.isActive) {
            if (!isEnabled(this)) {
                overlay?.hide()
                delay(1000)
                continue
            }
            // Android 11-13: while the translation is up, the game is waiting for the player's tap.
            if (!passive && overlay?.isShowing == true) {
                delay(250)
                continue
            }
            val frame = runCatching { capture() }.getOrNull()
            if (frame == null) {
                overlay?.hide()
                lastThumb = null
                delay(800)
                continue
            }
            runCatching { process(frame) }.onFailure { Log.w(TAG, "frame", it) }
            frame.bitmap.recycle()
            delay(INTERVAL_MS)
        }
    }

    private class Frame(val bitmap: Bitmap, val scale: Float, val offsetX: Int, val offsetY: Int, val screen: Rect)

    private suspend fun process(frame: Frame) {
        val thumb = withContext(Dispatchers.Default) { FrameTools.thumbnail(frame.bitmap) }
        if (FrameTools.sameFrame(lastThumb, thumb)) return
        lastThumb = thumb

        val text = recognize(frame.bitmap) ?: return
        val blocks = text.textBlocks.mapNotNull { b ->
            val box = b.boundingBox ?: return@mapNotNull null
            val heights = b.lines.mapNotNull { it.boundingBox?.height() }.sorted()
            val lh = if (heights.isEmpty()) box.height() else heights[heights.size / 2]
            OcrBlock(b.text.replace('\n', ' '), toScreen(box, frame), (lh / frame.scale).roundToInt())
        }
        val resolved = withContext(Dispatchers.Default) { engine.resolve(blocks) }
        if (resolved == null) {
            if (++misses >= 2) overlay?.hide()
            lastNorm = null
            return
        }
        misses = 0

        // Full-screen capture can't see under our overlay: wait for the typewriter to finish.
        val norm = blocks.joinToString(" ") { TextNormalizer.normalize(it.text) }
        if (!passive && resolved.match.partial && norm != lastNorm) {
            lastNorm = norm
            lastThumb = null
            return
        }
        lastNorm = norm

        val inBitmap = Rect(
            ((resolved.textBounds.left - frame.offsetX) * frame.scale).roundToInt(),
            ((resolved.textBounds.top - frame.offsetY) * frame.scale).roundToInt(),
            ((resolved.textBounds.right - frame.offsetX) * frame.scale).roundToInt(),
            ((resolved.textBounds.bottom - frame.offsetY) * frame.scale).roundToInt(),
        )
        val palette = withContext(Dispatchers.Default) {
            FrameTools.palette(frame.bitmap, FrameTools.clampRect(inBitmap, frame.bitmap.width, frame.bitmap.height))
        }
        overlay?.show(resolved, palette, frame.screen)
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
            val id = window.id
            val bmp = suspendCancellableCoroutine<Bitmap?> { cont ->
                takeScreenshotOfWindow(id, mainExecutor, screenshotCallback { cont.resume(it) })
            } ?: return null
            return frameOf(bmp, bounds.left, bounds.top, screen)
        }
        if (foregroundPackage != GAME_PACKAGE) return null
        val bmp = suspendCancellableCoroutine<Bitmap?> { cont ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, screenshotCallback { cont.resume(it) })
        } ?: return null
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

        override fun onFailure(errorCode: Int) = done(null)
    }

    private fun gameWindow(): AccessibilityWindowInfo? {
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        apps.firstOrNull { w -> w.root?.packageName?.toString() == GAME_PACKAGE }?.let { return it }
        if (foregroundPackage == GAME_PACKAGE) return apps.firstOrNull { it.isActive } ?: apps.firstOrNull()
        return null
    }

    private fun screenRect(): Rect {
        val wm = getSystemService(android.view.WindowManager::class.java)
        return Rect(wm.maximumWindowMetrics.bounds)
    }

    /** Android 11-13: hide, replay the player's tap to the game, then look for the next line. */
    private fun onOverlayTap(x: Float, y: Float) {
        overlay?.hide()
        lastThumb = null
        lastNorm = null
        Handler(Looper.getMainLooper()).postDelayed({
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0, 40)
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }, 60)
    }

    companion object {
        const val GAME_PACKAGE = "com.ProjectMoon.LimbusCompany"
        private const val TAG = "SeamlessTranslation"
        private const val INTERVAL_MS = 300L
        private const val PREFS = "seamless"
        private const val KEY_ENABLED = "enabled"

        @Volatile
        var running: Boolean = false
            private set

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
    }
}
