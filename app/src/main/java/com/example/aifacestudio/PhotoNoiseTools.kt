package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * Edge-aware full-photo noise reduction. A three-row ring buffer bounds working
 * memory regardless of image dimensions and keeps strong luminance edges crisp.
 */
internal fun applyPhotoNoiseReduction(
    source: Bitmap,
    amount: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || source.isRecycled || source.width < 2 || source.height < 2) return source
    val width = source.width
    val height = source.height
    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val topRow = IntArray(width)
    val middleRow = IntArray(width)
    val bottomRow = IntArray(width)
    val outputRow = IntArray(width)
    try {
        for (y in 0 until height) {
            if (y % 3 == 0) checkCancelled()
            val topY = (y - 1).coerceAtLeast(0)
            val bottomY = (y + 1).coerceAtMost(height - 1)
            source.getPixels(topRow, 0, width, 0, topY, width, 1)
            source.getPixels(middleRow, 0, width, 0, y, width, 1)
            source.getPixels(bottomRow, 0, width, 0, bottomY, width, 1)
            for (x in 0 until width) {
                val center = middleRow[x]
                val centerR = Color.red(center).toFloat()
                val centerG = Color.green(center).toFloat()
                val centerB = Color.blue(center).toFloat()
                val centerLuma = 0.2126f * centerR + 0.7152f * centerG + 0.0722f * centerB
                var redSum = 0f
                var greenSum = 0f
                var blueSum = 0f
                var totalWeight = 0f
                for (dy in -1..1) {
                    val samples = when (dy) {
                        -1 -> topRow
                        0 -> middleRow
                        else -> bottomRow
                    }
                    for (dx in -1..1) {
                        val sample = samples[(x + dx).coerceIn(0, width - 1)]
                        val sr = Color.red(sample).toFloat()
                        val sg = Color.green(sample).toFloat()
                        val sb = Color.blue(sample).toFloat()
                        val sampleLuma = 0.2126f * sr + 0.7152f * sg + 0.0722f * sb
                        val spatialWeight = if (dx == 0 && dy == 0) 2f else 1f
                        val rangeWeight = 1f / (1f + abs(sampleLuma - centerLuma) * (0.045f + strength * 0.10f))
                        val weight = spatialWeight * rangeWeight
                        redSum += sr * weight
                        greenSum += sg * weight
                        blueSum += sb * weight
                        totalWeight += weight
                    }
                }
                val blend = strength * 0.68f
                val inverse = 1f - blend
                val filteredR = redSum / totalWeight.coerceAtLeast(0.001f)
                val filteredG = greenSum / totalWeight.coerceAtLeast(0.001f)
                val filteredB = blueSum / totalWeight.coerceAtLeast(0.001f)
                outputRow[x] = Color.argb(
                    Color.alpha(center),
                    (centerR * inverse + filteredR * blend).toInt().coerceIn(0, 255),
                    (centerG * inverse + filteredG * blend).toInt().coerceIn(0, 255),
                    (centerB * inverse + filteredB * blend).toInt().coerceIn(0, 255)
                )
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
