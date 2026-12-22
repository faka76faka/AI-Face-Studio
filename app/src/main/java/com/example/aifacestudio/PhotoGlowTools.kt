package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

private fun glowChromaDistance(a: Int, b: Int): Float {
    val aRG = Color.red(a) - Color.green(a)
    val aGB = Color.green(a) - Color.blue(a)
    val bRG = Color.red(b) - Color.green(b)
    val bGB = Color.green(b) - Color.blue(b)
    return abs(aRG - bRG) * 0.55f + abs(aGB - bGB) * 0.45f
}

/**
 * Subtle highlight bloom for portraits and night photography.
 * A compact 3x3 Gaussian-like blur is blended only into brighter areas.
 */
internal fun applyPhotoSoftGlow(
    source: Bitmap,
    amount: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || source.isRecycled || source.width < 3 || source.height < 3) return source
    val width = source.width
    val height = source.height
    val output = try { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) } catch (_: OutOfMemoryError) { return source }
    var top = IntArray(width)
    var middle = IntArray(width)
    var bottom = IntArray(width)
    source.getPixels(top, 0, width, 0, 0, width, 1)
    source.getPixels(middle, 0, width, 0, 0, width, 1)
    source.getPixels(bottom, 0, width, 0, 1, width, 1)
    val out = IntArray(width)
    try {
        for (y in 0 until height) {
            if (y % 3 == 0) checkCancelled()
            for (x in 0 until width) {
                val center = middle[x]
                val centerLuma = (0.2126f * Color.red(center) + 0.7152f * Color.green(center) + 0.0722f * Color.blue(center)) / 255f
                val highlightMask = ((centerLuma - 0.42f) / 0.58f).coerceIn(0f, 1f)
                val mask = highlightMask * highlightMask * (3f - 2f * highlightMask) * strength * 0.34f
                if (mask <= 0.001f) {
                    out[x] = center
                    continue
                }
                var r = 0f
                var g = 0f
                var b = 0f
                var total = 0f
                for (dy in -1..1) {
                    val row = when (dy) { -1 -> top; 0 -> middle; else -> bottom }
                    for (dx in -1..1) {
                        val sample = row[(x + dx).coerceIn(0, width - 1)]
                        val spatial = if (dx == 0 && dy == 0) 4f else if (dx == 0 || dy == 0) 2f else 1f
                        val sampleLuma = (0.2126f * Color.red(sample) +
                            0.7152f * Color.green(sample) + 0.0722f * Color.blue(sample)) / 255f
                        // Keep bloom inside similar tonal regions. This reduces
                        // light bleeding across dark hair, eye contours and the
                        // edge between a bright background and the subject.
                        val tonalDistance = abs(sampleLuma - centerLuma)
                        val chromaDistance = glowChromaDistance(sample, center) / 255f
                        val range = 1f / (1f + tonalDistance * (7f + strength * 9f) + chromaDistance * (3f + strength * 5f))
                        val weight = spatial * range
                        r += Color.red(sample) * weight
                        g += Color.green(sample) * weight
                        b += Color.blue(sample) * weight
                        total += weight
                    }
                }
                val blend = mask
                out[x] = Color.argb(Color.alpha(center),
                    (Color.red(center) * (1f - blend) + (r / total) * blend).toInt().coerceIn(0, 255),
                    (Color.green(center) * (1f - blend) + (g / total) * blend).toInt().coerceIn(0, 255),
                    (Color.blue(center) * (1f - blend) + (b / total) * blend).toInt().coerceIn(0, 255))
            }
            output.setPixels(out, 0, width, 0, y, width, 1)
            if (y + 1 < height) {
                val recycledRow = top
                top = middle
                middle = bottom
                bottom = recycledRow
                source.getPixels(bottom, 0, width, 0, (y + 2).coerceAtMost(height - 1), width, 1)
            }
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
