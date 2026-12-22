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

/** Adds an exportable border, matte, rounded photo corners and a restrained shadow. */
internal fun applyPhotoFrame(
    source: Bitmap,
    borderRatio: Float,
    paddingRatio: Float,
    cornerRatio: Float,
    shadowStrength: Float,
    borderColor: Int,
    backgroundColor: Int,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val border = borderRatio.coerceIn(0f, 0.08f)
    val padding = paddingRatio.coerceIn(0f, 0.12f)
    val corner = cornerRatio.coerceIn(0f, 0.20f)
    val shadow = shadowStrength.coerceIn(0f, 1f)
    if (border < 0.0005f && padding < 0.0005f && corner < 0.0005f && shadow < 0.005f) return source
    checkCancelled()

    val shortSide = minOf(source.width, source.height).toFloat()
    val inset = (shortSide * padding).toInt()
    val stroke = (shortSide * border).toInt()
    val shadowPad = if (shadow > 0.01f) max(2, (shortSide * 0.018f * shadow).toInt()) else 0
    val rawWidth = source.width + inset * 2 + shadowPad * 2
    val rawHeight = source.height + inset * 2 + shadowPad * 2
    val rawArea = rawWidth.toLong() * rawHeight.toLong()
    val scale = if (rawArea > FRAME_PIXEL_LIMIT) sqrt(FRAME_PIXEL_LIMIT.toDouble() / rawArea).toFloat() else 1f
    val outWidth = (rawWidth * scale).toInt().coerceAtLeast(1)
    val outHeight = (rawHeight * scale).toInt().coerceAtLeast(1)
    val output = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(output)
        canvas.drawColor(backgroundColor)
        val left = (shadowPad + inset).toFloat() * scale
        val top = (shadowPad + inset).toFloat() * scale
        val right = left + source.width * scale
        val bottom = top + source.height * scale
        val radius = shortSide * corner * scale
        val bounds = RectF(left, top, right, bottom)
        if (shadowPad > 0) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x55000000
                maskFilter = BlurMaskFilter(shadowPad * scale * 0.9f, BlurMaskFilter.Blur.NORMAL)
            }
            canvas.drawRoundRect(bounds, radius, radius, shadowPaint)
        }
        checkCancelled()
        val clip = Path().apply { addRoundRect(bounds, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawBitmap(source, null, bounds, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
        if (stroke > 0) {
            val half = stroke * scale * 0.5f
            val borderBounds = RectF(left + half, top + half, right - half, bottom - half)
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = stroke * scale
                color = borderColor
            }
            val borderRadius = (radius - half).coerceAtLeast(0f)
            canvas.drawRoundRect(borderBounds, borderRadius, borderRadius, borderPaint)
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
