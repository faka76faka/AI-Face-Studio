package com.example.aifacestudio

import kotlin.math.ceil
import kotlin.math.floor

/**
 * Fast per-scanline clipping for a face oval. Pixel centers are tested against
 * the polygon once while building the spans, keeping the full-resolution render
 * loop inexpensive.
 */
internal data class PolygonScanlineBounds(
    val top: Int,
    val left: IntArray,
    val right: IntArray
) {
    fun contains(x: Int, y: Int): Boolean {
        val row = y - top
        return row in left.indices && left[row] >= 0 && x in left[row]..right[row]
    }
}

internal fun createPolygonScanlineBounds(
    points: List<Pair<Float, Float>>,
    top: Int,
    bottom: Int,
    width: Int
): PolygonScanlineBounds? {
    if (points.size < 3 || top < 0 || bottom < top || width <= 0) return null
    if (points.any { !it.first.isFinite() || !it.second.isFinite() }) return null

    val left = IntArray(bottom - top + 1) { -1 }
    val right = IntArray(bottom - top + 1) { -1 }
    var populatedRows = 0

    for (y in top..bottom) {
        val scanY = y + 0.5f
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        for (index in points.indices) {
            val a = points[index]
            val b = points[(index + 1) % points.size]
            val crosses = (a.second <= scanY && b.second > scanY) ||
                (b.second <= scanY && a.second > scanY)
            if (!crosses) continue
            val t = (scanY - a.second) / (b.second - a.second)
            val intersectionX = a.first + (b.first - a.first) * t
            minX = minOf(minX, intersectionX)
            maxX = maxOf(maxX, intersectionX)
        }
        if (!minX.isFinite() || !maxX.isFinite()) continue
        val firstPixel = ceil(minX - 0.5f).toInt().coerceIn(0, width - 1)
        val lastPixel = floor(maxX - 0.5f).toInt().coerceIn(0, width - 1)
        if (firstPixel > lastPixel) continue
        left[y - top] = firstPixel
        right[y - top] = lastPixel
        populatedRows++
    }
    return if (populatedRows > 0) PolygonScanlineBounds(top, left, right) else null
}

/**
 * Soft elliptical coverage centered just below an eye landmark. The caller
 * combines both eyes with max(), so each side remains independent.
 */
internal fun underEyeCoverage(
    x: Float,
    y: Float,
    eyeX: Float,
    eyeY: Float,
    faceWidth: Float,
    faceHeight: Float
): Float {
    if (!x.isFinite() || !y.isFinite() || !eyeX.isFinite() || !eyeY.isFinite() ||
        !faceWidth.isFinite() || !faceHeight.isFinite() || faceWidth <= 0f || faceHeight <= 0f
    ) return 0f

    val radiusX = (faceWidth * 0.13f).coerceAtLeast(3f)
    val radiusY = (faceHeight * 0.065f).coerceAtLeast(3f)
    val centerY = eyeY + faceHeight * 0.075f
    val nx = (x - eyeX) / radiusX
    val ny = (y - centerY) / radiusY
    val distanceSquared = nx * nx + ny * ny
    if (!distanceSquared.isFinite() || distanceSquared >= 1f) return 0f
    val falloff = 1f - distanceSquared
    return (falloff * falloff).coerceIn(0f, 1f)
}
