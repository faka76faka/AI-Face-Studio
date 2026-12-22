package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.exp
import kotlin.math.max

/**
 * Soft photographic gradients. All three controls are independent and operate
 * on a single scanline at a time to keep temporary memory bounded on phones.
 */
internal fun applyPhotoGradients(
    source: Bitmap,
    radialLight: Float,
    linearLight: Float,
    centerColor: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val radial = radialLight.coerceIn(-1f, 1f)
    val linear = linearLight.coerceIn(-1f, 1f)
    val color = centerColor.coerceIn(-1f, 1f)
    if (kotlin.math.abs(radial) < 0.001f &&
        kotlin.math.abs(linear) < 0.001f &&
        kotlin.math.abs(color) < 0.001f
    ) return source

    val width = source.width
    val height = source.height
    if (width <= 0 || height <= 0) return source
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    val cx = (width - 1) * 0.5f
    val cy = (height - 1) * 0.5f
    val invX = 1f / max(1f, width * 0.5f)
    val invY = 1f / max(1f, height * 0.5f)
    val radialScale = 0.72f
    val exposureScale = 0.22f
    val saturationScale = 0.38f
    var keepOutput = false
    try {
        val row = IntArray(width)
        val radialLookup = FloatArray(2049) { index -> exp(-(index / 1024f) / (radialScale * radialScale)) }
        for (y in 0 until height) {
            if ((y and 15) == 0) checkCancelled()
            source.getPixels(row, 0, width, 0, y, width, 1)
            val ny = (y - cy) * invY
            val linearWeight = (0.5f - ny * 0.5f).coerceIn(0f, 1f)
            for (x in 0 until width) {
                val pixel = row[x]
                val nx = (x - cx) * invX
                val distanceSquared = nx * nx + ny * ny
                val radialIndex = (distanceSquared * 1024f).toInt().coerceIn(0, radialLookup.lastIndex)
                val radialWeight = radialLookup[radialIndex]
                val radialExposure = radial * radialWeight * exposureScale
                val linearExposure = linear * (linearWeight - 0.5f) * exposureScale
                val exposure = (radialExposure + linearExposure).coerceIn(-0.35f, 0.35f)
                val gain = (1f + exposure).coerceIn(0.65f, 1.35f)

                val r0 = Color.red(pixel).toFloat()
                val g0 = Color.green(pixel).toFloat()
                val b0 = Color.blue(pixel).toFloat()
                val luma = 0.2126f * r0 + 0.7152f * g0 + 0.0722f * b0
                val saturationMix = color * radialWeight * saturationScale
                val r = ((luma + (r0 - luma) * (1f + saturationMix)) * gain).toInt().coerceIn(0, 255)
                val g = ((luma + (g0 - luma) * (1f + saturationMix)) * gain).toInt().coerceIn(0, 255)
                val b = ((luma + (b0 - luma) * (1f + saturationMix)) * gain).toInt().coerceIn(0, 255)
                row[x] = Color.argb(Color.alpha(pixel), r, g, b)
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
