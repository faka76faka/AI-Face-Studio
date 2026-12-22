package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Conservative auto white balance estimated from low-chroma midtone pixels.
 * If the image contains too few plausible neutral samples, it safely does nothing.
 */
internal fun applyPhotoAutoWhiteBalance(
    source: Bitmap,
    amount: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val row = IntArray(source.width)
    val hsv = FloatArray(3)
    var redSum = 0.0
    var greenSum = 0.0
    var blueSum = 0.0
    var count = 0L
    for (y in 0 until source.height) {
        if (y % 8 == 0) checkCancelled()
        source.getPixels(row, 0, source.width, 0, y, source.width, 1)
        for (pixel in row) {
            if (Color.alpha(pixel) == 0) continue
            val red = Color.red(pixel)
            val green = Color.green(pixel)
            val blue = Color.blue(pixel)
            val luma = 0.2126f * red + 0.7152f * green + 0.0722f * blue
            if (luma !in 38f..224f) continue
            Color.RGBToHSV(red, green, blue, hsv)
            if (hsv[1] > 0.28f) continue
            redSum += red
            greenSum += green
            blueSum += blue
            count++
        }
    }
    if (count < (source.width.toLong() * source.height / 500L).coerceAtLeast(24L)) return source
    val meanRed = (redSum / count).toFloat().coerceAtLeast(1f)
    val meanGreen = (greenSum / count).toFloat().coerceAtLeast(1f)
    val meanBlue = (blueSum / count).toFloat().coerceAtLeast(1f)
    val neutral = (meanRed + meanGreen + meanBlue) / 3f
    val redGain = (neutral / meanRed).coerceIn(0.88f, 1.12f)
    val greenGain = (neutral / meanGreen).coerceIn(0.88f, 1.12f)
    val blueGain = (neutral / meanBlue).coerceIn(0.88f, 1.12f)
    if (kotlin.math.abs(redGain - 1f) + kotlin.math.abs(greenGain - 1f) + kotlin.math.abs(blueGain - 1f) < 0.006f) return source
    val output = try {
        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        for (y in 0 until source.height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val red = Color.red(pixel).toFloat()
                val green = Color.green(pixel).toFloat()
                val blue = Color.blue(pixel).toFloat()
                row[x] = Color.argb(Color.alpha(pixel),
                    (red * (1f + (redGain - 1f) * strength)).toInt().coerceIn(0, 255),
                    (green * (1f + (greenGain - 1f) * strength)).toInt().coerceIn(0, 255),
                    (blue * (1f + (blueGain - 1f) * strength)).toInt().coerceIn(0, 255))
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
