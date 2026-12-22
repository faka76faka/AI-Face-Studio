package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.pow

/**
 * Applies independent tonal controls without allocating a full-frame pixel buffer.
 * Contrast pivots around middle grey; highlights and shadows use soft luminance masks.
 */
internal fun applyPhotoTone(
    source: Bitmap,
    contrast: Float,
    highlights: Float,
    shadows: Float,
    whites: Float,
    blacks: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val c = contrast.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val h = highlights.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val s = shadows.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val w = whites.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val b = blacks.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    if (c == 0f && h == 0f && s == 0f && w == 0f && b == 0f) return source
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val output = try {
        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    val row = IntArray(source.width)
    try {
        val contrastFactor = 1f + c * 0.85f
        for (y in 0 until source.height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                val red = Color.red(pixel).toFloat()
                val green = Color.green(pixel).toFloat()
                val blue = Color.blue(pixel).toFloat()
                val luminance = 0.2126f * red + 0.7152f * green + 0.0722f * blue
                val normalized = luminance / 255f
                val shadowMask = ((0.62f - normalized) / 0.62f).coerceIn(0f, 1f)
                val highlightMask = ((normalized - 0.38f) / 0.62f).coerceIn(0f, 1f)
                val shadowCurve = shadowMask * shadowMask * (3f - 2f * shadowMask)
                val highlightCurve = highlightMask * highlightMask * (3f - 2f * highlightMask)
                var targetLuma = (luminance - 128f) * contrastFactor + 128f
                targetLuma += s * 58f * shadowCurve
                targetLuma += h * 58f * highlightCurve
                targetLuma += w * 32f * highlightCurve * highlightCurve
                targetLuma += b * 28f * shadowCurve * shadowCurve
                targetLuma = targetLuma.coerceIn(0f, 255f)
                val scale = if (luminance > 0.5f) targetLuma / luminance else 1f
                row[x] = Color.argb(
                    alpha,
                    (red * scale).toInt().coerceIn(0, 255),
                    (green * scale).toInt().coerceIn(0, 255),
                    (blue * scale).toInt().coerceIn(0, 255)
                )
            }
            output.setPixels(row, 0, source.width, 0, y, source.width, 1)
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
