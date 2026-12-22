package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max

/**
 * Subtle background-only finishing driven by the existing person confidence mask.
 * Confidence is foreground probability: low values affect the background.
 */
internal fun applyPortraitBackgroundFinish(
    source: Bitmap,
    confidence: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
    exposure: Float,
    saturation: Float,
    warmth: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val ev = exposure.coerceIn(-1f, 1f)
    val sat = saturation.coerceIn(-1f, 1f)
    val warm = warmth.coerceIn(-1f, 1f)
    if (abs(ev) < 0.001f && abs(sat) < 0.001f && abs(warm) < 0.001f) return source
    val width = source.width
    val height = source.height
    val area = maskWidth.toLong() * maskHeight.toLong()
    if (width <= 0 || height <= 0 || maskWidth <= 0 || maskHeight <= 0 ||
        area <= 0L || area > confidence.size.toLong()) return source

    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    val row = IntArray(width)
    val mapX = IntArray(width) { x ->
        ((x.toLong() * maskWidth) / width).toInt().coerceIn(0, maskWidth - 1)
    }
    val mapY = IntArray(height) { y ->
        ((y.toLong() * maskHeight) / height).toInt().coerceIn(0, maskHeight - 1)
    }
    val exposureScale = 0.20f
    val saturationScale = 0.42f
    val warmthScale = 10f
    var keepOutput = false
    try {
        for (y in 0 until height) {
            if ((y and 7) == 0) checkCancelled()
            source.getPixels(row, 0, width, 0, y, width, 1)
            val maskRow = mapY[y] * maskWidth
            for (x in 0 until width) {
                if ((x and 255) == 0) checkCancelled()
                val raw = confidence[maskRow + mapX[x]]
                // Invalid model values are treated as foreground for safety.
                val foreground = if (raw.isFinite()) {
                    ((raw.coerceIn(0f, 1f) - 0.30f) / 0.42f).coerceIn(0f, 1f)
                } else 1f
                val background = 1f - foreground
                if (background <= 0.005f) continue

                val pixel = row[x]
                val red = Color.red(pixel).toFloat()
                val green = Color.green(pixel).toFloat()
                val blue = Color.blue(pixel).toFloat()
                val luma = 0.2126f * red + 0.7152f * green + 0.0722f * blue
                val exposureGain = (1f + ev * exposureScale * background).coerceIn(0.72f, 1.28f)
                val saturationMix = sat * saturationScale * background
                val warmthShift = warm * warmthScale * background
                val r = ((luma + (red - luma) * (1f + saturationMix) + warmthShift) * exposureGain)
                    .toInt().coerceIn(0, 255)
                val g = ((luma + (green - luma) * (1f + saturationMix)) * exposureGain)
                    .toInt().coerceIn(0, 255)
                val b = ((luma + (blue - luma) * (1f + saturationMix) - warmthShift) * exposureGain)
                    .toInt().coerceIn(0, 255)
                row[x] = Color.argb(Color.alpha(pixel), r, g, b)
            }
            output.setPixels(row, 0, width, 0, y, width, 1)
        }
        checkCancelled()
        keepOutput = true
        return output
    } finally {
        if (!keepOutput && !output.isRecycled) output.recycle()
    }
}
