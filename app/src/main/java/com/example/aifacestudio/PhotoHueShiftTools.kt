package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * Selective hue correction for warm, green and blue colour families.
 * Soft circular hue masks avoid abrupt borders between edited colour ranges.
 */
internal fun applySelectiveHueShift(
    source: Bitmap,
    warmDegrees: Float,
    greenDegrees: Float,
    blueDegrees: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val warm = warmDegrees.takeIf { it.isFinite() }?.coerceIn(-35f, 35f) ?: 0f
    val green = greenDegrees.takeIf { it.isFinite() }?.coerceIn(-45f, 45f) ?: 0f
    val blue = blueDegrees.takeIf { it.isFinite() }?.coerceIn(-45f, 45f) ?: 0f
    if (abs(warm) < 0.01f && abs(green) < 0.01f && abs(blue) < 0.01f) return source
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val row = IntArray(source.width)
    val hsv = FloatArray(3)
    fun weight(hue: Float, center: Float, radius: Float): Float {
        val raw = abs(hue - center)
        val distance = minOf(raw, 360f - raw)
        val t = (1f - distance / radius).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
    try {
        for (y in 0 until source.height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                if (Color.alpha(pixel) == 0) continue
                Color.RGBToHSV(Color.red(pixel), Color.green(pixel), Color.blue(pixel), hsv)
                if (hsv[1] < 0.04f || hsv[2] < 0.06f) continue
                val shift = warm * weight(hsv[0], 24f, 42f) +
                    green * weight(hsv[0], 122f, 52f) +
                    blue * weight(hsv[0], 222f, 56f)
                if (abs(shift) < 0.01f) continue
                hsv[0] = (hsv[0] + shift + 360f) % 360f
                row[x] = Color.HSVToColor(Color.alpha(pixel), hsv)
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
