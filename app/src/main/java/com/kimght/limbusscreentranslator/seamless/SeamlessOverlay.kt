package com.kimght.limbusscreentranslator.seamless

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.kimght.limbusscreentranslator.domain.markup.DialogueMarkup
import kotlin.math.max
import kotlin.math.roundToInt

/** Colours sampled from the game around and inside the original text. */
data class Palette(val background: Int, val text: Int)

/**
 * Two accessibility-overlay windows that sit exactly on top of the game's dialogue text and name
 * plate, painted in the game's own colours so the translation reads as part of the game.
 */
class SeamlessOverlay(
    private val context: Context,
    private val onTap: ((x: Float, y: Float) -> Unit)?,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val body = createLabel(bodyStyle = true)
    private val name = createLabel(bodyStyle = false)
    private var bodyAdded = false
    private var nameAdded = false
    private val bodyParams = params()
    private val nameParams = params()

    val isShowing: Boolean get() = bodyAdded && body.visibility == View.VISIBLE

    fun show(resolved: Resolved, palette: Palette, screen: Rect) {
        val density = context.resources.displayMetrics.density
        val pad = (resolved.lineHeight * 0.35f).roundToInt().coerceAtLeast((4 * density).roundToInt())
        val box = Rect(resolved.textBounds).apply {
            inset(-pad, -pad)
            // Russian runs ~15-25% longer than English: give it a little more room downward.
            bottom += (height() * 0.25f).roundToInt()
            intersect(screen)
        }
        style(body, palette, resolved.lineHeight)
        body.text = render(resolved.text)
        place(body, bodyParams, box, bodyAdded)
        bodyAdded = true

        val plate = resolved.nameBounds
        val speaker = resolved.speaker
        if (plate != null && !speaker.isNullOrBlank()) {
            val nameBox = Rect(plate).apply {
                inset(-pad / 2, -pad / 3)
                right = max(right, left + (speaker.length * resolved.lineHeight * 0.62f).roundToInt())
                intersect(screen)
            }
            style(name, palette, (plate.height() * 0.9f).roundToInt())
            name.text = speaker
            place(name, nameParams, nameBox, nameAdded)
            nameAdded = true
        } else {
            hideView(name, nameAdded)
        }
    }

    fun hide() {
        hideView(body, bodyAdded)
        hideView(name, nameAdded)
    }

    fun destroy() {
        if (bodyAdded) runCatching { wm.removeView(body) }
        if (nameAdded) runCatching { wm.removeView(name) }
        bodyAdded = false
        nameAdded = false
    }

    private fun hideView(view: View, added: Boolean) {
        if (added) view.visibility = View.GONE
    }

    private fun place(view: TextView, p: WindowManager.LayoutParams, box: Rect, added: Boolean) {
        p.x = box.left
        p.y = box.top
        p.width = box.width()
        p.height = box.height()
        view.visibility = View.VISIBLE
        if (added) runCatching { wm.updateViewLayout(view, p) } else wm.addView(view, p)
    }

    private fun style(view: TextView, palette: Palette, lineHeightPx: Int) {
        (view.background as GradientDrawable).setColor(palette.background)
        view.setTextColor(palette.text)
        val maxPx = max(10, (lineHeightPx * 0.82f).roundToInt())
        val minPx = max(6, (maxPx * 0.45f).roundToInt())
        view.setAutoSizeTextTypeUniformWithConfiguration(minPx, maxPx, 1, TypedValue.COMPLEX_UNIT_PX)
    }

    private fun createLabel(bodyStyle: Boolean): TextView = TextView(context).apply {
        background = GradientDrawable().apply { cornerRadius = 4 * context.resources.displayMetrics.density }
        gravity = if (bodyStyle) Gravity.START or Gravity.TOP else Gravity.START or Gravity.CENTER_VERTICAL
        typeface = if (bodyStyle) Typeface.SERIF else Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val padPx = (3 * context.resources.displayMetrics.density).roundToInt()
        setPadding(padPx * 2, padPx, padPx * 2, padPx)
        includeFontPadding = false
        setLineSpacing(0f, 1.05f)
        setShadowLayer(2f, 0f, 1f, Color.argb(160, 0, 0, 0))
        visibility = View.GONE
        if (onTap != null) {
            setOnTouchListener { _, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_UP) onTap.invoke(event.rawX, event.rawY)
                true
            }
        }
    }

    private fun params() = WindowManager.LayoutParams(
        0, 0,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (onTap == null) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        title = "LimbusSeamlessTranslation"
    }

    companion object {
        /** Game rich text (<color>, <b>, <i>) rendered as Android spans. */
        fun render(raw: String): CharSequence {
            val out = SpannableStringBuilder()
            for (seg in DialogueMarkup.parse(raw)) {
                val start = out.length
                out.append(seg.text)
                val end = out.length
                if (start == end) continue
                val style = when {
                    seg.bold && seg.italic -> Typeface.BOLD_ITALIC
                    seg.bold -> Typeface.BOLD
                    seg.italic -> Typeface.ITALIC
                    else -> null
                }
                style?.let { out.setSpan(StyleSpan(it), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                seg.color?.let {
                    out.setSpan(ForegroundColorSpan(it.toInt()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            return out
        }
    }
}
