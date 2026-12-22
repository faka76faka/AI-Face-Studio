package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Non-destructive global colour grading: selective vibrance, green-magenta tint,
 * and a restrained matte fade. Values are sanitized before touching pixel data.
 */
internal fun applyPhotoColor(
    source: Bitmap,
    vibrance: Float,
    tint: Float,
    fade: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val v = vibrance.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val t = tint.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val f = fade.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (v == 0f && t == 0f && f == 0f) return source
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val output = try {
        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    val row = IntArray(source.width)
    val hsv = FloatArray(3)
    try {
        for (y in 0 until source.height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                var red = Color.red(pixel).toFloat()
                var green = Color.green(pixel).toFloat()
                var blue = Color.blue(pixel).toFloat()
                Color.RGBToHSV(red.toInt(), green.toInt(), blue.toInt(), hsv)
                // Vibrance acts more strongly on muted colours and backs off on already vivid pixels.
                val vibranceWeight = if (v >= 0f) 1f - hsv[1] * 0.82f else 0.72f + hsv[1] * 0.28f
                hsv[1] = (hsv[1] + v * 0.52f * vibranceWeight).coerceIn(0f, 1f)
                val graded = Color.HSVToColor(alpha, hsv)
                red = Color.red(graded).toFloat()
                green = Color.green(graded).toFloat()
                blue = Color.blue(graded).toFloat()
                // Green-magenta tint is subtle and approximately luminance-neutral.
                red += t * 10f
                green -= t * 8f
                blue += t * 10f
                // Matte fade lifts deep blacks and gently compresses the brightest values.
                if (f > 0f) {
                    val lift = f * 17f
                    red = red * (1f - f * 0.055f) + lift
                    green = green * (1f - f * 0.055f) + lift
                    blue = blue * (1f - f * 0.055f) + lift
                }
                row[x] = Color.argb(alpha,
                    red.toInt().coerceIn(0, 255),
                    green.toInt().coerceIn(0, 255),
                    blue.toInt().coerceIn(0, 255))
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
