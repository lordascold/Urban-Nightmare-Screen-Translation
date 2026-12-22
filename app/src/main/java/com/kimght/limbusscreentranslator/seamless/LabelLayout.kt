package com.kimght.limbusscreentranslator.seamless

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Where and how big one translation is drawn. */
data class LabelPlan(
    val bounds: Rect,
    val textSize: Float,
    val centered: Boolean,
    val dialogue: Boolean,
    val tier: Int,
    val padX: Int,
)

/**
 * Lays translations out on a fixed type scale so the screen stays orderly: every label snaps to
 * one of a few sizes (relative to the screen), equal-sized English text gets equal-sized Russian
 * text, and a label shrinks by at most a step or two. When Russian is longer, the box grows
 * (dialogue downward, labels sideways) before the text gets smaller.
 */
object LabelLayout {
    /** Text heights as a fraction of the screen's short side. */
    private val TIERS = floatArrayOf(0.024f, 0.029f, 0.035f, 0.042f, 0.050f, 0.060f, 0.072f, 0.088f)
    private const val GLYPH_TO_LINE = 0.80f

    /** Names, titles and list entries: the game draws them bold. */
    val uiFace: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    val storyFace: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private const val DIALOGUE_GLYPH = 1.0f

    fun tierFor(lineHeight: Int, shortSide: Int): Int {
        var best = 0
        for (i in TIERS.indices) {
            if (abs(TIERS[i] * shortSide - lineHeight) < abs(TIERS[best] * shortSide - lineHeight)) best = i
        }
        return best
    }

    fun textSize(tier: Int, shortSide: Int): Float = TIERS[tier.coerceIn(0, TIERS.lastIndex)] * shortSide * GLYPH_TO_LINE

    /** Paragraphs wrap; a narrow multi-line block (a column of short labels) never does. */
    fun isDialogue(source: OcrText): Boolean =
        source.bounds.width() >= source.lineHeight * 8 && (source.lineCount >= 2 || source.text.length > 60)

    /** Short single-line labels (buttons, tabs, titles) are centred; everything else is left-aligned. */
    fun isCentered(source: OcrText): Boolean =
        !isDialogue(source) && source.text.trim().split(Regex("\\s+")).size <= 3

    fun plan(
        source: OcrText,
        text: CharSequence,
        screen: Rect,
        dialogueLineHeight: Int?,
        storyLine: Boolean = false,
        note: Boolean = false,
        info: Boolean = false,
    ): LabelPlan {
        if (info) return infoPlan(source, text, screen, storyLine)
        val short = min(screen.width(), screen.height())
        // Names, titles and captions stay one line even when OCR read them as two rows.
        val dialogue = storyLine || (dialogueLineHeight != null && isDialogue(source))
        // Narration in the middle of the screen stays centred, like the game draws it.
        val narration = storyLine && !note && source.bounds.left > screen.left + screen.width() * 0.3f &&
            abs(source.bounds.centerX() - screen.centerX()) < screen.width() * 0.08f
        // Note-topic titles in the left list are left-aligned and keep the game's size.
        val noteTitle = note && !dialogue
        val centered = if (dialogue) narration else if (noteTitle) false else isCentered(source)
        val baseTier = tierFor(dialogueLineHeight?.takeIf { dialogue } ?: source.lineHeight, short)
        val padX = (TIERS[baseTier] * short * 0.25f).roundToInt()
        val padY = (TIERS[baseTier] * short * 0.12f).roundToInt()
        val box = Rect(source.bounds).apply { inset(-padX, -padY) }

        if (dialogue) {
            // Dialogue keeps the game's own size (median line height of the dialogue on screen).
            val lh = dialogueLineHeight ?: source.lineHeight
            // A whole page (Dante's Notes) keeps to its area and steps the size down instead.
            val page = note || source.lineCount >= 4
            // One short line (an RPG speech bubble, a short reply): the Russian is usually longer,
            // so widen the box to keep it on one line rather than stacking narrow rows.
            var centered = centered
            if (!page && source.lineCount == 1) {
                val need = ceil(paint(lh * DIALOGUE_GLYPH, true).measureText(text, 0, text.length)).toInt() + 2 * padX
                val maxW = max(box.width() * 2, screen.width() / 3)
                if (need > box.width()) {
                    val extra = min(need, maxW) - box.width()
                    // Bubbles over the map (upper half) are centred on their frame.
                    if (box.centerY() < screen.centerY()) {
                        box.inset(-extra / 2, 0); centered = true
                    } else {
                        box.right += extra
                    }
                    if (box.left < screen.left) box.offset(screen.left - box.left, 0)
                    if (box.right > screen.right) box.offset(screen.right - box.right, 0)
                }
            }
            val steps = if (page) floatArrayOf(1f, 0.92f, 0.85f, 0.78f) else floatArrayOf(1f, 0.88f)
            for (drop in steps.indices) {
                val tier = baseTier
                val size = lh * DIALOGUE_GLYPH * steps[drop]
                val h = layout(text, size, box.width() - 2 * padX, true, centered).height + 2 * padY
                // Room for three lines even when the English so far is one (typewriter).
                val maxH = if (note) box.height() else if (page) max((box.height() * 1.3f).roundToInt(), box.height() + lh)
                else max((box.height() * 1.6f).roundToInt(), (lh * 3.6f).roundToInt() + 2 * padY)
                if (h <= maxH || drop == steps.lastIndex) {
                    val b = Rect(box).apply { bottom = top + max(box.height(), min(h, maxH)) }
                    b.intersect(screen)
                    return LabelPlan(b, size, centered, true, tier, padX)
                }
            }
        }

        // Labels: keep one line; first widen the box (up to 1.6x), then step the size down.
        if (noteTitle) {
            val size = textSize(baseTier, short)
            val w = ceil(paint(size, false).measureText(text, 0, text.length)).toInt() + 2 * padX
            val b = Rect(box)
            val maxW = (box.width() * 2.2f).roundToInt()
            if (w > b.width()) b.right = b.left + max(min(w, maxW), (w * 0.85f).roundToInt().coerceAtMost(w))
            b.intersect(screen)
            val avail = b.width() - 2 * padX
            val need = w - 2 * padX
            val fitted = if (need > avail && need > 0) max(size * 0.85f, size * avail / need * 0.98f) else size
            return LabelPlan(b, fitted, false, false, baseTier, padX)
        }

        for (drop in 0..2) {
            val tier = max(0, baseTier - drop)
            val size = textSize(tier, short)
            val w = ceil(paint(size, false).measureText(text, 0, text.length)).toInt() + 2 * padX
            // Speaker plates and place captions at the left edge have room to their right.
            val leftEdge = source.bounds.left < screen.left + screen.width() * 0.2f
            val maxW = (box.width() * if (leftEdge) 2.2f else 1.6f).roundToInt()
            if (w <= box.width() || w <= maxW || drop == 2) {
                val b = Rect(box)
                if (w > box.width()) {
                    val extra = min(w, maxW) - box.width()
                    if (centered) b.inset(-extra / 2, 0) else b.right += extra
                    if (b.left < screen.left) b.offset(screen.left - b.left, 0)
                }
                b.intersect(screen)
                // Never wrap a name or label: scale it to the width it has.
                val avail = b.width() - 2 * padX
                val need = w - 2 * padX
                val fitted = if (need > avail && need > 0) size * avail / need * 0.98f else size
                return LabelPlan(b, fitted, centered, false, tier, padX)
            }
        }
        return LabelPlan(box, textSize(baseTier, short), centered, false, baseTier, padX)
    }

