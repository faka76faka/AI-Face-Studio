package com.example.aifacestudio
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
private const val TRANSFORM_PIXEL_LIMIT = 16_000_000L
internal fun applyPhotoTransform(source: Bitmap, rotationDegrees: Float, straightenDegrees: Float, flipHorizontal: Boolean, flipVertical: Boolean, cropAspectRatio: Float, cropZoom: Float, cropOffsetX: Float, cropOffsetY: Float, checkCancelled: () -> Unit = {}): Bitmap {
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
    val rotation = rotationDegrees.takeIf { it.isFinite() }?.coerceIn(-180f, 180f) ?: 0f
    val straighten = straightenDegrees.takeIf { it.isFinite() }?.coerceIn(-15f, 15f) ?: 0f
    val angle = (rotation + straighten).let { ((it % 360f) + 360f) % 360f }
    val ratio = cropAspectRatio.takeIf { it.isFinite() && it > 0.05f }?.coerceIn(0.2f, 5f) ?: 0f
    val zoom = cropZoom.takeIf { it.isFinite() }?.coerceIn(1f, 3f) ?: 1f
    val ox = cropOffsetX.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val oy = cropOffsetY.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val needsRotation = abs(angle) > 0.01f
    val needsCrop = zoom > 1.001f || ratio > 0f || abs(ox) > 0.001f || abs(oy) > 0.001f
    if (!needsRotation && !flipHorizontal && !flipVertical && !needsCrop) return source
    checkCancelled()
    var rotated: Bitmap = source
    var ownsRotated = false
    try {
        if (!needsRotation && (flipHorizontal || flipVertical)) {
            val width = source.width
            val height = source.height
            // A full-frame input and output IntArray doubled peak memory for a
            // simple mirror operation. Keep only two scanlines so 16MP photos
            // remain practical on mid-range phones and tablets.
            val output = try {
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                return source
            }
            try {
                val sourceRow = IntArray(width)
                val outputRow = IntArray(width)
                for (y in 0 until height) {
                    if ((y and 15) == 0) checkCancelled()
                    val sourceY = if (flipVertical) height - 1 - y else y
                    source.getPixels(sourceRow, 0, width, 0, sourceY, width, 1)
                    if (flipHorizontal) {
                        for (x in 0 until width) outputRow[x] = sourceRow[width - 1 - x]
                        output.setPixels(outputRow, 0, width, 0, y, width, 1)
                    } else {
                        output.setPixels(sourceRow, 0, width, 0, y, width, 1)
                    }
                }
                checkCancelled()
                rotated = output
                ownsRotated = true
            } catch (error: Throwable) {
                if (!output.isRecycled) output.recycle()
                throw error
            }
        } else if (needsRotation) {
            val radians = Math.toRadians(angle.toDouble())
            val c = abs(cos(radians)).toFloat()
            val sn = abs(sin(radians)).toFloat()
            val rawWidth = ceil(source.width * c + source.height * sn).toInt().coerceAtLeast(1)
            val rawHeight = ceil(source.width * sn + source.height * c).toInt().coerceAtLeast(1)
            val area = rawWidth.toLong() * rawHeight.toLong()
            val scale = if (area > TRANSFORM_PIXEL_LIMIT) sqrt(TRANSFORM_PIXEL_LIMIT.toDouble() / area).toFloat() else 1f
            val output = try {
                Bitmap.createBitmap((rawWidth * scale).toInt().coerceAtLeast(1), (rawHeight * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                return source
            }
            try {
                val canvas = Canvas(output)
                canvas.translate(output.width / 2f, output.height / 2f)
                canvas.scale(scale * if (flipHorizontal) -1f else 1f, scale * if (flipVertical) -1f else 1f)
                canvas.rotate(angle)
                canvas.translate(-source.width / 2f, -source.height / 2f)
                canvas.drawBitmap(source, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                checkCancelled()
                rotated = output
                ownsRotated = true
            } catch (error: Throwable) {
                if (!output.isRecycled) output.recycle()
                throw error
            }
        }
        val width = rotated.width
        val height = rotated.height
        var cropWidth = width.toFloat() / zoom
        var cropHeight = height.toFloat() / zoom
        if (ratio > 0f) { if (cropWidth / cropHeight > ratio) cropWidth = cropHeight * ratio else cropHeight = cropWidth / ratio }
        cropWidth = cropWidth.coerceIn(1f, width.toFloat())
        cropHeight = cropHeight.coerceIn(1f, height.toFloat())
        val maxLeft = (width - cropWidth).coerceAtLeast(0f)
        val maxTop = (height - cropHeight).coerceAtLeast(0f)
        val left = (maxLeft * (0.5f + ox * 0.5f)).coerceIn(0f, maxLeft)
        val top = (maxTop * (0.5f + oy * 0.5f)).coerceIn(0f, maxTop)
        val x = left.toInt().coerceIn(0, width - 1)
        val y = top.toInt().coerceIn(0, height - 1)
        val right = ceil(left + cropWidth).toInt().coerceIn(x + 1, width)
        val bottom = ceil(top + cropHeight).toInt().coerceIn(y + 1, height)
        if (x == 0 && y == 0 && right == width && bottom == height) return rotated
        checkCancelled()
        val cropped = try {
            Bitmap.createBitmap(rotated, x, y, right - x, bottom - y)
        } catch (_: OutOfMemoryError) {
            // Cropping is optional if the device is out of memory. Preserve
            // any already-rendered rotation/flip instead of crashing or
            // recycling the only valid transformed bitmap.
            ownsRotated = false
            return rotated
        }
        if (ownsRotated && rotated !== cropped && !rotated.isRecycled) rotated.recycle()
        ownsRotated = false
        return cropped
    } catch (error: Throwable) {
        if (ownsRotated && rotated !== source && !rotated.isRecycled) rotated.recycle()
        throw error
    }
}
