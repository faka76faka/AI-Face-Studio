package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Feathered local clone/heal brush for small skin imperfections. */
internal fun healAt(source: Bitmap, x: Float, y: Float, radius: Float): Bitmap {
    val w = source.width
    val h = source.height
    val r = radius.coerceIn(3f, 90f)
    val cx = x.toInt().coerceIn(0, w - 1)
    val cy = y.toInt().coerceIn(0, h - 1)
    val offset = (r * 1.8f).toInt().coerceAtLeast(4)
    val sx = if (cx + offset + r < w) cx + offset else (cx - offset).coerceAtLeast(0)
    val sy = cy.coerceIn(0, h - 1)
    val out = source.copy(Bitmap.Config.ARGB_8888, true)
    val srcPixels = IntArray(w * h)
    val dstPixels = IntArray(w * h)
    source.getPixels(srcPixels, 0, w, 0, 0, w, h)
    source.getPixels(dstPixels, 0, w, 0, 0, w, h)
    val left = max(0, cx - r.toInt())
    val right = min(w - 1, cx + r.toInt())
    val top = max(0, cy - r.toInt())
    val bottom = min(h - 1, cy + r.toInt())
    for (py in top..bottom) for (px in left..right) {
        val dx = px - cx
        val dy = py - cy
        val d = sqrt((dx * dx + dy * dy).toFloat())
        if (d >= r) continue
        val feather = ((r - d) / (r * 0.28f)).coerceIn(0f, 1f)
        val blend = feather * feather * (3f - 2f * feather)
        val tx = (sx + dx).coerceIn(0, w - 1)
        val ty = (sy + dy).coerceIn(0, h - 1)
        val target = srcPixels[py * w + px]
        val sample = srcPixels[ty * w + tx]
        val tr = Color.red(target); val tg = Color.green(target); val tb = Color.blue(target)
        val sr = Color.red(sample); val sg = Color.green(sample); val sb = Color.blue(sample)
        dstPixels[py * w + px] = Color.argb(
            255,
            (tr + (sr - tr) * blend).toInt().coerceIn(0, 255),
            (tg + (sg - tg) * blend).toInt().coerceIn(0, 255),
            (tb + (sb - tb) * blend).toInt().coerceIn(0, 255)
        )
    }
    out.setPixels(dstPixels, 0, w, 0, 0, w, h)
    return out
}

/** Local liquify warp. Drag inward to gently pull a contour toward the finger. */
internal fun liquifyAt(source: Bitmap, start: Offset, drag: Offset, radius: Float, strength: Float): Bitmap {
    val w = source.width
    val h = source.height
    val r = radius.coerceIn(8f, 240f)
    val amount = strength.coerceIn(0.05f, 1f)
    val cx = start.x.coerceIn(0f, (w - 1).toFloat())
    val cy = start.y.coerceIn(0f, (h - 1).toFloat())
    val left = max(0, (cx - r).toInt())
    val right = min(w - 1, (cx + r).toInt())
    val top = max(0, (cy - r).toInt())
    val bottom = min(h - 1, (cy + r).toInt())
    val input = IntArray(w * h)
    source.getPixels(input, 0, w, 0, 0, w, h)
    val output = input.copyOf()
    for (py in top..bottom) for (px in left..right) {
        val dx = px - cx
        val dy = py - cy
        val dist = sqrt(dx * dx + dy * dy)
        if (dist >= r) continue
        val weight = (1f - dist / r)
        val influence = weight * weight * amount
        val sampleX = (px - drag.x * influence).coerceIn(0f, (w - 1).toFloat())
        val sampleY = (py - drag.y * influence).coerceIn(0f, (h - 1).toFloat())
        val x0 = sampleX.toInt(); val y0 = sampleY.toInt()
        val x1 = min(w - 1, x0 + 1); val y1 = min(h - 1, y0 + 1)
        val fx = sampleX - x0; val fy = sampleY - y0
        val c00 = input[y0 * w + x0]; val c10 = input[y0 * w + x1]
        val c01 = input[y1 * w + x0]; val c11 = input[y1 * w + x1]
        fun channel(extract: (Int) -> Int): Int {
            val a = extract(c00) * (1f - fx) + extract(c10) * fx
            val b = extract(c01) * (1f - fx) + extract(c11) * fx
            return (a * (1f - fy) + b * fy).toInt().coerceIn(0, 255)
        }
        output[py * w + px] = Color.argb(255, channel(Color::red), channel(Color::green), channel(Color::blue))
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.setPixels(output, 0, w, 0, 0, w, h) }
}

internal fun healStroke(source: Bitmap, points: List<Offset>, radius: Float): Bitmap {
    if (points.isEmpty()) return source
    var result = source
    val spacing = (radius * 0.35f).coerceAtLeast(2f)
    for (i in points.indices) {
        val p = points[i]
        val previous = points.getOrNull(i - 1)
        val distance = if (previous == null) 0f else kotlin.math.hypot(p.x - previous.x, p.y - previous.y)
        val steps = max(1, (distance / spacing).toInt())
        for (step in 0..steps) {
            if (i > 0 && step == 0) continue
            val t = step.toFloat() / steps
            val x = if (previous == null) p.x else previous.x + (p.x - previous.x) * t
            val y = if (previous == null) p.y else previous.y + (p.y - previous.y) * t
            result = healAt(result, x, y, radius)
        }
    }
    return result
}
