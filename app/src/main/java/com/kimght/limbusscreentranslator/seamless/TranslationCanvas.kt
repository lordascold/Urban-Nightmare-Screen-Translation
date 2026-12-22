package com.kimght.limbusscreentranslator.seamless

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.StaticLayout
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/** A translated label ready to draw: the cleaned-up background patch plus the new text. */
class PaintedLabel(
    val plan: LabelPlan,
    val patch: Bitmap,
    val text: CharSequence,
    val color: Int,
) {
    val bounds: Rect get() = plan.bounds
}

/**
 * Full-screen, non-touchable view that repaints each English label's area with its own
 * background (text removed) and writes the translation in the game's text colour, at the size
 * [LabelLayout] chose.
 */
class TranslationCanvas(context: Context) : View(context) {
    private var labels: List<PaintedLabel> = emptyList()
    private val patchPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val layouts = HashMap<PaintedLabel, StaticLayout>()
    private val screenOrigin = IntArray(2)

    fun show(newLabels: List<PaintedLabel>) {
        // The same labels again: nothing to redraw.
        if (newLabels.size == labels.size && newLabels.indices.all { newLabels[it] === labels[it] }) return
        labels.forEach { old -> if (newLabels.none { it.patch === old.patch }) old.patch.recycle() }
        labels = newLabels
        // Labels kept from the last frame keep their laid-out text.
        layouts.keys.retainAll { k -> newLabels.any { it === k } }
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
            val p = l.plan
            val padX = max(1, p.padX)
            val layout = layouts.getOrPut(l) {
                LabelLayout.layout(l.text, p.textSize, l.bounds.width() - 2 * padX + (if (p.dialogue) 0 else 4), p.dialogue, p.centered).also {
                    it.paint.color = l.color
                    it.paint.setShadowLayer(1.5f, 0f, 1f, 0x99000000.toInt())
                }
            }
            val dy = if (p.dialogue) (p.textSize * 0.15f) else max(0f, (l.bounds.height() - layout.height) / 2f)
            canvas.save()
            canvas.clipRect(l.bounds)
            canvas.translate(l.bounds.left + padX.toFloat(), l.bounds.top + dy)
            layout.draw(canvas)
            canvas.restore()
        }
        canvas.restore()
    }
}
