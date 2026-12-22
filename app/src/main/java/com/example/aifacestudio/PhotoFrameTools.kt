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
    val output = try {
        Bitmap.createBitmap((rawWidth * scale).toInt().coerceAtLeast(1), (rawHeight * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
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
            source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
            val radius = (shortSide * corner).coerceIn(0f, minOf(source.width, source.height) / 2f)
            for (y in 0 until source.height) {
                if (y % 16 == 0) checkCancelled()
                for (x in 0 until source.width) {
                    val inRounded = if (radius <= 0f) true else {
                        val cx = when { x < radius -> radius; x >= source.width - radius -> source.width - radius; else -> x.toFloat() }
                        val cy = when { y < radius -> radius; y >= source.height - radius -> source.height - radius; else -> y.toFloat() }
                        val dx = x + 0.5f - cx
                        val dy = y + 0.5f - cy
                        (x >= radius || y >= radius || x < source.width - radius || y < source.height - radius || dx * dx + dy * dy <= radius * radius)
                    }
                    if (!inRounded) continue
                    val edge = stroke > 0 && (x < stroke || y < stroke || x >= source.width - stroke || y >= source.height - stroke)
                    output.setPixel(left + x, top + y, if (edge) borderColor else pixels[y * source.width + x])
                }
            }
        } else {
            val canvas = Canvas(output)
            val bounds = RectF(left.toFloat(), top.toFloat(), (left + photoWidth).toFloat(), (top + photoHeight).toFloat())
            val radius = shortSide * corner * scale
            canvas.save()
            val path = Path().apply { addRoundRect(bounds, radius, radius, Path.Direction.CW) }
            canvas.clipPath(path)
            canvas.drawBitmap(source, null, bounds, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
            if (stroke > 0) {
                val half = stroke * scale * 0.5f
                val inner = RectF(bounds.left + half, bounds.top + half, bounds.right - half, bounds.bottom - half)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke * scale; color = borderColor }
                canvas.drawRoundRect(inner, (radius - half).coerceAtLeast(0f), (radius - half).coerceAtLeast(0f), paint)
            }
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
