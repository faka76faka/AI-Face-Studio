package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

private fun photoNoiseLuma(pixel: Int): Float = 0.2126f * Color.red(pixel) + 0.7152f * Color.green(pixel) + 0.0722f * Color.blue(pixel)

private fun photoNoiseChromaDistance(a: Int, b: Int): Float {
    val aRG = Color.red(a) - Color.green(a)
    val aGB = Color.green(a) - Color.blue(a)
    val bRG = Color.red(b) - Color.green(b)
    val bGB = Color.green(b) - Color.blue(b)
    return abs(aRG - bRG) * 0.55f + abs(aGB - bGB) * 0.45f
}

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
    val output = try {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    var topRow = IntArray(width)
    var middleRow = IntArray(width)
    var bottomRow = IntArray(width)
    source.getPixels(topRow, 0, width, 0, 0, width, 1)
    source.getPixels(middleRow, 0, width, 0, 0, width, 1)
    source.getPixels(bottomRow, 0, width, 0, 1, width, 1)
    val outputRow = IntArray(width)
    try {
        for (y in 0 until height) {
            if (y % 3 == 0) checkCancelled()
            for (x in 0 until width) {
                if ((x and 511) == 0) checkCancelled()
                val center = middleRow[x]
                val centerR = Color.red(center).toFloat()
                val centerG = Color.green(center).toFloat()
                val centerB = Color.blue(center).toFloat()
                val centerLuma = photoNoiseLuma(center)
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
                        val sampleLuma = photoNoiseLuma(sample)
                        val spatialWeight = if (dx == 0 && dy == 0) 2f else 1f
                        val lumaDistance = abs(sampleLuma - centerLuma)
                        val chromaDistance = photoNoiseChromaDistance(sample, center)
                        val rangeWeight = 1f / (1f + lumaDistance * (0.045f + strength * 0.10f) + chromaDistance * (0.025f + strength * 0.055f))
                        val weight = spatialWeight * rangeWeight
                        redSum += sr * weight
                        greenSum += sg * weight
                        blueSum += sb * weight
                        totalWeight += weight
                    }
                }
                val filteredR = redSum / totalWeight.coerceAtLeast(0.001f)
                val filteredG = greenSum / totalWeight.coerceAtLeast(0.001f)
                val filteredB = blueSum / totalWeight.coerceAtLeast(0.001f)

                // Protect real edges and fine facial/hair detail. Flat regions
                // receive the full denoising strength; high local contrast gets
                // progressively less smoothing to avoid a waxy portrait result.
                val leftPixel = middleRow[(x - 1).coerceAtLeast(0)]
                val rightPixel = middleRow[(x + 1).coerceAtMost(width - 1)]
                val topPixel = topRow[x]
                val bottomPixel = bottomRow[x]
                val horizontalDetail = abs(photoNoiseLuma(leftPixel) - photoNoiseLuma(rightPixel))
                val verticalDetail = abs(photoNoiseLuma(topPixel) - photoNoiseLuma(bottomPixel))
                val localDetail = maxOf(horizontalDetail, verticalDetail)
                val detailProtection = (1f - localDetail / (30f + strength * 70f)).coerceIn(0.18f, 1f)
                val blend = strength * 0.68f * detailProtection
                val inverse = 1f - blend
                outputRow[x] = Color.argb(
                    Color.alpha(center),
                    (centerR * inverse + filteredR * blend).toInt().coerceIn(0, 255),
                    (centerG * inverse + filteredG * blend).toInt().coerceIn(0, 255),
                    (centerB * inverse + filteredB * blend).toInt().coerceIn(0, 255)
                )
            }
            output.setPixels(outputRow, 0, width, 0, y, width, 1)
            if (y + 1 < height) {
                val recycledRow = topRow
                topRow = middleRow
                middleRow = bottomRow
                bottomRow = recycledRow
                source.getPixels(bottomRow, 0, width, 0, (y + 2).coerceAtMost(height - 1), width, 1)
            }
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
