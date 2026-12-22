package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Advanced photographic finish: movable/shapeable vignette and stable film grain.
 * Uses one scanline buffer; deterministic cell noise keeps live previews stable.
 */
internal fun applyPhotoFinish(
    source: Bitmap,
    vignette: Float,
    grain: Float,
    checkCancelled: () -> Unit = {},
    vignetteCenterX: Float = 0f,
    vignetteCenterY: Float = 0f,
    vignetteRoundness: Float = 0f,
    vignetteFeather: Float = 0.55f,
    grainSize: Float = 1f,
    grainChroma: Float = 0f
): Bitmap {
    val v = vignette.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val g = grain.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val cx = vignetteCenterX.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val cy = vignetteCenterY.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val roundness = vignetteRoundness.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val feather = vignetteFeather.takeIf { it.isFinite() }?.coerceIn(0.15f, 1f) ?: 0.55f
    val scale = grainSize.takeIf { it.isFinite() }?.coerceIn(1f, 4f) ?: 1f
    val chroma = grainChroma.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val hasVignette = v > 0.001f && (abs(cx) + abs(cy) + abs(roundness) > 0.001f || v > 0.001f)
    if (!hasVignette && g <= 0.001f) return source
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source

    val width = source.width
    val height = source.height
    val output = try {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    var keepOutput = false
    try {
        val row = IntArray(width)
        val centerX = (width - 1) * 0.5f
        val centerY = (height - 1) * 0.5f
        val invX = 1f / centerX.coerceAtLeast(1f)
        val invY = 1f / centerY.coerceAtLeast(1f)
        val shiftedX = cx * 0.38f
        val shiftedY = cy * 0.38f
        val grainAmplitude = g * 9f
        val shapePower = (1f + roundness * 0.65f).coerceIn(0.35f, 1.65f)
        val edgeStart = (1f - feather).coerceIn(0f, 0.85f)
        val edgeRange = (1f - edgeStart).coerceAtLeast(0.15f)

        fun stableNoise(x: Int, y: Int, salt: Int): Float {
            var hash = x * 0x1f123bb5 + y * 0x5f356495 + salt * 0x6c8e9cf5
            hash = hash xor (hash ushr 16)
            hash *= 0x45d9f3b
            hash = hash xor (hash ushr 16)
            return ((hash and 0xFFFF) / 32767.5f - 1f)
        }

        for (y in 0 until height) {
            if ((y and 3) == 0) checkCancelled()
            source.getPixels(row, 0, width, 0, y, width, 1)
            val ny = (y - centerY) * invY - shiftedY
            for (x in row.indices) {
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                val nx = (x - centerX) * invX - shiftedX
                val vignetteScale = if (v > 0.001f) {
                    val distance = sqrt((nx * nx + ny * ny).coerceAtLeast(0f))
                    val shaped = distance.pow(shapePower)
                    val progress = ((shaped - edgeStart) / edgeRange).coerceIn(0f, 1f)
                    val smooth = progress * progress * (3f - 2f * progress)
                    1f - v * 0.48f * smooth
                } else 1f

                val cellX = (x / scale).toInt()
                val cellY = (y / scale).toInt()
                val baseRed = Color.red(pixel) * vignetteScale
                val baseGreen = Color.green(pixel) * vignetteScale
                val baseBlue = Color.blue(pixel) * vignetteScale
                val luma = 0.2126f * baseRed + 0.7152f * baseGreen + 0.0722f * baseBlue

                // Film grain is naturally less obvious in clipped highlights and
                // deep shadows. A midtone envelope avoids harsh digital speckles
                // while keeping the grain stable across preview and export.
                val shadowFade = (luma / 52f).coerceIn(0f, 1f)
                val highlightFade = ((255f - luma) / 48f).coerceIn(0f, 1f)
                val tonalEnvelope = minOf(shadowFade, highlightFade)
                val localAmplitude = grainAmplitude * (0.28f + 0.72f * tonalEnvelope)
                val monoNoise = stableNoise(cellX, cellY, 0) * localAmplitude
                val redNoise = monoNoise * (1f - chroma) + stableNoise(cellX, cellY, 1) * localAmplitude * chroma
                val greenNoise = monoNoise * (1f - chroma) + stableNoise(cellX, cellY, 2) * localAmplitude * chroma
                val blueNoise = monoNoise * (1f - chroma) + stableNoise(cellX, cellY, 3) * localAmplitude * chroma

                val red = baseRed + redNoise
                val green = baseGreen + greenNoise
                val blue = baseBlue + blueNoise
                row[x] = Color.argb(
                    alpha,
                    red.toInt().coerceIn(0, 255),
                    green.toInt().coerceIn(0, 255),
                    blue.toInt().coerceIn(0, 255)
                )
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
