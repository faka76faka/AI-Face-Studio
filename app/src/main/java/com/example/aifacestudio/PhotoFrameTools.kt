package com.example.aifacestudio
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.sqrt
private const val FRAME_PIXEL_LIMIT = 16_000_000L
internal fun applyPhotoFrame(source: Bitmap, borderRatio: Float, paddingRatio: Float, cornerRatio: Float, shadowStrength: Float, borderColor: Int, backgroundColor: Int, checkCancelled: () -> Unit = {}): Bitmap {
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val border = borderRatio.takeIf { it.isFinite() }?.coerceIn(0f, 0.08f) ?: 0f
    val padding = paddingRatio.takeIf { it.isFinite() }?.coerceIn(0f, 0.12f) ?: 0f
    val corner = cornerRatio.takeIf { it.isFinite() }?.coerceIn(0f, 0.20f) ?: 0f
    val shadow = shadowStrength.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (border < 0.0005f && padding < 0.0005f && corner < 0.0005f && shadow < 0.005f) return source
    checkCancelled()
    val shortSide = minOf(source.width, source.height).toFloat()
    val inset = (shortSide * padding).toInt()
    val stroke = (shortSide * border).toInt()
    val shadowPad = if (shadow > 0.01f) max(2, (shortSide * 0.018f * shadow).toInt()) else 0
    val rawWidth = source.width + inset * 2 + shadowPad * 2
    val rawHeight = source.height + inset * 2 + shadowPad * 2
    val area = rawWidth.toLong() * rawHeight.toLong()
    val scale = if (area > FRAME_PIXEL_LIMIT) sqrt(FRAME_PIXEL_LIMIT.toDouble() / area).toFloat() else 1f
    val outWidth = (rawWidth * scale).toInt().coerceAtLeast(1)
    val outHeight = (rawHeight * scale).toInt().coerceAtLeast(1)
    val output = try { Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888) }
    catch (_: OutOfMemoryError) { return source }
    try {
        output.eraseColor(backgroundColor)
        val left = ((shadowPad + inset) * scale).toInt()
        val top = ((shadowPad + inset) * scale).toInt()
        val photoWidth = (source.width * scale).toInt().coerceAtLeast(1)
        val photoHeight = (source.height * scale).toInt().coerceAtLeast(1)
        if (shadowPad > 0) {
            val canvas = Canvas(output)
            val bounds = RectF(left.toFloat(), top.toFloat(), (left + photoWidth).toFloat(), (top + photoHeight).toFloat())
            val radius = shortSide * corner * scale
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x55000000
                maskFilter = BlurMaskFilter((shadowPad * scale * 0.9f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.drawRoundRect(bounds, radius, radius, paint)
        }
        checkCancelled()
        if (scale == 1f) {
            val pixels = IntArray(source.width * source.height)
            val row = IntArray(source.width)
            source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
            val radius = (shortSide * corner).coerceIn(0f, minOf(source.width, source.height) / 2f)
            for (y in 0 until source.height) {
                if (y % 16 == 0) checkCancelled()
                val py = y + 0.5f
                val topCorner = py < radius
                val bottomCorner = py > source.height - radius
                for (x in 0 until source.width) {
                    val px = x + 0.5f
                    val leftCorner = px < radius
                    val rightCorner = px > source.width - radius
                    val inCorner = (leftCorner || rightCorner) && (topCorner || bottomCorner)
                    val inside = if (!inCorner || radius <= 0f) true else {
                        val cx = if (leftCorner) radius else source.width - radius
                        val cy = if (topCorner) radius else source.height - radius
                        val dx = px - cx
                        val dy = py - cy
                        dx * dx + dy * dy <= radius * radius
                    }
                    if (!inside) {
                        row[x] = backgroundColor
                    } else {
                        val edge = stroke > 0 && (x < stroke || y < stroke || x >= source.width - stroke || y >= source.height - stroke)
                        row[x] = if (edge) borderColor else pixels[y * source.width + x]
                    }
                }
                output.setPixels(row, 0, source.width, left, top + y, source.width, 1)
            }
        } else {
            val canvas = Canvas(output)
            val bounds = RectF(left.toFloat(), top.toFloat(), (left + photoWidth).toFloat(), (top + photoHeight).toFloat())
            val radius = shortSide * corner * scale
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(bounds, radius, radius, Path.Direction.CW) })
            canvas.drawBitmap(source, null, bounds, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
            if (stroke > 0) {
                val half = stroke * scale * 0.5f
                val inner = RectF(bounds.left + half, bounds.top + half, bounds.right - half, bounds.bottom - half)
                val r = (radius - half).coerceAtLeast(0f)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke * scale; color = borderColor }
                canvas.drawRoundRect(inner, r, r, paint)
            }
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
