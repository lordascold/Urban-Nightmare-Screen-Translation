package com.kimght.limbusscreentranslator.seamless

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Colours sampled from the game around and inside the original text. */
data class Palette(val background: Int, val text: Int)

/** Pixel helpers for captured frames. */
object FrameTools {

    private const val THUMB_W = 160
    private const val THUMB_H = 90
    private const val CELL = 10

    /** Coarse luminance thumbnail used to skip OCR when nothing on screen changed. */
    fun thumbnail(bitmap: Bitmap): IntArray {
        val small = Bitmap.createScaledBitmap(bitmap, THUMB_W, THUMB_H, true)
        val px = IntArray(THUMB_W * THUMB_H)
        small.getPixels(px, 0, THUMB_W, 0, 0, THUMB_W, THUMB_H)
        if (small !== bitmap) small.recycle()
        return IntArray(px.size) { luminance(px[it]) }
    }

    fun sameFrame(a: IntArray?, b: IntArray, tolerance: Int = 3): Boolean = frameDiff(a, b) <= tolerance

    /**
     * Largest mean luminance difference over 10x10 cells of the thumbnail (255 when there is no
     * previous one). A new dialogue line changes only a strip of the screen, which a whole-frame
     * mean would miss.
     */
    fun frameDiff(a: IntArray?, b: IntArray): Int {
        if (a == null || a.size != b.size) return 255
        var worst = 0
        for (cy in 0 until THUMB_H / CELL) for (cx in 0 until THUMB_W / CELL) {
            var d = 0
            for (y in cy * CELL until (cy + 1) * CELL) for (x in cx * CELL until (cx + 1) * CELL) {
                val i = y * THUMB_W + x
                d += abs(a[i] - b[i])
            }
            worst = max(worst, d / (CELL * CELL))
        }
        return worst
    }

    /** Mean luminance of an 8x3 grid over [box]: enough to tell whether the text there moved. */
    fun regionSignature(bitmap: Bitmap, box: Rect): IntArray {
        val out = IntArray(SIG_W * SIG_H)
        if (box.width() <= 0 || box.height() <= 0) return out
        for (gy in 0 until SIG_H) for (gx in 0 until SIG_W) {
            val x0 = box.left + box.width() * gx / SIG_W
            val x1 = max(x0 + 1, box.left + box.width() * (gx + 1) / SIG_W)
            val y0 = box.top + box.height() * gy / SIG_H
            val y1 = max(y0 + 1, box.top + box.height() * (gy + 1) / SIG_H)
            var sum = 0
            var n = 0
            var y = y0
            while (y < y1) {
                var x = x0
                while (x < x1) {
                    sum += luminance(bitmap.getPixel(x.coerceAtMost(bitmap.width - 1), y.coerceAtMost(bitmap.height - 1)))
                    n++
                    x += 2
                }
                y += 2
            }
            out[gy * SIG_W + gx] = if (n == 0) 0 else sum / n
        }
        return out
    }

    /** Largest cell difference between two region signatures. */
    fun signatureDiff(a: IntArray, b: IntArray): Int {
        if (a.size != b.size) return 255
        var worst = 0
        for (i in a.indices) worst = max(worst, abs(a[i] - b[i]))
        return worst
    }

    private const val SIG_W = 8
    private const val SIG_H = 3

    /**
     * Share of 10x10 thumbnail cells whose mean luminance moved noticeably (scrolling, cuts),
     * counting only cell rows from [fromTop] (a fraction of the frame height) down.
     */
    fun changedShare(a: IntArray?, b: IntArray, fromTop: Float = 0f): Float {
        if (a == null || a.size != b.size) return 0f
        var changed = 0
        var total = 0
        val firstRow = (fromTop * (THUMB_H / CELL)).toInt().coerceIn(0, THUMB_H / CELL - 1)
        for (cy in firstRow until THUMB_H / CELL) for (cx in 0 until THUMB_W / CELL) {
            var d = 0
            for (y in cy * CELL until (cy + 1) * CELL) for (x in cx * CELL until (cx + 1) * CELL) {
                val i = y * THUMB_W + x
                d += abs(a[i] - b[i])
            }
            total++
            if (d / (CELL * CELL) > 6) changed++
        }
        return changed.toFloat() / max(1, total)
    }

