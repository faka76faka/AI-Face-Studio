package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.pow

/**
 * Film-style tonal response with independent shadow lift, midtone contrast and
 * highlight compression. A small luminance LUT keeps the full-resolution pass
 * bounded and preserves source hue by scaling RGB channels together.
 */
internal fun applyPortraitToneCurve(
    source: Bitmap,
    shadowLift: Float,
    midtoneContrast: Float,
    highlightRollOff: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val shadows = shadowLift.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val mids = midtoneContrast.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val highlights = highlightRollOff.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    if (kotlin.math.abs(shadows) < 0.001f && kotlin.math.abs(mids) < 0.001f &&
        kotlin.math.abs(highlights) < 0.001f) return source

    val lut = IntArray(256)
    for (i in 0..255) {
        val x = i / 255f
        val shadowWeight = (1f - x) * (1f - x)
        val highlightWeight = x * x
        val shadowAdjusted = x + shadows * 0.22f * shadowWeight
        val exponent = (1f - mids * 0.65f).coerceIn(0.35f, 1.65f)
        val midAdjusted = shadowAdjusted.coerceIn(0f, 1f).let { value ->
            if (mids >= 0f) {
                val centered = (value - 0.5f) * (1f + mids * 0.65f) + 0.5f
                centered.coerceIn(0f, 1f)
            } else {
                value.pow(exponent)
            }
        }
        val highlightAdjusted = midAdjusted - highlights * 0.22f * highlightWeight
        lut[i] = (highlightAdjusted.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    }

    checkCancelled()
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("Не удалось выделить память для тоновой кривой")
    } catch (error: OutOfMemoryError) {
        return source
    }
    try {
        val width = source.width
        val height = source.height
        val inputRow = IntArray(width)
        val outputRow = IntArray(width)
        for (y in 0 until height) {
            if (y % 8 == 0) checkCancelled()
            source.getPixels(inputRow, 0, width, 0, y, width, 1)
            for (x in 0 until width) {
                val color = inputRow[x]
                val red = Color.red(color)
                val green = Color.green(color)
                val blue = Color.blue(color)
                val luma = ((red * 77 + green * 150 + blue * 29) shr 8).coerceIn(0, 255)
                val mapped = lut[luma]
                if (mapped == luma) {
                    outputRow[x] = color
                } else if (luma == 0) {
                    // A pure-black pixel has no RGB ratio to scale. Apply the
                    // requested shadow lift as neutral near-black instead of
                    // silently leaving the deepest shadows untouched.
                    outputRow[x] = Color.argb(Color.alpha(color), mapped, mapped, mapped)
                } else {
                    val factor = mapped.toFloat() / luma.toFloat()
                    outputRow[x] = Color.argb(
                        Color.alpha(color),
                        (red * factor).toInt().coerceIn(0, 255),
                        (green * factor).toInt().coerceIn(0, 255),
                        (blue * factor).toInt().coerceIn(0, 255)
                    )
                }
            }
            output.setPixels(outputRow, 0, width, 0, y, width, 1)
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
