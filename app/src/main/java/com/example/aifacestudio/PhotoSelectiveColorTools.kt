package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * Selective HSL-style saturation control for warm/skin, green and blue ranges.
 * Soft hue masks avoid hard colour boundaries and preserve unrelated colours.
 */
internal fun applySelectiveColor(
    source: Bitmap,
    warmAmount: Float,
    greenAmount: Float,
    blueAmount: Float,
    checkCancelled: () -> Unit = {},
    redAmount: Float = 0f,
    cyanAmount: Float = 0f,
    purpleAmount: Float = 0f
): Bitmap {
    val warm = warmAmount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val green = greenAmount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val blue = blueAmount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val red = redAmount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val cyan = cyanAmount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val purple = purpleAmount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    if (warm == 0f && green == 0f && blue == 0f && red == 0f && cyan == 0f && purple == 0f) return source
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val output = try {
        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    val row = IntArray(source.width)
    val hsv = FloatArray(3)
    fun hueWeight(hue: Float, center: Float, radius: Float): Float {
        val raw = abs(hue - center)
        val distance = minOf(raw, 360f - raw)
        val linear = (1f - distance / radius).coerceIn(0f, 1f)
        return linear * linear * (3f - 2f * linear)
    }
    try {
        for (y in 0 until source.height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                if (Color.alpha(pixel) == 0) continue
                Color.RGBToHSV(Color.red(pixel), Color.green(pixel), Color.blue(pixel), hsv)
                if (hsv[1] < 0.035f || hsv[2] < 0.08f) continue
                val warmWeight = hueWeight(hsv[0], 24f, 42f)
                val greenWeight = hueWeight(hsv[0], 122f, 48f)
                val blueWeight = hueWeight(hsv[0], 222f, 52f)
                val redWeight = hueWeight(hsv[0], 2f, 24f)
                val cyanWeight = hueWeight(hsv[0], 184f, 42f)
                val purpleWeight = hueWeight(hsv[0], 286f, 42f)
                val adjustment = warm * warmWeight + green * greenWeight + blue * blueWeight +
                    red * redWeight + cyan * cyanWeight + purple * purpleWeight
                if (abs(adjustment) < 0.001f) continue
                hsv[1] = (hsv[1] + adjustment * 0.48f).coerceIn(0f, 1f)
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
