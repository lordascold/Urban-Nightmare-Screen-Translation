package com.kimght.limbusscreentranslator.seamless

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Pixel helpers for captured frames. */
object FrameTools {

    private const val THUMB_W = 48
    private const val THUMB_H = 27

    /** Coarse luminance thumbnail used to skip OCR when nothing on screen changed. */
    fun thumbnail(bitmap: Bitmap): IntArray {
        val small = Bitmap.createScaledBitmap(bitmap, THUMB_W, THUMB_H, true)
        val px = IntArray(THUMB_W * THUMB_H)
        small.getPixels(px, 0, THUMB_W, 0, 0, THUMB_W, THUMB_H)
        if (small !== bitmap) small.recycle()
        return IntArray(px.size) { luminance(px[it]) }
    }

    fun sameFrame(a: IntArray?, b: IntArray, tolerance: Int = 3): Boolean {
        if (a == null || a.size != b.size) return false
        var diff = 0L
        for (i in a.indices) diff += abs(a[i] - b[i])
        return diff / a.size <= tolerance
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
