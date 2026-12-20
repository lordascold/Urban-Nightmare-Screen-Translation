package com.kimght.limbusscreentranslator.seamless

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import kotlin.math.max

/** A translated label ready to draw: the cleaned-up background patch plus the new text. */
class PaintedLabel(
    val bounds: Rect,
    val patch: Bitmap,
    val text: CharSequence,
    val color: Int,
    val lineHeight: Int,
    val dialogue: Boolean,
    val centered: Boolean,
)

/**
 * Full-screen, non-touchable view that repaints each English label's area with its own
 * background (text removed) and writes the translation in the game's text colour.
 */
class TranslationCanvas(context: Context) : View(context) {
    private var labels: List<PaintedLabel> = emptyList()
    private val patchPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val layouts = HashMap<PaintedLabel, StaticLayout>()
    private val uiFace = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    private val storyFace = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
    private var screenOrigin = IntArray(2)

    fun show(newLabels: List<PaintedLabel>) {
        labels.forEach { old -> if (newLabels.none { it.patch === old.patch }) old.patch.recycle() }
        labels = newLabels
        layouts.clear()
        invalidate()
    }

    fun clear() = show(emptyList())

    val hasLabels: Boolean get() = labels.isNotEmpty()

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(screenOrigin)
        canvas.save()
        canvas.translate(-screenOrigin[0].toFloat(), -screenOrigin[1].toFloat())
        for (l in labels) {
            if (l.patch.isRecycled) continue
            canvas.drawBitmap(l.patch, null, RectF(l.bounds), patchPaint)
            val layout = layouts.getOrPut(l) { fit(l) }
            val pad = padding(l)
            val dy = if (l.dialogue) pad.toFloat() else max(0f, (l.bounds.height() - layout.height) / 2f)
            canvas.save()
            canvas.translate(l.bounds.left + pad.toFloat(), l.bounds.top + dy)
            layout.draw(canvas)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun padding(l: PaintedLabel) = max(1, l.lineHeight / 8)

    /** Largest text size (starting from the original's) at which the translation fits the box. */
    private fun fit(l: PaintedLabel): StaticLayout {
        val pad = padding(l)
        val w = max(1, l.bounds.width() - 2 * pad)
        val h = max(1, l.bounds.height() - (if (l.dialogue) 2 * pad else 0))
        val paint = TextPaint(textPaint).apply {
            color = l.color
            typeface = if (l.dialogue) storyFace else uiFace
            setShadowLayer(1.5f, 0f, 1f, 0x99000000.toInt())
        }
        var size = l.lineHeight * 0.86f
        val min = l.lineHeight * 0.42f
        var layout: StaticLayout
        do {
            paint.textSize = size
            layout = StaticLayout.Builder.obtain(l.text, 0, l.text.length, paint, w)
                .setAlignment(if (l.centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(0f, 1.0f)
                .build()
            val widest = (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: 0f
            val fits = layout.height <= h && widest <= w + 0.5f && (l.dialogue || layout.lineCount <= max(1, h / max(1, (size * 1.1f).toInt())))
            if (fits) break
            size *= 0.92f
        } while (size > min)
        return layout
    }
}
