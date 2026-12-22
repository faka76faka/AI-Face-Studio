package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Three-axis colour balance with tonal weighting.
 * Each axis is applied more strongly to shadows and highlights than midtones,
 * keeping portrait skin from receiving a flat uniform colour cast.
 */
internal fun applyPhotoColorBalance(
    source: Bitmap,
    cyanRed: Float,
    magentaGreen: Float,
    yellowBlue: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val cr = cyanRed.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val mg = magentaGreen.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val yb = yellowBlue.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    if (cr == 0f && mg == 0f && yb == 0f) return source
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val output = try {
        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    val row = IntArray(source.width)
    try {
        for (y in 0 until source.height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                if ((x and 255) == 0) checkCancelled()
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                if (alpha == 0) continue
                val red = Color.red(pixel).toFloat()
                val green = Color.green(pixel).toFloat()
                val blue = Color.blue(pixel).toFloat()
                val luma = (0.2126f * red + 0.7152f * green + 0.0722f * blue) / 255f
                val shadow = ((0.58f - luma) / 0.58f).coerceIn(0f, 1f)
                val highlight = ((luma - 0.42f) / 0.58f).coerceIn(0f, 1f)
                val shadowWeight = shadow * shadow * (3f - 2f * shadow)
                val highlightWeight = highlight * highlight * (3f - 2f * highlight)
                val midWeight = (1f - (shadowWeight + highlightWeight) * 0.5f).coerceIn(0.25f, 1f)
                val tonalWeight = (0.58f * shadowWeight + 0.62f * midWeight + 0.58f * highlightWeight).coerceIn(0f, 1f)
                val redShift = (cr - mg * 0.35f + yb * 0.35f) * 13f * tonalWeight
                val greenShift = (mg - cr * 0.15f - yb * 0.15f) * 11f * tonalWeight
                val blueShift = (yb - cr * 0.35f + mg * 0.35f) * 13f * tonalWeight
                row[x] = Color.argb(alpha,
                    (red + redShift).toInt().coerceIn(0, 255),
                    (green + greenShift).toInt().coerceIn(0, 255),
                    (blue + blueShift).toInt().coerceIn(0, 255))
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
