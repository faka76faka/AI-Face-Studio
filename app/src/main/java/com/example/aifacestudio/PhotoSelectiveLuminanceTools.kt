package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * Hue-selective luminance adjustment for warm/skin, green and blue colour families.
 * RGB ratios are retained so brightness changes do not wash out the selected hue.
 */
internal fun applySelectiveLuminance(
    source: Bitmap,
    warmAmount: Float,
    greenAmount: Float,
    blueAmount: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val warm = warmAmount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val green = greenAmount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val blue = blueAmount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    if (abs(warm) < 0.001f && abs(green) < 0.001f && abs(blue) < 0.001f) return source
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source

    val width = source.width
    val height = source.height
    val output = try {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    var keepOutput = false
    try {
        val row = IntArray(width)
        val hsv = FloatArray(3)
        fun hueWeight(hue: Float, center: Float, radius: Float): Float {
            val raw = abs(hue - center)
            val distance = minOf(raw, 360f - raw)
            val t = (1f - distance / radius).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
        for (y in 0 until height) {
            if ((y and 3) == 0) checkCancelled()
            source.getPixels(row, 0, width, 0, y, width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                if (Color.alpha(pixel) == 0) continue
                Color.RGBToHSV(Color.red(pixel), Color.green(pixel), Color.blue(pixel), hsv)
                if (hsv[1] < 0.045f || hsv[2] < 0.04f) continue
                val warmMask = hueWeight(hsv[0], 24f, 42f)
                val greenMask = hueWeight(hsv[0], 122f, 48f)
                val blueMask = hueWeight(hsv[0], 222f, 52f)
                val amount = warm * warmMask + green * greenMask + blue * blueMask
                if (abs(amount) < 0.002f) continue
                val gain = (1f + amount * 0.22f).coerceIn(0.78f, 1.22f)
                val red = (Color.red(pixel) * gain).toInt().coerceIn(0, 255)
                val greenChannel = (Color.green(pixel) * gain).toInt().coerceIn(0, 255)
                val blueChannel = (Color.blue(pixel) * gain).toInt().coerceIn(0, 255)
                row[x] = Color.argb(Color.alpha(pixel), red, greenChannel, blueChannel)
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
