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
            val cx0 = x0.coerceIn(0, bitmap.width - 1)
            val cw = (x1.coerceAtMost(bitmap.width) - cx0).coerceAtLeast(1)
            val row = IntArray(cw)
            var y = y0
            // One read per row (a call per pixel is slow on weak phones).
            while (y < y1) {
                bitmap.getPixels(row, 0, cw, cx0, y.coerceIn(0, bitmap.height - 1), cw, 1)
                var i = 0
                while (i < cw) {
                    sum += luminance(row[i])
                    n++
                    i += 2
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
        if (outer.width() > 0 && outer.height() > 0) {
            val top = rowOf(bitmap, outer.left, outer.top, outer.width())
            val bottom = rowOf(bitmap, outer.left, max(outer.top, outer.bottom - 1), outer.width())
            for (i in top.indices step step) { ring += top[i]; ring += bottom[i] }
            val left = columnOf(bitmap, outer.left, outer.top, outer.height())
            val right = columnOf(bitmap, max(outer.left, outer.right - 1), outer.top, outer.height())
            for (i in left.indices step step) { ring += left[i]; ring += right[i] }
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
        if (inner.width() > 0) {
            val row = IntArray(inner.width())
            for (y in inner.top until inner.bottom) {
                bitmap.getPixels(row, 0, inner.width(), inner.left, y, inner.width(), 1)
                for (p in row) {
                    if (i++ % s2 != 0) continue
                    samples += p to distance(p, bg)
                }
            }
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
        val left = smooth(columnOf(bitmap, lx, b.top, h))
        val right = smooth(columnOf(bitmap, rx, b.top, h))
        val top = smooth(rowOf(bitmap, b.left, ty, w))
        val bottom = smooth(rowOf(bitmap, b.left, by, w))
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

    /** [n] pixels of row [y] from [x] (clamped to the bitmap), in one read. */
    private fun rowOf(bitmap: Bitmap, x: Int, y: Int, n: Int): IntArray {
        val out = IntArray(n)
        val cy = y.coerceIn(0, bitmap.height - 1)
        val from = x.coerceIn(0, bitmap.width - 1)
        val count = minOf(n, bitmap.width - from)
        if (count > 0) bitmap.getPixels(out, 0, count, from, cy, count, 1)
        for (i in count until n) out[i] = if (count > 0) out[count - 1] else 0
        return out
    }

    /** [n] pixels of column [x] from [y] (clamped to the bitmap), in one read. */
    private fun columnOf(bitmap: Bitmap, x: Int, y: Int, n: Int): IntArray {
        val out = IntArray(n)
        val cx = x.coerceIn(0, bitmap.width - 1)
        val from = y.coerceIn(0, bitmap.height - 1)
        val count = minOf(n, bitmap.height - from)
        if (count > 0) bitmap.getPixels(out, 0, 1, cx, from, 1, count)
        for (i in count until n) out[i] = if (count > 0) out[count - 1] else 0
        return out
    }

    private fun smooth(edge: IntArray, radius: Int = 6): IntArray {
        if (edge.size <= 2) return edge
        val lum = IntArray(edge.size) { luminance(edge[it]) }
        val idx = IntArray(2 * radius + 1)
        return IntArray(edge.size) { i ->
            val from = max(0, i - radius)
            val to = minOf(edge.size - 1, i + radius)
            // The pixel of median brightness in the window (insertion sort, no allocation).
            var n = 0
            for (k in from..to) {
                var j = n++
                while (j > 0 && lum[idx[j - 1]] > lum[k]) { idx[j] = idx[j - 1]; j-- }
                idx[j] = k
            }
            edge[idx[(n - 1) / 2]]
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
