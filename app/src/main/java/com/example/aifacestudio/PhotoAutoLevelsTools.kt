package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Auto levels based on luminance percentiles. A small number of outlier pixels
 * cannot stretch the full tonal range, and RGB ratios are preserved to avoid hue shifts.
 */
internal fun applyPhotoAutoLevels(
    source: Bitmap,
    amount: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val histogram = IntArray(256)
    val row = IntArray(source.width)
    var samples = 0L
    for (y in 0 until source.height) {
        if (y % 8 == 0) checkCancelled()
        source.getPixels(row, 0, source.width, 0, y, source.width, 1)
        for (pixel in row) {
            if (Color.alpha(pixel) == 0) continue
            val luma = (0.2126f * Color.red(pixel) + 0.7152f * Color.green(pixel) + 0.0722f * Color.blue(pixel)).toInt().coerceIn(0, 255)
            histogram[luma]++
            samples++
        }
    }
    if (samples < 16) return source
    val lowTarget = (samples * 0.005).toLong()
    val highTarget = (samples * 0.995).toLong()
    var cumulative = 0L
    var low = 0
    var high = 255
    for (i in histogram.indices) {
        cumulative += histogram[i]
        if (cumulative > lowTarget) { low = i; break }
    }
    cumulative = 0L
    for (i in histogram.indices.reversed()) {
        cumulative += histogram[i]
        if (cumulative > samples - highTarget) { high = i; break }
    }
    if (high - low < 24) return source
    val output = try {
        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    val scale = 255f / (high - low).toFloat()
    try {
        for (y in 0 until source.height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                val red = Color.red(pixel).toFloat()
                val green = Color.green(pixel).toFloat()
                val blue = Color.blue(pixel).toFloat()
                val luma = 0.2126f * red + 0.7152f * green + 0.0722f * blue
                val mapped = ((luma - low) * scale).coerceIn(0f, 255f)
                val target = luma + (mapped - luma) * strength
                val factor = if (luma > 0.5f) (target / luma).coerceIn(0f, 3f) else 1f
                row[x] = Color.argb(alpha,
                    (red * factor).toInt().coerceIn(0, 255),
                    (green * factor).toInt().coerceIn(0, 255),
                    (blue * factor).toInt().coerceIn(0, 255))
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