    /**
     * The Identity / E.G.O screens. Text keeps the game's size; Russian that is longer first
     * takes the free room (descriptions: up to the panel's right edge; names and buttons: a
     * little to the side away from icons), then shrinks to fit, so it never covers its
     * neighbours or leaves the screen.
     */
    private fun infoPlan(source: OcrText, text: CharSequence, screen: Rect, description: Boolean): LabelPlan {
        val lh = source.lineHeight.coerceAtLeast(4)
        val padX = (lh * 0.2f).roundToInt()
        val padY = (lh * 0.1f).roundToInt()
        val box = Rect(source.bounds).apply { inset(-padX, -padY) }
        if (description) {
            // Skill, coin and passive text sit in the right-hand panel, free up to the resistance column.
            val panelRight = screen.left + (screen.width() * 0.88f).roundToInt()
            if (box.left > screen.centerX() - screen.width() / 10 && box.right < panelRight) box.right = panelRight
            // Coin lines follow one another closely: never grow into the next one.
            val maxH = max(box.height(), layout("Ag", lh * INFO_GLYPH, max(1, box.width() - 2 * padX), true, false).height + 2 * padY)
            var size = lh * INFO_GLYPH
            for (i in 0 until 12) {
                val h = layout(text, size, box.width() - 2 * padX, true, false).height + 2 * padY
                if (h <= maxH) break
                size *= 0.93f
            }
            val h = layout(text, size, box.width() - 2 * padX, true, false).height + 2 * padY
            val b = Rect(box).apply { bottom = top + max(box.height(), min(h, maxH)) }
            b.intersect(screen)
            return LabelPlan(b, size, false, true, 0, padX)
        }
        val centered = isCentered(source)
        val size = lh * INFO_GLYPH
        val w = ceil(paint(size, false).measureText(text, 0, text.length)).toInt() + 2 * padX
        val b = Rect(box)
        if (w > b.width()) {
            val extra = w - b.width()
            val rightEdge = source.bounds.right > screen.left + screen.width() * 0.85f
            when {
                // Titles end at the screen's edge and have an icon on their left: barely grow.
                rightEdge -> b.left -= min(extra, box.width() / 8)
                centered -> b.inset(-min(extra, box.width() / 2) / 2, 0)
                else -> b.right += min(extra, box.width() / 2)
            }
            b.intersect(screen)
        }
        val avail = (b.width() - 2 * padX).coerceAtLeast(1)
        val need = w - 2 * padX
        val fitted = if (need > avail && need > 0) size * avail / need * 0.98f else size
        return LabelPlan(b, fitted, centered, false, 0, padX)
    }

    private const val INFO_GLYPH = 0.95f

    fun paint(size: Float, dialogue: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = size
        typeface = if (dialogue) storyFace else uiFace
    }

    fun layout(text: CharSequence, size: Float, width: Int, dialogue: Boolean, centered: Boolean): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint(size, dialogue), max(1, width))
            .setAlignment(if (centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.08f)
            .build()
}