    /**
     * Background = median colour of a ring just outside [box]; text = mean of the pixels inside
     * that differ most from it. Falls back to white-on-dark when contrast is too low.
     */
    fun palette(bitmap: Bitmap, box: Rect): Palette {
        val pad = max(3, box.height() / 6)
        val outer = Rect(box).apply { inset(-pad, -pad) }
        outer.intersect(0, 0, bitmap.width, bitmap.height)
        val ring = ArrayList<Int>()
        val step = max(1, (outer.width() + outer.height()) / 400)
        for (x in outer.left until outer.right step step) {
            ring += bitmap.getPixel(x, outer.top)
            ring += bitmap.getPixel(x, max(outer.top, outer.bottom - 1))
        }
        for (y in outer.top until outer.bottom step step) {
            ring += bitmap.getPixel(outer.left, y)
            ring += bitmap.getPixel(max(outer.left, outer.right - 1), y)
        }
        if (ring.isEmpty()) return Palette(Color.rgb(20, 18, 16), Color.WHITE)
        val bg = Color.rgb(
            median(ring.map { Color.red(it) }),
            median(ring.map { Color.green(it) }),
            median(ring.map { Color.blue(it) }),
        )

        val inner = Rect(box).apply { intersect(0, 0, bitmap.width, bitmap.height) }
        val samples = ArrayList<Pair<Int, Int>>()
        val s2 = max(1, inner.width() * inner.height() / 6000)
        var i = 0
        for (y in inner.top until inner.bottom) for (x in inner.left until inner.right) {
            if (i++ % s2 != 0) continue
            val p = bitmap.getPixel(x, y)
            samples += p to distance(p, bg)
        }
        var text = if (luminance(bg) < 128) Color.WHITE else Color.BLACK
        if (samples.isNotEmpty()) {
            val top = samples.sortedByDescending { it.second }.take(max(1, samples.size / 12))
            val candidate = Color.rgb(
                top.sumOf { Color.red(it.first) } / top.size,
                top.sumOf { Color.green(it.first) } / top.size,
                top.sumOf { Color.blue(it.first) } / top.size,
            )
            if (abs(luminance(candidate) - luminance(bg)) >= 90) text = candidate
        }
        return Palette(bg, text)
    }

    /**
     * Colour of coloured text (a status name, a timing tag) in [box]: the pixels furthest from
     * the background, with no brightness rule (dark red on black counts). Null when the box
     * holds nothing that stands out.
     */
    fun inkColor(bitmap: Bitmap, box: Rect): Int? {
        val inner = clampRect(box, bitmap.width, bitmap.height)
        if (inner.width() < 2 || inner.height() < 2) return null
        val bg = palette(bitmap, inner).background
        val samples = ArrayList<Pair<Int, Int>>()
        val step = max(1, inner.width() * inner.height() / 4000)
        var i = 0
        for (y in inner.top until inner.bottom) for (x in inner.left until inner.right) {
            if (i++ % step != 0) continue
            val p = bitmap.getPixel(x, y)
            samples += p to distance(p, bg)
        }
        if (samples.isEmpty()) return null
        val top = samples.sortedByDescending { it.second }.take(max(1, samples.size / 10))
        if (top.last().second < 80) return null
        return Color.rgb(
            top.sumOf { Color.red(it.first) } / top.size,
            top.sumOf { Color.green(it.first) } / top.size,
            top.sumOf { Color.blue(it.first) } / top.size,
        )
    }

    /** A copy of [box] when it holds a picture (an icon), not flat background; else null. */
    fun iconAt(bitmap: Bitmap, box: Rect): Bitmap? {
        val r = clampRect(box, bitmap.width, bitmap.height)
        if (r.width() < 4 || r.height() < 4 || r.width() * 2 < box.width()) return null
        val bg = palette(bitmap, r).background
        var busy = 0
        var n = 0
        for (y in r.top until r.bottom step 2) for (x in r.left until r.right step 2) {
            n++
            if (distance(bitmap.getPixel(x, y), bg) > 90) busy++
        }
        if (n == 0 || busy * 100 < n * 15) return null
        return Bitmap.createBitmap(bitmap, r.left, r.top, r.width(), r.height())
    }

