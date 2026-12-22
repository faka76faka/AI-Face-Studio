package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

private fun chromaNoiseDistance(a: Int, b: Int): Float {
    val aU = Color.blue(a) - (0.2126f * Color.red(a) + 0.7152f * Color.green(a) + 0.0722f * Color.blue(a))
    val aV = Color.red(a) - (0.2126f * Color.red(a) + 0.7152f * Color.green(a) + 0.0722f * Color.blue(a))
    val bU = Color.blue(b) - (0.2126f * Color.red(b) + 0.7152f * Color.green(b) + 0.0722f * Color.blue(b))
    val bV = Color.red(b) - (0.2126f * Color.red(b) + 0.7152f * Color.green(b) + 0.0722f * Color.blue(b))
    return abs(aU - bU) + abs(aV - bV)
}

/**
 * Edge-aware chroma-only denoising. It averages colour-difference channels
 * while retaining the centre pixel's luminance, so fine luminance texture
 * and facial detail survive better than with ordinary blur.
 */
internal fun applyChromaNoiseReduction(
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
    var keepOutput = false
    try {
        var top = IntArray(width)
        var middle = IntArray(width)
        var bottom = IntArray(width)
        source.getPixels(top, 0, width, 0, 0, width, 1)
        source.getPixels(middle, 0, width, 0, 0, width, 1)
        source.getPixels(bottom, 0, width, 0, 1, width, 1)
        val out = IntArray(width)
        val blend = strength * 0.78f
        for (y in 0 until height) {
            if ((y and 3) == 0) checkCancelled()
            for (x in 0 until width) {
                val center = middle[x]
                val centerR = Color.red(center).toFloat()
                val centerG = Color.green(center).toFloat()
                val centerB = Color.blue(center).toFloat()
                val centerY = 0.2126f * centerR + 0.7152f * centerG + 0.0722f * centerB
                val centerU = centerB - centerY
                val centerV = centerR - centerY
                var sumU = 0f
                var sumV = 0f
                var totalWeight = 0f
                for (dy in -1..1) {
                    val samples = when (dy) {
                        -1 -> top
                        0 -> middle
                        else -> bottom
                    }
                    for (dx in -1..1) {
                        val sample = samples[(x + dx).coerceIn(0, width - 1)]
                        val sr = Color.red(sample).toFloat()
                        val sg = Color.green(sample).toFloat()
                        val sb = Color.blue(sample).toFloat()
                        val sampleY = 0.2126f * sr + 0.7152f * sg + 0.0722f * sb
                        val rangeWeight = 1f / (1f + abs(sampleY - centerY) * (0.045f + strength * 0.11f) + chromaNoiseDistance(sample, center) * (0.018f + strength * 0.045f))
                        val spatialWeight = if (dx == 0 && dy == 0) 2f else 1f
                        val weight = rangeWeight * spatialWeight
                        sumU += (sb - sampleY) * weight
                        sumV += (sr - sampleY) * weight
                        totalWeight += weight
                    }
                }
                val inverse = 1f / totalWeight.coerceAtLeast(0.001f)
                val averageU = sumU * inverse
                val averageV = sumV * inverse

                // Chroma cleanup should not wash colour boundaries. Compare
                // neighbouring chroma vectors and reduce the blend where a
                // strong colour transition indicates a real edge.
                val left = middle[(x - 1).coerceAtLeast(0)]
                val right = middle[(x + 1).coerceAtMost(width - 1)]
                val leftR = Color.red(left).toFloat()
                val leftG = Color.green(left).toFloat()
                val leftB = Color.blue(left).toFloat()
                val rightR = Color.red(right).toFloat()
                val rightG = Color.green(right).toFloat()
                val rightB = Color.blue(right).toFloat()
                val leftY = 0.2126f * leftR + 0.7152f * leftG + 0.0722f * leftB
                val rightY = 0.2126f * rightR + 0.7152f * rightG + 0.0722f * rightB
                val horizontalChromaEdge = abs((leftB - leftY) - (rightB - rightY)) +
                    abs((leftR - leftY) - (rightR - rightY))
                val topPixel = top[x]
                val bottomPixel = bottom[x]
                val topY = 0.2126f * Color.red(topPixel) + 0.7152f * Color.green(topPixel) + 0.0722f * Color.blue(topPixel)
                val bottomY = 0.2126f * Color.red(bottomPixel) + 0.7152f * Color.green(bottomPixel) + 0.0722f * Color.blue(bottomPixel)
                val verticalChromaEdge = chromaNoiseDistance(topPixel, bottomPixel)
                val twoDimensionalEdge = maxOf(horizontalChromaEdge, verticalChromaEdge, abs(topY - bottomY) * 0.35f)
                val edgeProtection = (1f - twoDimensionalEdge / (42f + strength * 58f)).coerceIn(0.25f, 1f)
                val adaptiveBlend = blend * edgeProtection
                val u = centerU + (averageU - centerU) * adaptiveBlend
                val v = centerV + (averageV - centerV) * adaptiveBlend
                val red = (centerY + v).coerceIn(0f, 255f)
                val blue = (centerY + u).coerceIn(0f, 255f)
                val green = ((centerY - 0.2126f * red - 0.0722f * blue) / 0.7152f).coerceIn(0f, 255f)
                out[x] = Color.argb(Color.alpha(center), red.toInt(), green.toInt(), blue.toInt())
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
        keepOutput = true
        return output
    } finally {
        if (!keepOutput && !output.isRecycled) output.recycle()
    }
}
