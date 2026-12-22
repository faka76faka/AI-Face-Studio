package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * Independent colour grading for shadows and highlights.
 * Each tonal range has separate warm/cool and green/magenta controls.
 */
internal fun applyTonalColorGrading(
    source: Bitmap,
    shadowWarmth: Float,
    shadowTint: Float,
    highlightWarmth: Float,
    highlightTint: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val sw = shadowWarmth.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val st = shadowTint.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val hw = highlightWarmth.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val ht = highlightTint.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    if (abs(sw) + abs(st) + abs(hw) + abs(ht) < 0.004f) return source
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val width = source.width
    val height = source.height
    val output = try { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
        catch (_: OutOfMemoryError) { return source }
    var keepOutput = false
    try {
        val row = IntArray(width)
        for (y in 0 until height) {
            if ((y and 3) == 0) checkCancelled()
            source.getPixels(row, 0, width, 0, y, width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val r = Color.red(pixel).toFloat()
                val g = Color.green(pixel).toFloat()
                val b = Color.blue(pixel).toFloat()
                val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
                val shadowRaw = ((0.72f - luma) / 0.72f).coerceIn(0f, 1f)
                val highlightRaw = ((luma - 0.28f) / 0.72f).coerceIn(0f, 1f)
                val shadow = shadowRaw * shadowRaw * (3f - 2f * shadowRaw)
                val highlight = highlightRaw * highlightRaw * (3f - 2f * highlightRaw)
                val warm = sw * shadow + hw * highlight
                val tint = st * shadow + ht * highlight
                // Small, luminance-weighted channel offsets avoid a harsh colour cast.
                val outR = (r + warm * 13f + tint * 5f).coerceIn(0f, 255f)
                val outG = (g - tint * 9f + warm * 0.5f).coerceIn(0f, 255f)
                val outB = (b - warm * 13f + tint * 5f).coerceIn(0f, 255f)
                row[x] = Color.argb(Color.alpha(pixel), outR.toInt(), outG.toInt(), outB.toInt())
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
