package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.sqrt

/**
 * Final photographic finish: soft optical vignette and restrained monochrome grain.
 * A coordinate-based noise pattern is deterministic, so slider previews do not flicker.
 */
internal fun applyPhotoFinish(
    source: Bitmap,
    vignette: Float,
    grain: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val v = vignette.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val g = grain.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (v == 0f && g == 0f) return source
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val width = source.width
    val height = source.height
    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val row = IntArray(width)
    val centerX = (width - 1) * 0.5f
    val centerY = (height - 1) * 0.5f
    val inverseRadius = 1f / sqrt(centerX * centerX + centerY * centerY).coerceAtLeast(1f)
    val grainAmplitude = g * 9f
    try {
        for (y in 0 until height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(row, 0, width, 0, y, width, 1)
            val normalizedY = (y - centerY) * inverseRadius
            for (x in row.indices) {
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                val normalizedX = (x - centerX) * inverseRadius
                val radial = (normalizedX * normalizedX + normalizedY * normalizedY).coerceIn(0f, 1f)
                val falloff = (radial * radial).coerceIn(0f, 1f)
                val vignetteScale = 1f - v * 0.42f * falloff
                // Integer hash creates stable, zero-mean monochrome grain without random allocations.
                var hash = x * 0x1f123bb5 + y * 0x5f356495
                hash = hash xor (hash ushr 16)
                hash *= 0x45d9f3b
                hash = hash xor (hash ushr 16)
                val noise = ((hash and 0xFFFF) / 32767.5f - 1f) * grainAmplitude
                val red = Color.red(pixel) * vignetteScale + noise
                val green = Color.green(pixel) * vignetteScale + noise
                val blue = Color.blue(pixel) * vignetteScale + noise
                row[x] = Color.argb(alpha,
                    red.toInt().coerceIn(0, 255),
                    green.toInt().coerceIn(0, 255),
                    blue.toInt().coerceIn(0, 255))
            }
            output.setPixels(row, 0, width, 0, y, width, 1)
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