    /**
     * Rebuilds the background under [box] by blending, for every pixel, the colours just outside
     * the box to its left/right and above/below. Removes the English text while keeping the
     * panel's gradient, so the translation looks printed on the game's own surface.
     */
    fun inpaint(bitmap: Bitmap, box: Rect): Bitmap {
        val b = clampRect(box, bitmap.width, bitmap.height)
        val w = max(1, b.width())
        val h = max(1, b.height())
        val m = 2
        val lx = (b.left - m).coerceIn(0, bitmap.width - 1)
        val rx = (b.right + m - 1).coerceIn(0, bitmap.width - 1)
        val ty = (b.top - m).coerceIn(0, bitmap.height - 1)
        val by = (b.bottom + m - 1).coerceIn(0, bitmap.height - 1)
        // Edge samples are smoothed with a running median: a single letter of a neighbouring line
        // on the edge would otherwise be stretched into a streak across the patch.
        val left = smooth(IntArray(h) { bitmap.getPixel(lx, (b.top + it).coerceIn(0, bitmap.height - 1)) })
        val right = smooth(IntArray(h) { bitmap.getPixel(rx, (b.top + it).coerceIn(0, bitmap.height - 1)) })
        val top = smooth(IntArray(w) { bitmap.getPixel((b.left + it).coerceIn(0, bitmap.width - 1), ty) })
        val bottom = smooth(IntArray(w) { bitmap.getPixel((b.left + it).coerceIn(0, bitmap.width - 1), by) })
        val out = IntArray(w * h)
        // An even background (dark panels, notebook pages): one flat colour looks cleanest.
        val ring = (left.asList() + right.asList() + top.asList() + bottom.asList())
        val mid = ring.sortedBy { luminance(it) }[ring.size / 2]
        if (ring.count { distance(it, mid) <= 28 } >= ring.size * 0.85) {
            out.fill(mid)
            return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
        }
        for (y in 0 until h) {
            val fy = if (h == 1) 0.5f else y / (h - 1f)
            for (x in 0 until w) {
                val fx = if (w == 1) 0.5f else x / (w - 1f)
                val hz = lerp(left[y], right[y], fx)
                val vt = lerp(top[x], bottom[x], fy)
                out[y * w + x] = lerp(hz, vt, 0.5f)
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun smooth(edge: IntArray, radius: Int = 6): IntArray {
        if (edge.size <= 2) return edge
        val lum = IntArray(edge.size) { luminance(edge[it]) }
        return IntArray(edge.size) { i ->
            val from = max(0, i - radius)
            val to = minOf(edge.size - 1, i + radius)
            // The pixel of median brightness in the window.
            (from..to).sortedBy { lum[it] }[(to - from) / 2].let { edge[it] }
        }
    }

    private fun lerp(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
    )

    fun luminance(c: Int): Int = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000

    private fun distance(a: Int, b: Int): Int =
        abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))

    private fun median(values: List<Int>): Int = values.sorted()[values.size / 2]

    /** Long side capped so OCR stays fast; returns the bitmap and its scale vs. the source. */
    fun downscale(src: Bitmap, maxSide: Int = 1600): Pair<Bitmap, Float> {
        val longest = max(src.width, src.height)
        if (longest <= maxSide) return src to 1f
        val scale = maxSide.toFloat() / longest
        val out = Bitmap.createScaledBitmap(
            src, (src.width * scale).toInt(), (src.height * scale).toInt(), true,
        )
        return out to scale
    }

    fun clampRect(r: Rect, w: Int, h: Int): Rect = Rect(
        min(max(r.left, 0), w), min(max(r.top, 0), h), min(max(r.right, 0), w), min(max(r.bottom, 0), h),
    )
}
