package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * Soft cinematic split toning: cool shadows and warm highlights.
 * Negative strength reverses the palette. Chroma is added proportionally to tonal masks.
 */
internal fun applyPhotoSplitTone(
    source: Bitmap,
    amount: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    if (abs(strength) < 0.001f || source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val output = try {
        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    val row = IntArray(source.width)
    val intensity = abs(strength)
    val reverse = strength < 0f
    try {
        for (y in 0 until source.height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                val red = Color.red(pixel).toFloat()
                val green = Color.green(pixel).toFloat()
                val blue = Color.blue(pixel).toFloat()
                val luma = (0.2126f * red + 0.7152f * green + 0.0722f * blue) / 255f
                val shadow = ((0.68f - luma) / 0.68f).coerceIn(0f, 1f)
                val highlight = ((luma - 0.32f) / 0.68f).coerceIn(0f, 1f)
                val shadowMask = shadow * shadow * (3f - 2f * shadow)
                val highlightMask = highlight * highlight * (3f - 2f * highlight)
                val shadowAmount = intensity * shadowMask * 0.13f
                val highlightAmount = intensity * highlightMask * 0.12f
                val rShift = if (reverse) 12f else -7f
                val gShift = if (reverse) -2f else 2f
                val bShift = if (reverse) -8f else 12f
                val outR = red + (rShift * shadowAmount) + (if (reverse) -rShift else -rShift) * highlightAmount
                val outG = green + gShift * (shadowAmount - highlightAmount)
                val outB = blue + bShift * shadowAmount - bShift * highlightAmount
                row[x] = Color.argb(alpha,
                    outR.toInt().coerceIn(0, 255),
                    outG.toInt().coerceIn(0, 255),
                    outB.toInt().coerceIn(0, 255))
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
