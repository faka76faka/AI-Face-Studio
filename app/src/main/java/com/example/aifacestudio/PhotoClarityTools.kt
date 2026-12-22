package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * Detail controls based on a 3x3 luminance high-pass.
 * Clarity strengthens mid-frequency contrast; sharpness adds a smaller edge boost;
 * dehaze gently expands tonal separation without a hard threshold.
 */
internal fun applyPhotoClarity(
    source: Bitmap,
    clarity: Float,
    sharpness: Float,
    dehaze: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val c = clarity.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val s = sharpness.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val d = dehaze.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (abs(c) < 0.001f && s < 0.001f && d < 0.001f) return source
    if (source.isRecycled || source.width < 3 || source.height < 3) return source
    val width = source.width
    val height = source.height
    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val top = IntArray(width)
    val middle = IntArray(width)
    val bottom = IntArray(width)
    val out = IntArray(width)
    try {
        for (y in 0 until height) {
            if (y % 3 == 0) checkCancelled()
            source.getPixels(top, 0, width, 0, (y - 1).coerceAtLeast(0), width, 1)
            source.getPixels(middle, 0, width, 0, y, width, 1)
            source.getPixels(bottom, 0, width, 0, (y + 1).coerceAtMost(height - 1), width, 1)
            for (x in 0 until width) {
                val center = middle[x]
                val r = Color.red(center).toFloat()
                val g = Color.green(center).toFloat()
                val b = Color.blue(center).toFloat()
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                var localSum = 0f
                var count = 0
                for (dy in -1..1) {
                    val row = when (dy) { -1 -> top; 0 -> middle; else -> bottom }
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val sample = row[(x + dx).coerceIn(0, width - 1)]
                        localSum += 0.2126f * Color.red(sample) + 0.7152f * Color.green(sample) + 0.0722f * Color.blue(sample)
                        count++
                    }
                }
                val localAverage = localSum / count.coerceAtLeast(1)
                val highPass = luma - localAverage
                // Estimate local edge energy from the centre-to-neighbour
                // luminance range. Strong edges get a softer detail response,
                // reducing bright/dark halos around hair and facial contours.
                var localMin = luma
                var localMax = luma
                for (dy in -1..1) {
                    val row = when (dy) { -1 -> top; 0 -> middle; else -> bottom }
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val sample = row[(x + dx).coerceIn(0, width - 1)]
                        val sampleLuma = 0.2126f * Color.red(sample) +
                            0.7152f * Color.green(sample) + 0.0722f * Color.blue(sample)
                        localMin = minOf(localMin, sampleLuma)
                        localMax = maxOf(localMax, sampleLuma)
                    }
                }
                val edgeRange = localMax - localMin
                val edgeProtection = (1f - (edgeRange - 18f).coerceAtLeast(0f) / 105f).coerceIn(0.22f, 1f)
                // Clarity is restrained in skin-like flat regions and further
                // tapered at hard transitions to avoid crunchy texture and halos.
                val detailDelta = highPass * (c * 0.48f + s * 0.72f) * edgeProtection
                val normalized = (luma / 255f).coerceIn(0f, 1f)
                val hazeCurve = normalized * (1f - normalized) * 4f
                val dehazeDelta = (normalized - 0.5f) * 38f * d * hazeCurve
                // Soft-knee compression prevents a single high-pass sample from
                // creating a harsh bright or dark ring around a strong edge.
                val rawDelta = detailDelta + dehazeDelta
                val deltaLimit = 22f + 18f * (1f - edgeProtection)
                val delta = deltaLimit * kotlin.math.tanh(rawDelta / deltaLimit)
                val scale = if (luma > 1f) ((luma + delta) / luma).coerceIn(0.55f, 1.5f) else 1f
                out[x] = Color.argb(Color.alpha(center),
                    (r * scale).toInt().coerceIn(0, 255),
                    (g * scale).toInt().coerceIn(0, 255),
                    (b * scale).toInt().coerceIn(0, 255))
            }
            output.setPixels(out, 0, width, 0, y, width, 1)
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
