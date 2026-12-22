package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Local hair-density brush. It gently deepens sparse-looking strands while
 * protecting bright strand highlights and every pixel outside the hair mask.
 */
internal fun hairDensityStroke(
    source: Bitmap,
    categories: ByteArray,
    maskWidth: Int,
    maskHeight: Int,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled || source.width < 2 || source.height < 2 ||
        maskWidth <= 0 || maskHeight <= 0 ||
        categories.size.toLong() < maskWidth.toLong() * maskHeight.toLong() ||
        points.isEmpty() || !radius.isFinite() || !strength.isFinite() ||
        points.any { !it.x.isFinite() || !it.y.isFinite() }) return source

    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0.001f) return source
    val width = source.width
    val height = source.height
    val brushRadius = radius.coerceIn(2f, min(width, height).toFloat())
    val safePoints = if (points.size <= 4096) {
        points.map { Offset(it.x.coerceIn(0f, (width - 1).toFloat()), it.y.coerceIn(0f, (height - 1).toFloat())) }
    } else {
        val reduced = ArrayList<Offset>(4096)
        val stride = ceil((points.size - 1).toDouble() / 4095.0).toInt().coerceAtLeast(1)
        for (index in points.indices step stride) {
            if (reduced.size == 4095) break
            val point = points[index]
            reduced.add(Offset(point.x.coerceIn(0f, (width - 1).toFloat()), point.y.coerceIn(0f, (height - 1).toFloat())))
        }
        val last = points.last()
        reduced.add(Offset(last.x.coerceIn(0f, (width - 1).toFloat()), last.y.coerceIn(0f, (height - 1).toFloat())))
        reduced
    }
    val centers = ArrayList<Offset>(min(4096, safePoints.size * 2))
    centers.add(safePoints.first())
    for (index in 1 until safePoints.size) {
        if ((index and 63) == 0) checkCancelled()
        val from = safePoints[index - 1]
        val to = safePoints[index]
        val distance = kotlin.math.hypot((to.x - from.x).toDouble(), (to.y - from.y).toDouble())
        val required = ceil(distance / (brushRadius * 0.30f).coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        if (required > 4096 - centers.size) throw IllegalArgumentException("Слишком длинный мазок плотности. Разделите его на несколько коротких движений.")
        for (step in 1..required) {
            val t = step.toFloat() / required
            centers.add(Offset(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t))
        }
    }

    val pad = ceil(brushRadius.toDouble()).toInt() + 1
    val left = max(0, (centers.minOf { it.x } - pad).toInt())
    val right = min(width - 1, (centers.maxOf { it.x } + pad).toInt())
    val top = max(0, (centers.minOf { it.y } - pad).toInt())
    val bottom = min(height - 1, (centers.maxOf { it.y } + pad).toInt())
    if (left > right || top > bottom) return source
    val regionWidth = right - left + 1
    val regionHeight = bottom - top + 1
    val area = regionWidth.toLong() * regionHeight.toLong()
    if (area <= 0L || area > 8_000_000L) throw IllegalArgumentException("Область кисти слишком большая. Используйте несколько коротких мазков.")
    val size = area.toInt()
    val coverage = ByteArray(size)
    val radiusSquared = brushRadius * brushRadius
    val feather = (brushRadius * 0.36f).coerceAtLeast(1f)
    for (center in centers) {
        checkCancelled()
        val x0 = max(left, (center.x - brushRadius).toInt())
        val x1 = min(right, (center.x + brushRadius).toInt())
        val y0 = max(top, (center.y - brushRadius).toInt())
        val y1 = min(bottom, (center.y + brushRadius).toInt())
        for (y in y0..y1) {
            if (((y - y0) and 7) == 0) checkCancelled()
            for (x in x0..x1) {
                if (((x - x0) and 255) == 0) checkCancelled()
                val dx = x - center.x
                val dy = y - center.y
                val distanceSquared = dx * dx + dy * dy
                if (distanceSquared >= radiusSquared) continue
                val distance = sqrt(distanceSquared)
                val t = ((brushRadius - distance) / feather).coerceIn(0f, 1f)
                val alpha = t * t * (3f - 2f * t) * amount
                val index = (y - top) * regionWidth + x - left
                val previous = (coverage[index].toInt() and 0xFF) / 255f
                coverage[index] = ((1f - (1f - previous) * (1f - alpha)) * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
    }

    val maskX = IntArray(regionWidth) { i ->
        ((left + i).toLong() * maskWidth / width).toInt().coerceIn(0, maskWidth - 1)
    }
    val maskY = IntArray(regionHeight) { i ->
        ((top + i).toLong() * maskHeight / height).toInt().coerceIn(0, maskHeight - 1)
    }
    // Precompute bilinear coordinates independently along each axis. The
    // feather map covers the whole brush region, so per-pixel coordinate math
    // would otherwise repeat millions of identical scale/clamp operations.
    val maskX0 = IntArray(regionWidth)
    val maskX1 = IntArray(regionWidth)
    val maskFx = FloatArray(regionWidth)
    for (x in 0 until regionWidth) {
        val position = ((left + x + 0.5f) * maskWidth / width - 0.5f).coerceIn(0f, (maskWidth - 1).toFloat())
        val lower = kotlin.math.floor(position).toInt()
        maskX0[x] = lower
        maskX1[x] = min(maskWidth - 1, lower + 1)
        maskFx[x] = position - lower
    }
    val maskY0 = IntArray(regionHeight)
    val maskY1 = IntArray(regionHeight)
    val maskFy = FloatArray(regionHeight)
    for (y in 0 until regionHeight) {
        val position = ((top + y + 0.5f) * maskHeight / height - 0.5f).coerceIn(0f, (maskHeight - 1).toFloat())
        val lower = kotlin.math.floor(position).toInt()
        maskY0[y] = lower
        maskY1[y] = min(maskHeight - 1, lower + 1)
        maskFy[y] = position - lower
    }
    // Build a feathered *inside-only* hair coverage map. The nearest mask
    // cell decides whether a photo pixel belongs to hair at all; bilinear
    // neighbours only soften the transition for pixels already inside that
    // category. This avoids painting into skin/background while reducing the
    // hard stair-step edge produced by nearest-neighbour mask expansion.
    val hair = ByteArray(size)
    for (y in 0 until regionHeight) {
        if ((y and 7) == 0) checkCancelled()
        val y0 = maskY0[y]
        val y1 = maskY1[y]
        val fy = maskFy[y]
        val inverseFy = 1f - fy
        val nearestY = maskY[y]
        for (x in 0 until regionWidth) {
            if ((x and 255) == 0) checkCancelled()
            val x0 = maskX0[x]
            val x1 = maskX1[x]
            val fx = maskFx[x]
            val inverseFx = 1f - fx
            val nearestX = maskX[x]
            if ((categories[nearestY * maskWidth + nearestX].toInt() and 0xFF) != 1) continue
            val topLeft = if ((categories[y0 * maskWidth + x0].toInt() and 0xFF) == 1) 1f else 0f
            val topRight = if ((categories[y0 * maskWidth + x1].toInt() and 0xFF) == 1) 1f else 0f
            val bottomLeft = if ((categories[y1 * maskWidth + x0].toInt() and 0xFF) == 1) 1f else 0f
            val bottomRight = if ((categories[y1 * maskWidth + x1].toInt() and 0xFF) == 1) 1f else 0f
            val topCoverage = topLeft * inverseFx + topRight * fx
            val bottomCoverage = bottomLeft * inverseFx + bottomRight * fx
            val bilinear = (topCoverage * inverseFy + bottomCoverage * fy).coerceIn(0f, 1f)
            // Smoothstep removes a visible linear ramp at the segmentation edge.
            hair[y * regionWidth + x] = (bilinear * bilinear * (3f - 2f * bilinear) * 255f).toInt().coerceIn(0, 255).toByte()
        }
    }

    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true)
            ?: return source
    } catch (_: OutOfMemoryError) {
        // Leave the original photo untouched if the full-size output cannot
        // be allocated on a memory-constrained device.
        return source
    }
    var keepOutput = false
    try {
        // Keep a three-row source window and advance it by one row. The old
        // implementation fetched current/above/below rows separately for every
        // scanline (three bitmap reads per row); this reads only one new row
        // after the initial window while retaining the untouched source pixels.
        var aboveRow = IntArray(regionWidth)
        var currentRow = IntArray(regionWidth)
        var belowRow = IntArray(regionWidth)
        val outputRow = IntArray(regionWidth)
        source.getPixels(aboveRow, 0, regionWidth, left, (top - 1).coerceAtLeast(0), regionWidth, 1)
        source.getPixels(currentRow, 0, regionWidth, left, top, regionWidth, 1)
        source.getPixels(belowRow, 0, regionWidth, left, (top + 1).coerceAtMost(height - 1), regionWidth, 1)
        for (y in 0 until regionHeight) {
            if ((y and 3) == 0) checkCancelled()
            for (x in 0 until regionWidth) {
                val index = y * regionWidth + x
                val pixel = currentRow[x]
                outputRow[x] = pixel
                val alpha = (coverage[index].toInt() and 0xFF) / 255f
                val hairCoverage = (hair[index].toInt() and 0xFF) / 255f
                if (alpha <= 0.001f || hairCoverage <= 0.001f) continue
                val r = Color.red(pixel).toFloat()
                val g = Color.green(pixel).toFloat()
                val b = Color.blue(pixel).toFloat()
                val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
                // Preserve bright strand reflections and deepen darker ridges
                // slightly more than adjacent highlights to avoid a flat tint.
                val leftPixel = currentRow[(x - 1).coerceAtLeast(0)]
                val rightPixel = currentRow[(x + 1).coerceAtMost(regionWidth - 1)]
                val leftLuma = (0.2126f * Color.red(leftPixel) + 0.7152f * Color.green(leftPixel) + 0.0722f * Color.blue(leftPixel)) / 255f
                val rightLuma = (0.2126f * Color.red(rightPixel) + 0.7152f * Color.green(rightPixel) + 0.0722f * Color.blue(rightPixel)) / 255f
                val above = aboveRow[x]
                val below = belowRow[x]
                val verticalMean = (0.2126f * (Color.red(above) + Color.red(below)) + 0.7152f * (Color.green(above) + Color.green(below)) + 0.0722f * (Color.blue(above) + Color.blue(below))) / 510f
                val localMean = (verticalMean + (leftLuma + rightLuma) * 0.5f) * 0.5f
                val ridgeDepth = ((localMean - luma) / 0.22f).coerceIn(0f, 1f)
                val highlightProtection = (luma * luma * 0.62f).coerceIn(0f, 0.62f)
                val effective = alpha * hairCoverage * (1f - highlightProtection)
                val strandGain = 0.15f + ridgeDepth * 0.09f
                val gain = (1f - effective * strandGain).coerceIn(0.76f, 1f)
                outputRow[x] = Color.argb(Color.alpha(pixel),
                    (r * gain).toInt().coerceIn(0, 255),
                    (g * gain).toInt().coerceIn(0, 255),
                    (b * gain).toInt().coerceIn(0, 255))
            }
            output.setPixels(outputRow, 0, regionWidth, left, top + y, regionWidth, 1)
            if (y + 1 < regionHeight) {
                val recycledRow = aboveRow
                aboveRow = currentRow
                currentRow = belowRow
                belowRow = recycledRow
                val nextPhotoY = top + y + 2
                source.getPixels(belowRow, 0, regionWidth, left, nextPhotoY.coerceAtMost(height - 1), regionWidth, 1)
            }
        }
        checkCancelled()
        keepOutput = true
        return output
    } finally {
        if (!keepOutput && !output.isRecycled) output.recycle()
    }
}
