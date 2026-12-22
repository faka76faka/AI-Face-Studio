package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val MAX_LIQUIFY_CENTERS = 2048
private const val MAX_LIQUIFY_REGION_PIXELS = 2_500_000L
private const val MAX_LIQUIFY_PATCH_PIXELS = 4_000_000L
private const val MAX_BRUSH_CENTERS = 4096
private const val MAX_BRUSH_REGION_PIXELS = 2_500_000L
private const val MAX_HAIR_FINISH_REGION_PIXELS = 8_000_000L
/** Keep pointer work bounded and preserve both ends of long gestures before rasterization. */
private fun clampBrushPoints(points: List<Offset>, width: Int, height: Int): List<Offset> {
    if (points.isEmpty()) return emptyList()
    val count = min(points.size, MAX_BRUSH_CENTERS)
    return List(count) { index ->
        // Even sampling retains the stroke's start and final finger position while
        // preventing a long Compose pointer history from creating huge temporary lists.
        val sourceIndex = if (count == 1) 0 else
            (index.toLong() * (points.size - 1) / (count - 1)).toInt()
        val point = points[sourceIndex]
        Offset(
            point.x.coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat()),
            point.y.coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())
        )
    }
}


/**
 * Expand a low-resolution face confidence mask over a bounded photo region.
 * Axis coordinates are computed once, then reused for every pixel.
 */
private fun expandFaceMaskCoverage(
    mask: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
    photoWidth: Int,
    photoHeight: Int,
    left: Int,
    top: Int,
    regionWidth: Int,
    regionHeight: Int,
    checkCancelled: () -> Unit
): ByteArray {
    val coverage = ByteArray(regionWidth * regionHeight)
    val x0 = IntArray(regionWidth)
    val x1 = IntArray(regionWidth)
    val tx = FloatArray(regionWidth)
    for (x in 0 until regionWidth) {
        val position = ((left + x + 0.5f) * maskWidth / photoWidth - 0.5f)
            .coerceIn(0f, (maskWidth - 1).toFloat())
        val lower = kotlin.math.floor(position).toInt()
        x0[x] = lower
        x1[x] = min(maskWidth - 1, lower + 1)
        tx[x] = position - lower
    }
    val y0 = IntArray(regionHeight)
    val y1 = IntArray(regionHeight)
    val ty = FloatArray(regionHeight)
    for (y in 0 until regionHeight) {
        val position = ((top + y + 0.5f) * maskHeight / photoHeight - 0.5f)
            .coerceIn(0f, (maskHeight - 1).toFloat())
        val lower = kotlin.math.floor(position).toInt()
        y0[y] = lower
        y1[y] = min(maskHeight - 1, lower + 1)
        ty[y] = position - lower
    }
    for (y in 0 until regionHeight) {
        checkCancelled()
        val row0 = y0[y] * maskWidth
        val row1 = y1[y] * maskWidth
        val fy = ty[y]
        val inverseFy = 1f - fy
        for (x in 0 until regionWidth) {
            val fx = tx[x]
            val inverseFx = 1f - fx
            val a = mask[row0 + x0[x]]
            val b = mask[row0 + x1[x]]
            val c = mask[row1 + x0[x]]
            val d = mask[row1 + x1[x]]
            val va = if (a.isFinite()) a.coerceIn(0f, 1f) else 0f
            val vb = if (b.isFinite()) b.coerceIn(0f, 1f) else 0f
            val vc = if (c.isFinite()) c.coerceIn(0f, 1f) else 0f
            val vd = if (d.isFinite()) d.coerceIn(0f, 1f) else 0f
            val upper = va * inverseFx + vb * fx
            val lower = vc * inverseFx + vd * fx
            val value = (upper * inverseFy + lower * fy).coerceIn(0f, 1f)
            coverage[y * regionWidth + x] = (value * 255f).toInt().coerceIn(0, 255).toByte()
        }
    }
    return coverage
}

/**
 * Preserve high-frequency skin detail during smoothing.
 * Flat areas can be softened more, while pores, freckles and sharp facial edges
 * receive a progressively lighter blend. Invalid contrast fails closed.
 */
internal fun skinSmoothingDetailProtection(localContrast: Float): Float {
    if (!localContrast.isFinite()) return 0f
    val safeContrast = localContrast.coerceAtLeast(0f)
    return (1f / (1f + safeContrast / 32f)).coerceIn(0.25f, 1f)
}

/** Local edge-aware skin texture smoothing brush, constrained to the detected face mask. */
internal fun smoothSkinStroke(
    source: Bitmap,
    faceMask: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled) return source
    val w = source.width
    val h = source.height
    if (w < 3 || h < 3 || faceMask.isEmpty() || maskWidth <= 0 || maskHeight <= 0 ||
        faceMask.size.toLong() < maskWidth.toLong() * maskHeight.toLong() ||
        points.isEmpty() || !radius.isFinite() || !strength.isFinite() ||
        points.any { !it.x.isFinite() || !it.y.isFinite() }) return source
    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0f) return source
    val r = radius.coerceIn(3f, 100f)
    val safe = clampBrushPoints(points, w, h)
    val centers = ArrayList<Offset>()
    centers.add(safe.first())
    for (index in 1 until safe.size) {
        if (index % 64 == 0) checkCancelled()
        val a = safe[index - 1]
        val z = safe[index]
        val distance = kotlin.math.hypot(z.x - a.x, z.y - a.y)
        val steps = kotlin.math.ceil(distance / (r * 0.30f).coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        if (steps > MAX_BRUSH_CENTERS - centers.size) {
            throw IllegalArgumentException("Слишком длинный мазок. Разделите сглаживание на несколько движений.")
        }
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            centers.add(Offset(a.x + (z.x - a.x) * t, a.y + (z.y - a.y) * t))
        }
    }
    val pad = kotlin.math.ceil(r.toDouble()).toInt() + 2
    val left = max(0, (centers.minOf { it.x } - pad).toInt())
    val right = min(w - 1, (centers.maxOf { it.x } + pad).toInt())
    val top = max(0, (centers.minOf { it.y } - pad).toInt())
    val bottom = min(h - 1, (centers.maxOf { it.y } + pad).toInt())
    val rw = right - left + 1
    val rh = bottom - top + 1
    val area = rw.toLong() * rh.toLong()
    if (area <= 0L || area > MAX_BRUSH_REGION_PIXELS) {
        throw IllegalArgumentException("Область сглаживания слишком большая. Используйте несколько коротких мазков.")
    }
    val brush = ByteArray(area.toInt())
    val radiusSquared = r * r
    val featherWidth = (r * 0.32f).coerceAtLeast(1f)
    for (center in centers) {
        checkCancelled()
        val x0 = max(left, (center.x - r).toInt())
        val x1 = min(right, (center.x + r).toInt())
        val y0 = max(top, (center.y - r).toInt())
        val y1 = min(bottom, (center.y + r).toInt())
        for (y in y0..y1) {
            if ((y - y0) % 8 == 0) checkCancelled()
            for (x in x0..x1) {
                if ((x - x0) % 256 == 0) checkCancelled()
                val dx = x - center.x
                val dy = y - center.y
                val d2 = dx * dx + dy * dy
                if (d2 >= radiusSquared) continue
                val t = ((r - sqrt(d2)) / featherWidth).coerceIn(0f, 1f)
                val alpha = t * t * (3f - 2f * t) * amount
                val index = (y - top) * rw + x - left
                val previous = (brush[index].toInt() and 0xFF) / 255f
                brush[index] = ((1f - (1f - previous) * (1f - alpha)) * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
    }
    val original = IntArray(area.toInt())
    source.getPixels(original, 0, rw, left, top, rw, rh)
    val face = expandFaceMaskCoverage(faceMask, maskWidth, maskHeight, w, h, left, top, rw, rh, checkCancelled)
    val out = try {
        source.copy(Bitmap.Config.ARGB_8888, true)
            ?: return source
    } catch (_: OutOfMemoryError) {
        // Keep the original photo intact if the device cannot allocate the
        // full-resolution working bitmap for this local brush stroke.
        return source
    }
    try {
        val row = IntArray(rw)
        for (y in 0 until rh) {
            if (y % 4 == 0) checkCancelled()
            for (x in 0 until rw) {
                if (x % 256 == 0) checkCancelled()
                val index = y * rw + x
                val center = original[index]
                val alpha = (brush[index].toInt() and 0xFF) / 255f
                val faceCenterCoverage = (face[index].toInt() and 0xFF) / 255f
                if (alpha <= 0f || faceCenterCoverage <= 0f) {
                    row[x] = center
                    continue
                }
                val cr = Color.red(center).toFloat()
                val cg = Color.green(center).toFloat()
                val cb = Color.blue(center).toFloat()
                // Smooth luminance rather than averaging RGB channels independently.
                // This keeps local skin hue and chroma stable, avoiding the washed-out
                // patches that a conventional blur can create around freckles and blush.
                var smoothLuma = 0f
                var total = 0f
                var weightedDetail = 0f
                val centerLuma = 0.299f * cr + 0.587f * cg + 0.114f * cb
                for (oy in -1..1) for (ox in -1..1) {
                    val nx = x + ox
                    val ny = y + oy
                    if (nx !in 0 until rw || ny !in 0 until rh) continue
                    val ni = ny * rw + nx
                    val coverage = (face[ni].toInt() and 0xFF) / 255f
                    if (coverage <= 0f) continue
                    val sample = original[ni]
                    val sr = Color.red(sample).toFloat()
                    val sg = Color.green(sample).toFloat()
                    val sb = Color.blue(sample).toFloat()
                    val sampleLuma = 0.299f * sr + 0.587f * sg + 0.114f * sb
                    val lumaDifference = sampleLuma - centerLuma
                    val spatial = if (ox == 0 && oy == 0) 4f else if (ox == 0 || oy == 0) 2f else 1f
                    val weight = spatial * coverage.coerceIn(0f, 1f) / (1f + lumaDifference * lumaDifference / 500f)
                    smoothLuma += sampleLuma * weight
                    weightedDetail += kotlin.math.abs(lumaDifference) * weight
                    total += weight
                }
                if (total <= 0f) row[x] = center else {
                    // Reduce smoothing around pores, freckles and crisp facial edges.
                    // The protection is calculated from the same bilateral samples,
                    // so no extra image pass or full-resolution buffer is required.
                    val localContrast = weightedDetail / total
                    val detailProtection = skinSmoothingDetailProtection(localContrast)
                    val blend = alpha * faceCenterCoverage * 0.30f * detailProtection
                    val delta = (smoothLuma / total - centerLuma) * blend
                    row[x] = Color.argb(255,
                        (cr + delta).toInt().coerceIn(0, 255),
                        (cg + delta).toInt().coerceIn(0, 255),
                        (cb + delta).toInt().coerceIn(0, 255))
                }
            }
            out.setPixels(row, 0, rw, left, top + y, rw, 1)
        }
        return out
    } catch (error: Throwable) {
        if (!out.isRecycled) out.recycle()
        throw error
    }
}

/** Selective redness reduction brush, limited to detected facial skin. */
internal fun reduceSkinRednessStroke(
    source: Bitmap,
    faceMask: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled || source.width < 1 || source.height < 1 ||
        faceMask.isEmpty() || maskWidth <= 0 || maskHeight <= 0 ||
        faceMask.size.toLong() < maskWidth.toLong() * maskHeight.toLong() ||
        points.isEmpty() || !radius.isFinite() || !strength.isFinite() ||
        points.any { !it.x.isFinite() || !it.y.isFinite() }) return source
    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0f) return source
    val w = source.width; val h = source.height
    val r = radius.coerceIn(2f, min(w, h).toFloat())
    val safe = clampBrushPoints(points, w, h)
    val centers = ArrayList<Offset>()
    centers.add(safe.first())
    for (i in 1 until safe.size) {
        if (i % 64 == 0) checkCancelled()
        val a = safe[i - 1]; val b = safe[i]
        val distance = kotlin.math.hypot(b.x - a.x, b.y - a.y)
        val steps = kotlin.math.ceil(distance / (r * 0.30f).coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        if (steps > MAX_BRUSH_CENTERS - centers.size) {
            throw IllegalArgumentException("Слишком длинный мазок коррекции покраснения. Разделите его на несколько движений.")
        }
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            centers.add(Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
        }
    }
    val pad = kotlin.math.ceil(r.toDouble()).toInt() + 1
    val left = max(0, (centers.minOf { it.x } - pad).toInt())
    val right = min(w - 1, (centers.maxOf { it.x } + pad).toInt())
    val top = max(0, (centers.minOf { it.y } - pad).toInt())
    val bottom = min(h - 1, (centers.maxOf { it.y } + pad).toInt())
    val rw = right - left + 1; val rh = bottom - top + 1
    val area = rw.toLong() * rh.toLong()
    if (area <= 0L || area > MAX_BRUSH_REGION_PIXELS) {
        throw IllegalArgumentException("Область коррекции слишком большая. Уменьшите кисть.")
    }
    val size = area.toInt()
    val coverage = ByteArray(size)
    val radiusSquared = r * r
    val feather = (r * 0.36f).coerceAtLeast(1f)
    for (center in centers) {
        checkCancelled()
        val x0 = max(left, (center.x - r).toInt()); val x1 = min(right, (center.x + r).toInt())
        val y0 = max(top, (center.y - r).toInt()); val y1 = min(bottom, (center.y + r).toInt())
        for (y in y0..y1) {
            if ((y - y0) % 8 == 0) checkCancelled()
            for (x in x0..x1) {
                val dx = x - center.x; val dy = y - center.y
                val d2 = dx * dx + dy * dy
                if (d2 >= radiusSquared) continue
                val t = ((r - sqrt(d2)) / feather).coerceIn(0f, 1f)
                val a = t * t * (3f - 2f * t) * amount
                val index = (y - top) * rw + x - left
                val previous = (coverage[index].toInt() and 0xFF) / 255f
                coverage[index] = ((1f - (1f - previous) * (1f - a)) * 255f).toInt().coerceIn(0,255).toByte()
            }
        }
    }
    val pixels = IntArray(size)
    source.getPixels(pixels, 0, rw, left, top, rw, rh)
    val face = expandFaceMaskCoverage(faceMask, maskWidth, maskHeight, w, h, left, top, rw, rh, checkCancelled)
    val output = try { source.copy(Bitmap.Config.ARGB_8888, true) ?: return source }
    catch (_: OutOfMemoryError) { return source }
    try {
        val row = IntArray(rw)
        for (y in 0 until rh) {
            if (y % 4 == 0) checkCancelled()
            for (x in 0 until rw) {
                val index = y * rw + x
                val original = pixels[index]
                val brushAmount = (coverage[index].toInt() and 0xFF) / 255f
                val faceAmount = (face[index].toInt() and 0xFF) / 255f
                if (brushAmount <= 0f || faceAmount <= 0f) {
                    row[x] = original
                    continue
                }
                val red = Color.red(original).toFloat()
                val green = Color.green(original).toFloat()
                val blue = Color.blue(original).toFloat()
                val redExcess = (red - (green + blue) * 0.5f - 7f).coerceAtLeast(0f)
                val correction = min(redExcess * 0.28f, 30f) * brushAmount * faceAmount * 0.72f
                if (correction < 0.15f) {
                    row[x] = original
                } else {
                    // Reduce only excess red chroma, then compensate a little in G/B
                    // so perceived brightness does not collapse into a grey patch.
                    row[x] = Color.argb(Color.alpha(original),
                        (red - correction).toInt().coerceIn(0,255),
                        (green + correction * 0.28f).toInt().coerceIn(0,255),
                        (blue + correction * 0.20f).toInt().coerceIn(0,255))
                }
            }
            output.setPixels(row, 0, rw, left, top + y, rw, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

/** Local skin tone evening: bilateral color correction constrained to the face mask. */
internal fun evenSkinToneStroke(
    source: Bitmap,
    faceMask: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled || source.width < 5 || source.height < 5 ||
        faceMask.isEmpty() || maskWidth <= 0 || maskHeight <= 0 ||
        faceMask.size.toLong() < maskWidth.toLong() * maskHeight.toLong() ||
        points.isEmpty() || !radius.isFinite() || !strength.isFinite() ||
        points.any { !it.x.isFinite() || !it.y.isFinite() }) return source
    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0f) return source
    val w = source.width
    val h = source.height
    val r = radius.coerceIn(3f, min(w, h).toFloat())
    val safe = clampBrushPoints(points, w, h)
    val centers = ArrayList<Offset>()
    centers.add(safe.first())
    for (i in 1 until safe.size) {
        if (i % 64 == 0) checkCancelled()
        val a = safe[i - 1]
        val b = safe[i]
        val distance = kotlin.math.hypot(b.x - a.x, b.y - a.y)
        val steps = kotlin.math.ceil(distance / (r * 0.30f).coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        if (steps > MAX_BRUSH_CENTERS - centers.size) {
            throw IllegalArgumentException("Слишком длинный мазок выравнивания тона. Разделите его на несколько движений.")
        }
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            centers.add(Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
        }
    }
    val pad = kotlin.math.ceil(r.toDouble()).toInt() + 3
    val left = max(2, (centers.minOf { it.x } - pad).toInt())
    val right = min(w - 3, (centers.maxOf { it.x } + pad).toInt())
    val top = max(2, (centers.minOf { it.y } - pad).toInt())
    val bottom = min(h - 3, (centers.maxOf { it.y } + pad).toInt())
    val rw = right - left + 1
    val rh = bottom - top + 1
    val area = rw.toLong() * rh.toLong()
    if (area <= 0L || area > MAX_BRUSH_REGION_PIXELS) {
        throw IllegalArgumentException("Область выравнивания тона слишком большая. Уменьшите кисть.")
    }
    val size = area.toInt()
    val brush = ByteArray(size)
    val r2 = r * r
    val feather = (r * 0.35f).coerceAtLeast(1f)
    for (center in centers) {
        checkCancelled()
        val x0 = max(left, (center.x - r).toInt())
        val x1 = min(right, (center.x + r).toInt())
        val y0 = max(top, (center.y - r).toInt())
        val y1 = min(bottom, (center.y + r).toInt())
        for (y in y0..y1) {
            if ((y - y0) % 8 == 0) checkCancelled()
            for (x in x0..x1) {
                val dx = x - center.x
                val dy = y - center.y
                val d2 = dx * dx + dy * dy
                if (d2 >= r2) continue
                val t = ((r - sqrt(d2)) / feather).coerceIn(0f, 1f)
                val a = t * t * (3f - 2f * t) * amount
                val index = (y - top) * rw + x - left
                val previous = (brush[index].toInt() and 0xFF) / 255f
                brush[index] = ((1f - (1f - previous) * (1f - a)) * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
    }
    val pixels = IntArray(size)
    source.getPixels(pixels, 0, rw, left, top, rw, rh)
    val face = expandFaceMaskCoverage(faceMask, maskWidth, maskHeight, w, h, left, top, rw, rh, checkCancelled)
    val output = try { source.copy(Bitmap.Config.ARGB_8888, true) ?: return source }
    catch (_: OutOfMemoryError) { return source }
    try {
        val row = IntArray(rw)
        for (y in 0 until rh) {
            if (y % 3 == 0) checkCancelled()
            for (x in 0 until rw) {
                val index = y * rw + x
                val original = pixels[index]
                val paint = (brush[index].toInt() and 0xFF) / 255f
                val centerMask = (face[index].toInt() and 0xFF) / 255f
                if (paint <= 0f || centerMask < 0.15f) {
                    row[x] = original
                    continue
                }
                val cr = Color.red(original).toFloat()
                val cg = Color.green(original).toFloat()
                val cb = Color.blue(original).toFloat()
                val centerY = 0.299f * cr + 0.587f * cg + 0.114f * cb
                var sumR = 0f; var sumG = 0f; var sumB = 0f; var total = 0f
                for (oy in -2..2) for (ox in -2..2) {
                    val nx = x + ox
                    val ny = y + oy
                    if (nx !in 0 until rw || ny !in 0 until rh) continue
                    val ni = ny * rw + nx
                    val mask = (face[ni].toInt() and 0xFF) / 255f
                    if (mask < 0.15f) continue
                    val sample = pixels[ni]
                    val sr = Color.red(sample).toFloat()
                    val sg = Color.green(sample).toFloat()
                    val sb = Color.blue(sample).toFloat()
                    val sampleY = 0.299f * sr + 0.587f * sg + 0.114f * sb
                    val dy = sampleY - centerY
                    val spatial = 1f / (1f + ox * ox + oy * oy)
                    val edge = 1f / (1f + dy * dy / 324f)
                    val weight = spatial * edge * mask
                    sumR += sr * weight; sumG += sg * weight; sumB += sb * weight
                    total += weight
                }
                if (total <= 0f) {
                    row[x] = original
                } else {
                    // A restrained bilateral blend evens blotchy color without crossing
                    // strong edges or flattening the whole face into a plastic surface.
                    val blend = (paint * centerMask * 0.24f).coerceIn(0f, 0.24f)
                    val nr = cr + (sumR / total - cr) * blend
                    val ng = cg + (sumG / total - cg) * blend
                    val nb = cb + (sumB / total - cb) * blend
                    row[x] = Color.argb(Color.alpha(original), nr.toInt().coerceIn(0,255), ng.toInt().coerceIn(0,255), nb.toInt().coerceIn(0,255))
                }
            }
            output.setPixels(row, 0, rw, left, top + y, rw, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

/** Local dodge/burn brush constrained to the detected face mask. */
internal fun skinDodgeBurnStroke(
    source: Bitmap,
    faceMask: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    brighten: Boolean,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled || source.width < 1 || source.height < 1 ||
        faceMask.isEmpty() || maskWidth <= 0 || maskHeight <= 0 ||
        faceMask.size.toLong() < maskWidth.toLong() * maskHeight.toLong() ||
        points.isEmpty() || !radius.isFinite() || !strength.isFinite() ||
        points.any { !it.x.isFinite() || !it.y.isFinite() }) return source
    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0f) return source
    val w = source.width
    val h = source.height
    val r = radius.coerceIn(2f, min(w, h).toFloat())
    val safe = clampBrushPoints(points, w, h)
    val centers = ArrayList<Offset>()
    centers.add(safe.first())
    for (i in 1 until safe.size) {
        if (i % 64 == 0) checkCancelled()
        val a = safe[i - 1]
        val b = safe[i]
        val distance = kotlin.math.hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
        val stepCount = kotlin.math.ceil(distance / (r * 0.28f).coerceAtLeast(1f))
        if (!stepCount.isFinite() || stepCount > (MAX_BRUSH_CENTERS - centers.size).toDouble()) {
            throw IllegalArgumentException("Слишком длинный мазок. Разделите осветление или затемнение на несколько движений.")
        }
        val steps = stepCount.toInt().coerceAtLeast(1)
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            centers.add(Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
        }
    }
    val pad = kotlin.math.ceil(r.toDouble()).toInt() + 1
    val left = max(0, (centers.minOf { it.x } - pad).toInt())
    val right = min(w - 1, (centers.maxOf { it.x } + pad).toInt())
    val top = max(0, (centers.minOf { it.y } - pad).toInt())
    val bottom = min(h - 1, (centers.maxOf { it.y } + pad).toInt())
    val rw = right - left + 1
    val rh = bottom - top + 1
    val area = rw.toLong() * rh.toLong()
    if (area <= 0L || area > MAX_BRUSH_REGION_PIXELS) {
        throw IllegalArgumentException("Область кисти слишком большая. Уменьшите размер или разделите мазок.")
    }
    val size = area.toInt()
    val coverage = ByteArray(size)
    val feather = (r * 0.34f).coerceAtLeast(1f)
    val radiusSquared = r * r
    for (center in centers) {
        checkCancelled()
        val x0 = max(left, (center.x - r).toInt())
        val x1 = min(right, (center.x + r).toInt())
        val y0 = max(top, (center.y - r).toInt())
        val y1 = min(bottom, (center.y + r).toInt())
        for (y in y0..y1) {
            if ((y - y0) % 8 == 0) checkCancelled()
            for (x in x0..x1) {
                if ((x - x0) % 256 == 0) checkCancelled()
                val dx = x - center.x
                val dy = y - center.y
                val d2 = dx * dx + dy * dy
                if (d2 >= radiusSquared) continue
                val t = ((r - sqrt(d2)) / feather).coerceIn(0f, 1f)
                val alpha = t * t * (3f - 2f * t) * amount
                val index = (y - top) * rw + x - left
                val previous = (coverage[index].toInt() and 0xFF) / 255f
                coverage[index] = ((1f - (1f - previous) * (1f - alpha)) * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
    }
    val sourcePixels = IntArray(size)
    source.getPixels(sourcePixels, 0, rw, left, top, rw, rh)
    val faceCoverage = expandFaceMaskCoverage(faceMask, maskWidth, maskHeight, w, h, left, top, rw, rh, checkCancelled)
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val row = IntArray(rw)
        for (y in 0 until rh) {
            if (y % 4 == 0) checkCancelled()
            for (x in 0 until rw) {
                if (x % 256 == 0) checkCancelled()
                val index = y * rw + x
                val faceAmount = (faceCoverage[index].toInt() and 0xFF) / 255f
                val alpha = (coverage[index].toInt() and 0xFF) / 255f * faceAmount
                val color = sourcePixels[index]
                if (alpha <= 0f) {
                    row[x] = color
                    continue
                }
                val red = Color.red(color).toFloat()
                val green = Color.green(color).toFloat()
                val blue = Color.blue(color).toFloat()
                val luma = 0.299f * red + 0.587f * green + 0.114f * blue
                // Taper the adjustment near clipping limits and preserve hue by scaling RGB equally.
                val headroom = if (brighten) (1f - luma / 255f).coerceIn(0f, 1f) else (luma / 255f).coerceIn(0f, 1f)
                val delta = alpha * headroom * 0.24f
                val factor = if (brighten) 1f + delta else 1f - delta
                row[x] = Color.argb(255,
                    (red * factor).toInt().coerceIn(0, 255),
                    (green * factor).toInt().coerceIn(0, 255),
                    (blue * factor).toInt().coerceIn(0, 255))
            }
            output.setPixels(row, 0, rw, left, top + y, rw, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

/** Local texture recovery brush: restrained luminance-only sharpening inside the face mask. */
internal fun skinTextureStroke(
    source: Bitmap,
    faceMask: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled || source.width < 3 || source.height < 3 ||
        faceMask.isEmpty() || maskWidth <= 0 || maskHeight <= 0 ||
        faceMask.size.toLong() < maskWidth.toLong() * maskHeight.toLong() ||
        points.isEmpty() || !radius.isFinite() || !strength.isFinite() ||
        points.any { !it.x.isFinite() || !it.y.isFinite() }) return source
    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0f) return source
    val w = source.width
    val h = source.height
    val r = radius.coerceIn(2f, min(w, h).toFloat())
    val safe = clampBrushPoints(points, w, h)
    val centers = ArrayList<Offset>()
    centers.add(safe.first())
    for (i in 1 until safe.size) {
        if (i % 64 == 0) checkCancelled()
        val a = safe[i - 1]
        val b = safe[i]
        val distance = kotlin.math.hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
        val stepCount = kotlin.math.ceil(distance / (r * 0.28f).coerceAtLeast(1f))
        if (!stepCount.isFinite() || stepCount > (MAX_BRUSH_CENTERS - centers.size).toDouble()) {
            throw IllegalArgumentException("Слишком длинный мазок текстуры. Разделите его на несколько движений.")
        }
        val steps = stepCount.toInt().coerceAtLeast(1)
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            centers.add(Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
        }
    }
    val pad = kotlin.math.ceil(r.toDouble()).toInt() + 1
    val left = max(1, (centers.minOf { it.x } - pad).toInt())
    val right = min(w - 2, (centers.maxOf { it.x } + pad).toInt())
    val top = max(1, (centers.minOf { it.y } - pad).toInt())
    val bottom = min(h - 2, (centers.maxOf { it.y } + pad).toInt())
    val rw = right - left + 1
    val rh = bottom - top + 1
    val area = rw.toLong() * rh.toLong()
    if (area <= 0L || area > MAX_BRUSH_REGION_PIXELS) {
        throw IllegalArgumentException("Область восстановления текстуры слишком большая. Уменьшите кисть.")
    }
    val size = area.toInt()
    val coverage = ByteArray(size)
    val feather = (r * 0.34f).coerceAtLeast(1f)
    val radiusSquared = r * r
    for (center in centers) {
        checkCancelled()
        val x0 = max(left, (center.x - r).toInt())
        val x1 = min(right, (center.x + r).toInt())
        val y0 = max(top, (center.y - r).toInt())
        val y1 = min(bottom, (center.y + r).toInt())
        for (y in y0..y1) {
            if ((y - y0) % 8 == 0) checkCancelled()
            for (x in x0..x1) {
                if ((x - x0) % 256 == 0) checkCancelled()
                val dx = x - center.x
                val dy = y - center.y
                val d2 = dx * dx + dy * dy
                if (d2 >= radiusSquared) continue
                val t = ((r - sqrt(d2)) / feather).coerceIn(0f, 1f)
                val alpha = t * t * (3f - 2f * t) * amount
                val index = (y - top) * rw + x - left
                val previous = (coverage[index].toInt() and 0xFF) / 255f
                coverage[index] = ((1f - (1f - previous) * (1f - alpha)) * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
    }
    val sourcePixels = IntArray(size)
    source.getPixels(sourcePixels, 0, rw, left, top, rw, rh)
    val faceCoverage = expandFaceMaskCoverage(faceMask, maskWidth, maskHeight, w, h, left, top, rw, rh, checkCancelled)
    // Cache 8-bit luminance once for the neighbourhood pass. Without this,
    // each output pixel recalculates RGB-to-luma for up to nine overlapping
    // neighbours, repeating the same channel reads many times.
    val lumaMap = ByteArray(size)
    for (index in sourcePixels.indices) {
        if ((index and 4095) == 0) checkCancelled()
        val color = sourcePixels[index]
        val luma = 0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)
        lumaMap[index] = luma.toInt().coerceIn(0, 255).toByte()
    }
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val row = IntArray(rw)
        for (y in 0 until rh) {
            if (y % 4 == 0) checkCancelled()
            for (x in 0 until rw) {
                if (x % 256 == 0) checkCancelled()
                val index = y * rw + x
                val color = sourcePixels[index]
                val alpha = (coverage[index].toInt() and 0xFF) / 255f * ((faceCoverage[index].toInt() and 0xFF) / 255f)
                if (alpha <= 0f) {
                    row[x] = color
                    continue
                }
                val red = Color.red(color).toFloat()
                val green = Color.green(color).toFloat()
                val blue = Color.blue(color).toFloat()
                val centerLuma = (lumaMap[index].toInt() and 0xFF).toFloat()
                var sum = 0f
                var weight = 0f
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx !in 0 until rw || ny !in 0 until rh) continue
                    val ni = ny * rw + nx
                    if ((faceCoverage[ni].toInt() and 0xFF) < 64) continue
                    val luma = (lumaMap[ni].toInt() and 0xFF).toFloat()
                    val spatial = if (dx == 0 && dy == 0) 2f else 1f
                    sum += luma * spatial
                    weight += spatial
                }
                if (weight <= 0f || centerLuma < 20f || centerLuma > 245f) {
                    row[x] = color
                    continue
                }
                val detail = (centerLuma - sum / weight) * alpha * 0.38f
                row[x] = Color.argb(255,
                    (red + detail).toInt().coerceIn(0, 255),
                    (green + detail).toInt().coerceIn(0, 255),
                    (blue + detail).toInt().coerceIn(0, 255))
            }
            output.setPixels(row, 0, rw, left, top + y, rw, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

/** Feathered local clone/heal brush for small skin imperfections. */
internal fun healAt(source: Bitmap, x: Float, y: Float, radius: Float): Bitmap {
    if (!x.isFinite() || !y.isFinite() || !radius.isFinite()) return source
    val w = source.width
    val h = source.height
    val r = radius.coerceIn(3f, 90f)
    val cx = x.toInt().coerceIn(0, w - 1)
    val cy = y.toInt().coerceIn(0, h - 1)
    val offset = (r * 1.8f).toInt().coerceAtLeast(4)
    val sx = if (cx + offset + r < w) cx + offset else (cx - offset).coerceAtLeast(0)
    val sy = cy.coerceIn(0, h - 1)
    val left = max(0, cx - r.toInt())
    val right = min(w - 1, cx + r.toInt())
    val top = max(0, cy - r.toInt())
    val bottom = min(h - 1, cy + r.toInt())

    // Read only the union of the edited circle and its offset clone-sample area.
    // A small healing dab must not allocate an IntArray for the entire photograph.
    val sampleLeft = (sx + left - cx).coerceIn(0, w - 1)
    val sampleRight = (sx + right - cx).coerceIn(0, w - 1)
    val sampleTop = (sy + top - cy).coerceIn(0, h - 1)
    val sampleBottom = (sy + bottom - cy).coerceIn(0, h - 1)
    val patchLeft = min(left, sampleLeft)
    val patchRight = max(right, sampleRight)
    val patchTop = min(top, sampleTop)
    val patchBottom = max(bottom, sampleBottom)
    val patchWidth = patchRight - patchLeft + 1
    val patchHeight = patchBottom - patchTop + 1
    val patchArea = patchWidth.toLong() * patchHeight.toLong()
    if (patchArea <= 0L || patchArea > MAX_BRUSH_REGION_PIXELS) return source
    // Allocate all scratch arrays before the output bitmap. An allocation failure
    // must not strand a full-resolution copy that can never be returned.
    val sourcePatch = IntArray(patchArea.toInt())
    source.getPixels(sourcePatch, 0, patchWidth, patchLeft, patchTop, patchWidth, patchHeight)
    val rowWidth = right - left + 1
    val outputRow = IntArray(rowWidth)
    val out = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val radiusSquared = r * r
        val featherWidth = r * 0.28f
        for (py in top..bottom) {
            val patchRowStart = (py - patchTop) * patchWidth
            for (px in left..right) {
                val dx = px - cx
                val dy = py - cy
                val distanceSquared = dx * dx + dy * dy
                val outputIndex = px - left
                outputRow[outputIndex] = sourcePatch[patchRowStart + px - patchLeft]
                if (distanceSquared >= radiusSquared) continue
                // Most pixels in the rectangular brush bounds are outside the circle.
                // Reject them with squared distance before paying for sqrt().
                val d = sqrt(distanceSquared.toFloat())
                val feather = ((r - d) / featherWidth).coerceIn(0f, 1f)
                val blend = feather * feather * (3f - 2f * feather)
                val tx = (sx + dx).coerceIn(0, w - 1)
                val ty = (sy + dy).coerceIn(0, h - 1)
                val target = sourcePatch[patchRowStart + px - patchLeft]
                val sample = sourcePatch[(ty - patchTop) * patchWidth + tx - patchLeft]
                val tr = Color.red(target); val tg = Color.green(target); val tb = Color.blue(target)
                val sr = Color.red(sample); val sg = Color.green(sample); val sb = Color.blue(sample)
                outputRow[px - left] = Color.argb(
                    255,
                    (tr + (sr - tr) * blend).toInt().coerceIn(0, 255),
                    (tg + (sg - tg) * blend).toInt().coerceIn(0, 255),
                    (tb + (sb - tb) * blend).toInt().coerceIn(0, 255)
                )
            }
            out.setPixels(outputRow, 0, rowWidth, left, py, rowWidth, 1)
        }
        return out
    } catch (error: Throwable) {
        if (!out.isRecycled) out.recycle()
        throw error
    }
}

/** Local liquify warp. Drag inward to gently pull a contour toward the finger. */
internal fun liquifyAt(source: Bitmap, start: Offset, drag: Offset, radius: Float, strength: Float, protectionMask: FloatArray? = null, maskWidth: Int = 0, maskHeight: Int = 0, checkCancelled: () -> Unit = {}): Bitmap {
    val w = source.width
    val h = source.height
    // Keep malformed segmentation data from indexing outside the mask or
    // accidentally allowing a deformation that should have been protected.
    if (protectionMask != null &&
        (maskWidth <= 0 || maskHeight <= 0 ||
            protectionMask.size.toLong() < maskWidth.toLong() * maskHeight.toLong())) {
        return source
    }
    if (!start.x.isFinite() || !start.y.isFinite() || !drag.x.isFinite() || !drag.y.isFinite()) return source
    if (!radius.isFinite() || !strength.isFinite()) return source
    if (drag.x == 0f && drag.y == 0f) return source
    val r = radius.coerceIn(8f, 240f)
    val amount = strength.coerceIn(0.05f, 1f)
    val cx = start.x.coerceIn(0f, (w - 1).toFloat())
    val cy = start.y.coerceIn(0f, (h - 1).toFloat())
    val left = max(0, (cx - r).toInt())
    val right = min(w - 1, (cx + r).toInt())
    val top = max(0, (cy - r).toInt())
    val bottom = min(h - 1, (cy + r).toInt())

    // A long finger movement should not pull pixels across the entire photo.
    // Clamp displacement and read only the source patch needed for this brush stroke.
    // hypot scales its inputs before squaring, avoiding Float overflow for
    // very large but finite pointer deltas. A naive x*x + y*y becomes Infinity,
    // and Infinity * 0 would otherwise poison the sampled coordinates with NaN.
    val dragLength = kotlin.math.hypot(drag.x, drag.y)
    val maxShift = r * 0.65f
    val shiftScale = if (dragLength > maxShift && dragLength > 0f) maxShift / dragLength else 1f
    val shiftX = drag.x * shiftScale
    val shiftY = drag.y * shiftScale
    val padX = kotlin.math.ceil(kotlin.math.abs(shiftX).toDouble()).toInt() + 2
    val padY = kotlin.math.ceil(kotlin.math.abs(shiftY).toDouble()).toInt() + 2
    val patchLeft = max(0, left - padX)
    val patchTop = max(0, top - padY)
    val patchRight = min(w - 1, right + padX)
    val patchBottom = min(h - 1, bottom + padY)
    val patchWidth = patchRight - patchLeft + 1
    val patchHeight = patchBottom - patchTop + 1
    val patchArea = patchWidth.toLong() * patchHeight.toLong()
    // Padding a very long, thin stroke can turn a small displacement region
    // into a huge source rectangle. Bound the actual readback, not just the
    // destination field, before multiplying dimensions or allocating pixels.
    if (patchArea <= 0L || patchArea > MAX_LIQUIFY_PATCH_PIXELS) {
        throw IllegalArgumentException("Область выборки слишком большая. Разделите деформацию на несколько коротких мазков.")
    }
    checkCancelled()
    val sourcePatch = IntArray(patchArea.toInt())
    source.getPixels(sourcePatch, 0, patchWidth, patchLeft, patchTop, patchWidth, patchHeight)
    checkCancelled()

    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val rowWidth = right - left + 1
        val outputRow = IntArray(rowWidth)
        // Precompute protection-mask coordinates once per axis instead of
        // dividing and clamping for every pixel in the brush's hot loop.
        val maskX = if (protectionMask != null && maskWidth > 0 && maskHeight > 0) {
            IntArray(rowWidth) { index ->
                ((left + index).toFloat() / w * maskWidth).toInt().coerceIn(0, maskWidth - 1)
            }
        } else null
        val maskY = if (maskX != null) {
            IntArray(bottom - top + 1) { index ->
                ((top + index).toFloat() / h * maskHeight).toInt().coerceIn(0, maskHeight - 1)
            }
        } else null
        for (py in top..bottom) {
            if ((py - top) % 8 == 0) checkCancelled()
            source.getPixels(outputRow, 0, rowWidth, left, py, rowWidth, 1)
            for (px in left..right) {
            val dx = px - cx
            val dy = py - cy
            val distanceSquared = dx * dx + dy * dy
            if (distanceSquared >= r * r) continue
            // Avoid square roots for pixels outside the circular brush footprint.
            val dist = sqrt(distanceSquared)
            if (protectionMask != null && maskX != null && maskY != null) {
                val coverage = protectionMask[maskY[py - top] * maskWidth + maskX[px - left]]
                if (!coverage.isFinite() || coverage < 0.30f) continue
            }
            val weight = 1f - dist / r
            val influence = weight * weight * amount
            val sampleX = (px - shiftX * influence).coerceIn(0f, (w - 1).toFloat())
            val sampleY = (py - shiftY * influence).coerceIn(0f, (h - 1).toFloat())
            // A hair pixel must not pull skin or background into the strand edge.
            // Validate the source coordinate against the same segmentation mask
            // before bilinear sampling; otherwise a boundary stroke can smear
            // non-hair pixels into the editable hair region.
            val localX = (sampleX - patchLeft).coerceIn(0f, (patchWidth - 1).toFloat())
            val localY = (sampleY - patchTop).coerceIn(0f, (patchHeight - 1).toFloat())
            val x0 = localX.toInt()
            val y0 = localY.toInt()
            val x1 = min(patchWidth - 1, x0 + 1)
            val y1 = min(patchHeight - 1, y0 + 1)
            // Bilinear interpolation reads four texels. Keep every contributing
            // texel inside the protected segmentation, not just the sample center.
            if (protectionMask != null) {
                val maskX0 = ((patchLeft + x0).toFloat() / w * maskWidth).toInt().coerceIn(0, maskWidth - 1)
                val maskX1 = ((patchLeft + x1).toFloat() / w * maskWidth).toInt().coerceIn(0, maskWidth - 1)
                val maskY0 = ((patchTop + y0).toFloat() / h * maskHeight).toInt().coerceIn(0, maskHeight - 1)
                val maskY1 = ((patchTop + y1).toFloat() / h * maskHeight).toInt().coerceIn(0, maskHeight - 1)
                val c00 = protectionMask[maskY0 * maskWidth + maskX0]
                val c10 = protectionMask[maskY0 * maskWidth + maskX1]
                val c01 = protectionMask[maskY1 * maskWidth + maskX0]
                val c11 = protectionMask[maskY1 * maskWidth + maskX1]
                if (!c00.isFinite() || !c10.isFinite() || !c01.isFinite() || !c11.isFinite() ||
                    c00 < 0.30f || c10 < 0.30f || c01 < 0.30f || c11 < 0.30f) continue
            }
            val fx = localX - x0
            val fy = localY - y0
            val c00 = sourcePatch[y0 * patchWidth + x0]
            val c10 = sourcePatch[y0 * patchWidth + x1]
            val c01 = sourcePatch[y1 * patchWidth + x0]
            val c11 = sourcePatch[y1 * patchWidth + x1]
            // Keep the single-point brush sampler allocation-free just like the
            // continuous-stroke sampler below: no capturing channel lambdas per pixel.
            val invFx = 1f - fx
            val invFy = 1f - fy
            val redTop = Color.red(c00) * invFx + Color.red(c10) * fx
            val redBottom = Color.red(c01) * invFx + Color.red(c11) * fx
            val greenTop = Color.green(c00) * invFx + Color.green(c10) * fx
            val greenBottom = Color.green(c01) * invFx + Color.green(c11) * fx
            val blueTop = Color.blue(c00) * invFx + Color.blue(c10) * fx
            val blueBottom = Color.blue(c01) * invFx + Color.blue(c11) * fx
            val red = (redTop * invFy + redBottom * fy).toInt().coerceIn(0, 255)
            val green = (greenTop * invFy + greenBottom * fy).toInt().coerceIn(0, 255)
            val blue = (blueTop * invFy + blueBottom * fy).toInt().coerceIn(0, 255)
                outputRow[px - left] = Color.argb(255, red, green, blue)
            }
            output.setPixels(outputRow, 0, rowWidth, left, py, rowWidth, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

/** Continuous path-based liquify brush. Each part of the finger path contributes a
 * local displacement, so the whole stroke is deformed instead of only its first point. */
internal fun liquifyStroke(
    source: Bitmap,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    protectionMask: FloatArray? = null,
    maskWidth: Int = 0,
    maskHeight: Int = 0,
    checkCancelled: () -> Unit = {},
    hairCategories: ByteArray? = null,
    reverseDirection: Boolean = false
): Bitmap {
    if (points.size < 2) return source
    // A stationary pointer path has no displacement. Avoid allocating the
    // raster field and a full output bitmap for this common cancelled/no-op gesture.
    if (points.all { it == points.first() }) return source
    if (!radius.isFinite() || !strength.isFinite() || source.isRecycled) return source
    val w = source.width
    val h = source.height
    // A malformed or stale mask must never turn a protected edit into an
    // unmasked deformation, nor may it index beyond the supplied pixel grid.
    if ((protectionMask != null || hairCategories != null) &&
        (maskWidth <= 0 || maskHeight <= 0 ||
            (protectionMask != null && protectionMask.size.toLong() < maskWidth.toLong() * maskHeight.toLong()) ||
            (hairCategories != null && hairCategories.size.toLong() < maskWidth.toLong() * maskHeight.toLong()))) {
        return source
    }
    if (points.any { !it.x.isFinite() || !it.y.isFinite() }) return source
    val safePoints = clampBrushPoints(points, w, h)
    val r = radius.coerceIn(8f, 240f)
    val amount = strength.coerceIn(0.05f, 1f)
    val spacing = (r * 0.22f).coerceAtLeast(2f)
    val centers = ArrayList<Pair<Offset, Offset>>()

    for (i in 1 until safePoints.size) {
        if (i % 64 == 0) checkCancelled()
        val from = safePoints[i - 1]
        val to = safePoints[i]
        // Promote before subtraction: finite Float endpoints can still overflow
        // when they have opposite signs. Double keeps the distance calculation valid.
        val dx = to.x.toDouble() - from.x.toDouble()
        val dy = to.y.toDouble() - from.y.toDouble()
        val distance = kotlin.math.hypot(dx, dy)
        val requiredSteps = kotlin.math.ceil(distance / spacing.toDouble())
        val remainingCenters = MAX_LIQUIFY_CENTERS - centers.size
        if (!requiredSteps.isFinite() || requiredSteps > Int.MAX_VALUE.toDouble()) {
            throw IllegalArgumentException("Слишком длинный мазок. Разделите деформацию на несколько коротких движений.")
        }
        val steps = requiredSteps.toInt().coerceAtLeast(1)
        // The first segment contributes both endpoints; later segments skip
        // their shared starting endpoint. Account for that before allocating
        // centers so the hard cap is never exceeded, even temporarily.
        val segmentCenterCount = steps + if (i == 1) 1 else 0
        if (segmentCenterCount > remainingCenters) {
            throw IllegalArgumentException("Слишком длинный мазок. Разделите деформацию на несколько коротких движений.")
        }
        val scaledDx = dx * amount.toDouble()
        val scaledDy = dy * amount.toDouble()
        val shiftLength = kotlin.math.hypot(scaledDx, scaledDy)
        val maxShift = r * 0.65f
        val shiftScale = if (shiftLength > maxShift && shiftLength > 0.0) maxShift / shiftLength else 1.0
        val direction = if (reverseDirection) -1f else 1f
        val shift = Offset((scaledDx * shiftScale * direction).toFloat(), (scaledDy * shiftScale * direction).toFloat())
        for (step in 0..steps) {
            // Adjacent segments share an endpoint; keep it only once.
            if (i > 1 && step == 0) continue
            val t = step.toDouble() / steps.toDouble()
            centers.add(Offset(
                (from.x.toDouble() + dx * t).toFloat(),
                (from.y.toDouble() + dy * t).toFloat()
            ) to shift)
            if (centers.size % 256 == 0) checkCancelled()
            if (centers.size > MAX_LIQUIFY_CENTERS) {
                throw IllegalArgumentException("Слишком длинный мазок. Разделите деформацию на несколько коротких движений.")
            }
        }
    }
    if (centers.isEmpty()) return source

    val left = max(0, centers.minOf { it.first.x.toInt() } - r.toInt())
    val right = min(w - 1, centers.maxOf { it.first.x.toInt() } + r.toInt())
    val top = max(0, centers.minOf { it.first.y.toInt() } - r.toInt())
    val bottom = min(h - 1, centers.maxOf { it.first.y.toInt() } + r.toInt())
    if (left > right || top > bottom) return source

    val regionWidth = right - left + 1
    val regionHeight = bottom - top + 1
    // Three FloatArrays are used for the accumulated displacement field.
    // Bound their combined footprint so a long diagonal stroke on a large
    // photo cannot request hundreds of megabytes and kill the editor process.
    val regionArea = regionWidth.toLong() * regionHeight.toLong()
    if (regionArea > MAX_LIQUIFY_REGION_PIXELS) {
        throw IllegalArgumentException("Область мазка слишком большая. Уменьшите кисть или разделите движение на несколько коротких мазков.")
    }
    val regionSize = regionArea.toInt()
    val sumShiftX = FloatArray(regionSize)
    val sumShiftY = FloatArray(regionSize)
    val sumWeight = FloatArray(regionSize)
    val radiusInt = kotlin.math.ceil(r.toDouble()).toInt()
    val radiusSquared = r * r
    val inverseRadius = 1f / r

    // Rasterize the local displacement field brush-by-brush. This avoids testing every
    // path sample against every pixel in a potentially large rectangular stroke region.
    for ((centerIndex, pair) in centers.withIndex()) {
        if (centerIndex % 16 == 0) checkCancelled()
        val (center, shift) = pair
        val cx = center.x.toInt().coerceIn(0, w - 1)
        val cy = center.y.toInt().coerceIn(0, h - 1)
        val brushLeft = max(left, cx - radiusInt)
        val brushRight = min(right, cx + radiusInt)
        val brushTop = max(top, cy - radiusInt)
        val brushBottom = min(bottom, cy + radiusInt)
        for (py in brushTop..brushBottom) {
            if ((py - brushTop) % 8 == 0) checkCancelled()
            val dy = py - center.y
            for (px in brushLeft..brushRight) {
                if ((px - brushLeft) % 256 == 0) checkCancelled()
                val dx = px - center.x
                val distanceSquared = dx * dx + dy * dy
                if (distanceSquared >= radiusSquared) continue
                val distance = kotlin.math.sqrt(distanceSquared)
                val falloff = 1f - distance * inverseRadius
                val weight = falloff * falloff
                val index = (py - top) * regionWidth + (px - left)
                sumShiftX[index] += shift.x * weight
                sumShiftY[index] += shift.y * weight
                sumWeight[index] += weight
            }
        }
    }

    val maxShiftX = centers.maxOf { kotlin.math.abs(it.second.x) }
    val maxShiftY = centers.maxOf { kotlin.math.abs(it.second.y) }
    val padX = kotlin.math.ceil(maxShiftX.toDouble()).toInt() + 2
    val padY = kotlin.math.ceil(maxShiftY.toDouble()).toInt() + 2
    val patchLeft = max(0, left - padX)
    val patchRight = min(w - 1, right + padX)
    val patchTop = max(0, top - padY)
    val patchBottom = min(h - 1, bottom + padY)
    val patchWidth = patchRight - patchLeft + 1
    val patchHeight = patchBottom - patchTop + 1
    val sourcePatch = IntArray(patchWidth * patchHeight)
    source.getPixels(sourcePatch, 0, patchWidth, patchLeft, patchTop, patchWidth, patchHeight)
    // The segmentation grid is much smaller than the photo. Map patch coordinates
    // once so every output pixel can validate its four interpolation taps without
    // repeating integer division in the hot loop.
    val patchMaskX = if (protectionMask != null || hairCategories != null) {
        IntArray(patchWidth) { index ->
            ((patchLeft + index).toLong() * maskWidth / w).toInt().coerceIn(0, maskWidth - 1)
        }
    } else null
    val patchMaskY = if (protectionMask != null || hairCategories != null) {
        IntArray(patchHeight) { index ->
            ((patchTop + index).toLong() * maskHeight / h).toInt().coerceIn(0, maskHeight - 1)
        }
    } else null

    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val outputRow = IntArray(regionWidth)
        // Precompute mask coordinates once per row/column instead of repeating
        // floating-point division and clamping for every pixel in the hot loop.
        val maskX = if ((protectionMask != null || hairCategories != null) && maskWidth > 0 && maskHeight > 0) {
            IntArray(regionWidth) { index ->
                ((left + index).toFloat() / w * maskWidth).toInt().coerceIn(0, maskWidth - 1)
            }
        } else null
        val maskY = if (maskX != null) {
            IntArray(regionHeight) { index ->
                ((top + index).toFloat() / h * maskHeight).toInt().coerceIn(0, maskHeight - 1)
            }
        } else null
        for (py in top..bottom) {
            if ((py - top) % 8 == 0) checkCancelled()
            source.getPixels(outputRow, 0, regionWidth, left, py, regionWidth, 1)
            val localY = py - top
            for (px in left..right) {
                if ((px - left) % 256 == 0) checkCancelled()
                if (maskX != null && maskY != null) {
                    val maskIndex = maskY[localY] * maskWidth + maskX[px - left]
                    if (protectionMask != null) {
                        val coverage = protectionMask[maskIndex]
                        if (!coverage.isFinite() || coverage < 0.30f) continue
                    } else if (hairCategories != null && (hairCategories[maskIndex].toInt() and 0xFF) != 1) continue
                }
                val index = (py - top) * regionWidth + (px - left)
                val total = sumWeight[index]
                if (total <= 0f) continue
                val influence = total.coerceAtMost(1f)
                val shiftX = (sumShiftX[index] / total) * influence
                val shiftY = (sumShiftY[index] / total) * influence
                val sampleX = (px - shiftX).coerceIn(0f, (w - 1).toFloat())
                val sampleY = (py - shiftY).coerceIn(0f, (h - 1).toFloat())
                // The four bilinear source taps are all checked against the
                // protection mask below. That is stricter than a separate center
                // lookup and avoids repeating two mask-coordinate conversions here.
                val localX = (sampleX - patchLeft).coerceIn(0f, (patchWidth - 1).toFloat())
                val localY = (sampleY - patchTop).coerceIn(0f, (patchHeight - 1).toFloat())
                val x0 = localX.toInt()
                val y0 = localY.toInt()
                val x1 = min(patchWidth - 1, x0 + 1)
                val y1 = min(patchHeight - 1, y0 + 1)
                // Bilinear interpolation reads four neighboring pixels. Validate all
                // four taps, not only the floating-point sample coordinate, so a
                // hair-boundary pixel cannot pull skin or background into the strand.
                if (protectionMask != null || hairCategories != null) {
                    val tapMaskX0 = patchMaskX!![x0]
                    val tapMaskX1 = patchMaskX[x1]
                    val tapMaskY0 = patchMaskY!![y0]
                    val tapMaskY1 = patchMaskY[y1]
                    val tap00 = tapMaskY0 * maskWidth + tapMaskX0
                    val tap10 = tapMaskY0 * maskWidth + tapMaskX1
                    val tap01 = tapMaskY1 * maskWidth + tapMaskX0
                    val tap11 = tapMaskY1 * maskWidth + tapMaskX1
                    if (protectionMask != null) {
                        val c00 = protectionMask[tap00]
                        val c10 = protectionMask[tap10]
                        val c01 = protectionMask[tap01]
                        val c11 = protectionMask[tap11]
                        if (!c00.isFinite() || !c10.isFinite() || !c01.isFinite() || !c11.isFinite() ||
                            c00 < 0.30f || c10 < 0.30f || c01 < 0.30f || c11 < 0.30f) continue
                    } else if (hairCategories != null) {
                        if ((hairCategories[tap00].toInt() and 0xFF) != 1 ||
                            (hairCategories[tap10].toInt() and 0xFF) != 1 ||
                            (hairCategories[tap01].toInt() and 0xFF) != 1 ||
                            (hairCategories[tap11].toInt() and 0xFF) != 1) continue
                    }
                }
                val fx = localX - x0
                val fy = localY - y0
                val c00 = sourcePatch[y0 * patchWidth + x0]
                val c10 = sourcePatch[y0 * patchWidth + x1]
                val c01 = sourcePatch[y1 * patchWidth + x0]
                val c11 = sourcePatch[y1 * patchWidth + x1]
                // Keep the hot pixel loop allocation-free: avoid three capturing
                // channel lambdas for every pixel in a full-resolution brush stroke.
                val invFx = 1f - fx
                val invFy = 1f - fy
                val redTop = Color.red(c00) * invFx + Color.red(c10) * fx
                val redBottom = Color.red(c01) * invFx + Color.red(c11) * fx
                val greenTop = Color.green(c00) * invFx + Color.green(c10) * fx
                val greenBottom = Color.green(c01) * invFx + Color.green(c11) * fx
                val blueTop = Color.blue(c00) * invFx + Color.blue(c10) * fx
                val blueBottom = Color.blue(c01) * invFx + Color.blue(c11) * fx
                val red = (redTop * invFy + redBottom * fy).toInt().coerceIn(0, 255)
                val green = (greenTop * invFy + greenBottom * fy).toInt().coerceIn(0, 255)
                val blue = (blueTop * invFy + blueBottom * fy).toInt().coerceIn(0, 255)
                outputRow[px - left] = Color.argb(255, red, green, blue)
            }
            output.setPixels(outputRow, 0, regionWidth, left, py, regionWidth, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

private fun brushRgbDistanceSquared(a: Int, b: Int): Long {
    val dr = Color.red(a) - Color.red(b)
    val dg = Color.green(a) - Color.green(b)
    val db = Color.blue(a) - Color.blue(b)
    return dr.toLong() * dr + dg.toLong() * dg + db.toLong() * db
}

internal fun healStroke(source: Bitmap, points: List<Offset>, radius: Float, checkCancelled: () -> Unit = {}, hairCategories: ByteArray? = null, hairMaskWidth: Int = 0, hairMaskHeight: Int = 0, faceProtectionMask: FloatArray? = null, faceMaskWidth: Int = 0, faceMaskHeight: Int = 0, strength: Float = 1f): Bitmap {
    if (points.isEmpty() || !radius.isFinite()) return source
    if (source.isRecycled || points.any { !it.x.isFinite() || !it.y.isFinite() }) return source
    val w = source.width
    val h = source.height
    if (hairCategories != null && (hairMaskWidth <= 0 || hairMaskHeight <= 0 ||
        hairCategories.size.toLong() < hairMaskWidth.toLong() * hairMaskHeight.toLong())) return source
    if (faceProtectionMask != null && (faceMaskWidth <= 0 || faceMaskHeight <= 0 ||
        faceProtectionMask.size.toLong() < faceMaskWidth.toLong() * faceMaskHeight.toLong())) return source
    val safePoints = clampBrushPoints(points, w, h)
    val r = radius.coerceIn(3f, 90f)
    val safeStrength = strength.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (safeStrength <= 0f) return source
    val spacing = (r * 0.30f).coerceAtLeast(2f)
    val centers = ArrayList<Offset>()
    for (i in safePoints.indices) {
        if (i % 64 == 0) checkCancelled()
        val p = safePoints[i]
        val previous = safePoints.getOrNull(i - 1)
        if (previous == null) {
            centers.add(p)
        } else {
            // Compute in Double: subtracting opposite-sign finite Float coordinates
            // can overflow before hypot sees the values.
            val dx = p.x.toDouble() - previous.x.toDouble()
            val dy = p.y.toDouble() - previous.y.toDouble()
            val distance = kotlin.math.hypot(dx, dy)
            val requiredSteps = kotlin.math.ceil(distance / spacing.toDouble())
            val remainingCenters = MAX_BRUSH_CENTERS - centers.size
            if (!requiredSteps.isFinite() || requiredSteps > remainingCenters.toDouble()) {
                throw IllegalArgumentException("Слишком длинный мазок. Разделите ретушь на несколько коротких движений.")
            }
            val steps = max(1, requiredSteps.toInt())
            for (step in 1..steps) {
                val t = step.toFloat() / steps
                centers.add(Offset(
                    (previous.x.toDouble() + dx * t.toDouble()).toFloat(),
                    (previous.y.toDouble() + dy * t.toDouble()).toFloat()
                ))
                if (centers.size % 256 == 0) checkCancelled()
                if (centers.size > MAX_BRUSH_CENTERS) {
                    throw IllegalArgumentException("Слишком длинный мазок. Разделите ретушь на несколько коротких движений.")
                }
            }
        }
    }

    val outputLeft = max(0, centers.minOf { it.x.toInt() } - r.toInt())
    val outputRight = min(w - 1, centers.maxOf { it.x.toInt() } + r.toInt())
    val firstY = max(0, centers.minOf { it.y.toInt() } - r.toInt())
    val lastY = min(h - 1, centers.maxOf { it.y.toInt() } + r.toInt())
    if (outputLeft > outputRight || firstY > lastY) return source

    // Healing is rendered row-by-row, but a very long diagonal stroke can still
    // cover most of a multi-megapixel photo. Bound the affected area before
    // allocating the output bitmap or entering the expensive center-by-row loop.
    val outputArea = (outputRight - outputLeft + 1).toLong() * (lastY - firstY + 1).toLong()
    if (outputArea > MAX_BRUSH_REGION_PIXELS) {
        throw IllegalArgumentException("Область ретуши слишком большая. Разделите движение на несколько коротких мазков.")
    }

    // The clone source is read from the immutable original, never from pixels already
    // retouched earlier in this stroke. This prevents smearing and order-dependent trails.
    val offset = (r * 1.8f).toInt().coerceAtLeast(4)
    // Try two source distances on both sides. The wider patch lets each center
    // choose a nearby hair texture without repeatedly stamping one fixed strip.
    val maxSourceOffset = (offset * 1.45f).toInt().coerceAtLeast(offset)
    val sampleLeft = max(0, outputLeft - maxSourceOffset)
    val sampleRight = min(w - 1, outputRight + maxSourceOffset)
    val sampleWidth = sampleRight - sampleLeft + 1
    val outputWidth = outputRight - outputLeft + 1
    val sourceRow = IntArray(sampleWidth)
    val originalRow = IntArray(outputWidth)
    val redAccum = FloatArray(outputWidth)
    val greenAccum = FloatArray(outputWidth)
    val blueAccum = FloatArray(outputWidth)
    val weightAccum = FloatArray(outputWidth)
    // Precompute segmentation-grid X coordinates for both destination and clone
    // source spans. The innermost brush loop can then check the hair category
    // without repeating Long multiplication/division for every covered pixel.
    val outputMaskX = if (hairCategories != null) IntArray(outputWidth) { index ->
        ((outputLeft + index).toLong() * hairMaskWidth / w).toInt().coerceIn(0, hairMaskWidth - 1)
    } else null
    val sampleMaskX = if (hairCategories != null) IntArray(sampleWidth) { index ->
        ((sampleLeft + index).toLong() * hairMaskWidth / w).toInt().coerceIn(0, hairMaskWidth - 1)
    } else null
    val faceOutputMaskX = if (faceProtectionMask != null) IntArray(outputWidth) { index ->
        ((outputLeft + index).toLong() * faceMaskWidth / w).toInt().coerceIn(0, faceMaskWidth - 1)
    } else null
    val faceSampleMaskX = if (faceProtectionMask != null) IntArray(sampleWidth) { index ->
        ((sampleLeft + index).toLong() * faceMaskWidth / w).toInt().coerceIn(0, faceMaskWidth - 1)
    } else null
    // Precompute the one-cell destination halo used for flyaway cleanup.
    // Rechecking nine segmentation cells for every overlapping brush center
    // made dense strokes disproportionately expensive on mobile CPUs.
    val nearHairDestination = if (hairCategories != null && outputMaskX != null) {
        ByteArray(outputWidth * (lastY - firstY + 1)).also { nearHair ->
            for (rowIndex in 0 until (lastY - firstY + 1)) {
                if (rowIndex % 8 == 0) checkCancelled()
                val maskY = ((firstY + rowIndex).toLong() * hairMaskHeight / h)
                    .toInt().coerceIn(0, hairMaskHeight - 1)
                val minMaskY = (maskY - 1).coerceAtLeast(0)
                val maxMaskY = (maskY + 1).coerceAtMost(hairMaskHeight - 1)
                val rowOffset = rowIndex * outputWidth
                for (xIndex in 0 until outputWidth) {
                    val maskX = outputMaskX[xIndex]
                    val minMaskX = (maskX - 1).coerceAtLeast(0)
                    val maxMaskX = (maskX + 1).coerceAtMost(hairMaskWidth - 1)
                    var found = false
                    for (my in minMaskY..maxMaskY) {
                        val maskRow = my * hairMaskWidth
                        for (mx in minMaskX..maxMaskX) {
                            if ((hairCategories[maskRow + mx].toInt() and 0xFF) == 1) {
                                found = true
                                break
                            }
                        }
                        if (found) break
                    }
                    if (found) nearHair[rowOffset + xIndex] = 1
                }
            }
        }
    } else null
    // Convert path centers once. The row renderer visits every center for every
    // output row, so keep integer coordinates and clone-source offsets out of that loop.
    val centerCount = centers.size
    val radiusSquared = r * r
    val featherWidth = r * 0.28f
    val centerXs = IntArray(centerCount)
    val centerYs = IntArray(centerCount)
    val sampleXs = IntArray(centerCount)
    val centerLefts = IntArray(centerCount)
    val centerRights = IntArray(centerCount)
    // Candidate offsets and directions are invariant for the whole stroke.
    // Allocate them once rather than once per path center.
    val sourceOffsets = intArrayOf(offset, maxSourceOffset)
    val sourceDirections = intArrayOf(-1, 1)
    for (index in 0 until centerCount) {
        if (index % 128 == 0) checkCancelled()
        val centerX = centers[index].x.toInt().coerceIn(0, w - 1)
        centerXs[index] = centerX
        centerYs[index] = centers[index].y.toInt().coerceIn(0, h - 1)
        val centerY = centers[index].y.toInt().coerceIn(0, h - 1)
        val targetColor = source.getPixel(centerX, centerY)
        val targetR = Color.red(targetColor)
        val targetG = Color.green(targetColor)
        val targetB = Color.blue(targetColor)
        // For flyaway cleanup, compare a tiny four-neighbour texture signature
        // as well as the center colour. This helps choose a clone patch whose
        // strand direction and local contrast resemble the wispy target.
        val targetLeft = if (hairCategories != null) source.getPixel((centerX - 1).coerceAtLeast(0), centerY) else targetColor
        val targetRight = if (hairCategories != null) source.getPixel((centerX + 1).coerceAtMost(w - 1), centerY) else targetColor
        val targetAbove = if (hairCategories != null) source.getPixel(centerX, (centerY - 1).coerceAtLeast(0)) else targetColor
        val targetBelow = if (hairCategories != null) source.getPixel(centerX, (centerY + 1).coerceAtMost(h - 1)) else targetColor
        var bestX = -1
        var bestDistance = Long.MAX_VALUE
        // Keep the clone source on a consistent side of the stroke when two
        // nearby hair patches have similar colour. Without this small continuity
        // cost, neighbouring centers can alternate left/right and leave a faint
        // zipper-like texture seam in long flyaway cleanup strokes.
        val previousSampleX = if (index > 0) sampleXs[index - 1] else -1
        val continuityCostPerPixel = max(96L, (r * 2.2f).toLong())
        for (candidateOffset in sourceOffsets) for (direction in sourceDirections) {
            val candidateX = centerX + candidateOffset * direction
            if (candidateX !in 0 until w) continue
            if (hairCategories != null) {
                val candidateMaskX = (candidateX.toLong() * hairMaskWidth / w).toInt().coerceIn(0, hairMaskWidth - 1)
                val candidateMaskY = (centerY.toLong() * hairMaskHeight / h).toInt().coerceIn(0, hairMaskHeight - 1)
                if ((hairCategories[candidateMaskY * hairMaskWidth + candidateMaskX].toInt() and 0xFF) != 1) continue
            }
            val candidate = source.getPixel(candidateX, centerY)
            val dr = Color.red(candidate) - targetR
            val dg = Color.green(candidate) - targetG
            val db = Color.blue(candidate) - targetB
            val colourDistance = dr.toLong() * dr + dg.toLong() * dg + db.toLong() * db
            val textureDistance = if (hairCategories != null) {
                val candidateLeft = source.getPixel((candidateX - 1).coerceAtLeast(0), centerY)
                val candidateRight = source.getPixel((candidateX + 1).coerceAtMost(w - 1), centerY)
                val candidateAbove = source.getPixel(candidateX, (centerY - 1).coerceAtLeast(0))
                val candidateBelow = source.getPixel(candidateX, (centerY + 1).coerceAtMost(h - 1))
                (brushRgbDistanceSquared(candidateLeft, targetLeft) +
                    brushRgbDistanceSquared(candidateRight, targetRight) +
                    brushRgbDistanceSquared(candidateAbove, targetAbove) +
                    brushRgbDistanceSquared(candidateBelow, targetBelow)) / 4L
            } else 0L
            val continuityPenalty = if (previousSampleX >= 0) {
                kotlin.math.abs(candidateX - previousSampleX).toLong() * continuityCostPerPixel
            } else 0L
            val distance = colourDistance + textureDistance + continuityPenalty
            if (distance < bestDistance) {
                bestDistance = distance
                bestX = candidateX
            }
        }
        // If the local row has no valid hair sample, leave this center inactive.
        sampleXs[index] = bestX
        centerLefts[index] = max(outputLeft, centerX - r.toInt())
        centerRights[index] = min(outputRight, centerX + r.toInt())
    }

    val out = try {
        source.copy(Bitmap.Config.ARGB_8888, true)
            ?: return source
    } catch (_: OutOfMemoryError) {
        // A failed clone must not crash the editor or damage the source image.
        return source
    }

    try {
        for (py in firstY..lastY) {
            if ((py - firstY) % 8 == 0) checkCancelled()
            val hairMaskY = if (hairCategories != null) {
                (py.toLong() * hairMaskHeight / h).toInt().coerceIn(0, hairMaskHeight - 1)
            } else 0
            val hairMaskRow = hairMaskY * hairMaskWidth
            val faceMaskY = if (faceProtectionMask != null) {
                (py.toLong() * faceMaskHeight / h).toInt().coerceIn(0, faceMaskHeight - 1)
            } else 0
            val faceMaskRow = faceMaskY * faceMaskWidth
            source.getPixels(sourceRow, 0, sampleWidth, sampleLeft, py, sampleWidth, 1)
            source.getPixels(originalRow, 0, outputWidth, outputLeft, py, outputWidth, 1)
            redAccum.fill(0f)
            greenAccum.fill(0f)
            blueAccum.fill(0f)
            weightAccum.fill(0f)

            for (centerIndex in 0 until centerCount) {
                // A dense, long stroke can contain thousands of centers on each
                // output row. Check cancellation inside this loop as well, not
                // only once per eight rows, so a newer gesture can take over fast.
                if (centerIndex % 16 == 0) checkCancelled()
                val cx = centerXs[centerIndex]
                val dy = py - centerYs[centerIndex]
                if (kotlin.math.abs(dy) >= r) continue
                val sx = sampleXs[centerIndex]
                if (sx < 0) continue
                val left = centerLefts[centerIndex]
                val right = centerRights[centerIndex]
                for (px in left..right) {
                    if ((px - left) % 256 == 0) checkCancelled()
                    val dx = px - cx
                    val distanceSquared = dx * dx + dy * dy
                    if (distanceSquared >= radiusSquared) continue
                    val distance = sqrt(distanceSquared.toFloat())
                    val feather = ((r - distance) / featherWidth).coerceIn(0f, 1f)
                    val blend = feather * feather * (3f - 2f * feather)
                    if (blend <= 0f) continue

                    val sampleX = (sx + dx).coerceIn(0, w - 1)
                    if (faceProtectionMask != null && faceOutputMaskX != null && faceSampleMaskX != null) {
                        val destinationMaskIndex = faceMaskRow + faceOutputMaskX[px - outputLeft]
                        // Source and destination share the current output row,
                        // so reuse its precomputed face-mask row index.
                        val sampleMaskIndex = faceMaskRow + faceSampleMaskX[sampleX - sampleLeft]
                        val destinationCoverage = faceProtectionMask[destinationMaskIndex]
                        val sampleCoverage = faceProtectionMask[sampleMaskIndex]
                        if (!destinationCoverage.isFinite() || !sampleCoverage.isFinite() ||
                            destinationCoverage < 0.5f || sampleCoverage < 0.5f) continue
                    }
                    // Flyaway strands can sit just outside the model's hair silhouette.
                    // Allow a one-cell destination halo so the brush can cover those
                    // wisps, but only clone texture from pixels classified as hair.
                    // The narrow halo is bounded in model-mask space, not photo pixels.
                    if (hairCategories != null && outputMaskX != null && sampleMaskX != null) {
                        val destinationIndex = (py - firstY) * outputWidth + (px - outputLeft)
                        val sampleMaskIndex = hairMaskRow + sampleMaskX[sampleX - sampleLeft]
                        if (nearHairDestination == null || nearHairDestination[destinationIndex].toInt() == 0 ||
                            (hairCategories[sampleMaskIndex].toInt() and 0xFF) != 1) continue
                    }
                    val sample = sourceRow[sampleX - sampleLeft]
                    val index = px - outputLeft
                    redAccum[index] += Color.red(sample) * blend
                    greenAccum[index] += Color.green(sample) * blend
                    blueAccum[index] += Color.blue(sample) * blend
                    weightAccum[index] += blend
                }
            }

            for (index in 0 until outputWidth) {
                if (index % 256 == 0) checkCancelled()
                val totalWeight = weightAccum[index]
                if (totalWeight <= 0f) continue
                val original = originalRow[index]
                val alpha = totalWeight.coerceIn(0f, 1f) * safeStrength
                val sampleR = redAccum[index] / totalWeight
                val sampleG = greenAccum[index] / totalWeight
                val sampleB = blueAccum[index] / totalWeight
                val outR = (Color.red(original) + (sampleR - Color.red(original)) * alpha).toInt().coerceIn(0, 255)
                val outG = (Color.green(original) + (sampleG - Color.green(original)) * alpha).toInt().coerceIn(0, 255)
                val outB = (Color.blue(original) + (sampleB - Color.blue(original)) * alpha).toInt().coerceIn(0, 255)
                originalRow[index] = Color.argb(255, outR, outG, outB)
            }
            out.setPixels(originalRow, 0, outputWidth, outputLeft, py, outputWidth, 1)
        }
        return out
    } catch (error: Throwable) {
        if (!out.isRecycled) out.recycle()
        throw error
    }
}


/** Restore pixels from the untouched source photo along a feathered brush path. */
internal fun restoreStroke(
    source: Bitmap,
    original: Bitmap,
    points: List<Offset>,
    radius: Float,
    strength: Float = 1f,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled || original.isRecycled || points.isEmpty() || source.width != original.width || source.height != original.height) return source
    if (!radius.isFinite() || !strength.isFinite()) return source
    if (points.any { !it.x.isFinite() || !it.y.isFinite() }) return source
    val w = source.width
    val h = source.height
    val safePoints = clampBrushPoints(points, w, h)
    val r = radius.coerceIn(3f, 120f)
    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0f) return source
    val spacing = (r * 0.25f).coerceAtLeast(2f)
    val centers = ArrayList<Offset>()
    for (i in safePoints.indices) {
        if (i % 64 == 0) checkCancelled()
        val point = safePoints[i]
        val previous = safePoints.getOrNull(i - 1)
        if (previous == null) {
            centers.add(point)
            if (centers.size > MAX_BRUSH_CENTERS) {
                throw IllegalArgumentException("Слишком длинный мазок. Разделите восстановление на несколько коротких движений.")
            }
        } else {
            // Use Double before subtraction so extreme finite Float coordinates
            // cannot overflow into Infinity and produce an effectively unbounded loop.
            val dx = point.x.toDouble() - previous.x.toDouble()
            val dy = point.y.toDouble() - previous.y.toDouble()
            val distance = kotlin.math.hypot(dx, dy)
            val requiredSteps = kotlin.math.ceil(distance / spacing.toDouble())
            val remainingCenters = MAX_BRUSH_CENTERS - centers.size
            if (!requiredSteps.isFinite() || requiredSteps > remainingCenters.toDouble()) {
                throw IllegalArgumentException("Слишком длинный мазок. Разделите восстановление на несколько коротких движений.")
            }
            val steps = max(1, requiredSteps.toInt())
            for (step in 1..steps) {
                val t = step.toFloat() / steps
                centers.add(Offset(
                    (previous.x.toDouble() + dx * t.toDouble()).toFloat(),
                    (previous.y.toDouble() + dy * t.toDouble()).toFloat()
                ))
                if (centers.size % 256 == 0) checkCancelled()
                if (centers.size > MAX_BRUSH_CENTERS) {
                    throw IllegalArgumentException("Слишком длинный мазок. Разделите восстановление на несколько коротких движений.")
                }
            }
        }
    }
    if (centers.isEmpty()) return source

    val left = max(0, centers.minOf { it.x.toInt() } - r.toInt())
    val right = min(w - 1, centers.maxOf { it.x.toInt() } + r.toInt())
    val top = max(0, centers.minOf { it.y.toInt() } - r.toInt())
    val bottom = min(h - 1, centers.maxOf { it.y.toInt() } + r.toInt())
    if (left > right || top > bottom) return source

    val regionWidth = right - left + 1
    val regionHeight = bottom - top + 1
    val regionArea = regionWidth.toLong() * regionHeight.toLong()
    if (regionArea > MAX_BRUSH_REGION_PIXELS) {
        throw IllegalArgumentException("Область восстановления слишком большая. Разделите движение на несколько коротких мазков.")
    }
    val regionSize = regionArea.toInt()
    val mask = FloatArray(regionSize)
    val radiusInt = kotlin.math.ceil(r.toDouble()).toInt()
    val radiusSquared = r * r
    val featherWidth = r * 0.28f
    for ((centerIndex, center) in centers.withIndex()) {
        if (centerIndex % 16 == 0) checkCancelled()
        val cx = center.x.toInt().coerceIn(0, w - 1)
        val cy = center.y.toInt().coerceIn(0, h - 1)
        val brushLeft = max(left, cx - radiusInt)
        val brushRight = min(right, cx + radiusInt)
        val brushTop = max(top, cy - radiusInt)
        val brushBottom = min(bottom, cy + radiusInt)
        for (py in brushTop..brushBottom) {
            if ((py - brushTop) % 8 == 0) checkCancelled()
            val dy = py - center.y
            for (px in brushLeft..brushRight) {
                if ((px - brushLeft) % 256 == 0) checkCancelled()
                val dx = px - center.x
                val distanceSquared = dx * dx + dy * dy
                if (distanceSquared >= radiusSquared) continue
                val distance = sqrt(distanceSquared)
                val feather = ((r - distance) / featherWidth).coerceIn(0f, 1f)
                val blend = feather * feather * (3f - 2f * feather) * amount
                val index = (py - top) * regionWidth + (px - left)
                mask[index] = 1f - (1f - mask[index]) * (1f - blend)
            }
        }
    }

    val currentPixels = IntArray(regionSize)
    val originalPixels = IntArray(regionSize)
    source.getPixels(currentPixels, 0, regionWidth, left, top, regionWidth, regionHeight)
    original.getPixels(originalPixels, 0, regionWidth, left, top, regionWidth, regionHeight)
    for (i in 0 until regionSize) {
        if (i % (regionWidth * 8).coerceAtLeast(1) == 0) checkCancelled()
        val alpha = mask[i]
        if (alpha <= 0f) continue
        val current = currentPixels[i]
        val base = originalPixels[i]
        currentPixels[i] = Color.argb(
            255,
            (Color.red(current) + (Color.red(base) - Color.red(current)) * alpha).toInt().coerceIn(0, 255),
            (Color.green(current) + (Color.green(base) - Color.green(current)) * alpha).toInt().coerceIn(0, 255),
            (Color.blue(current) + (Color.blue(base) - Color.blue(current)) * alpha).toInt().coerceIn(0, 255)
        )
    }
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        output.setPixels(currentPixels, 0, regionWidth, left, top, regionWidth, regionHeight)
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

/**
 * Sample the segmented hair category at photo pixel-centre coordinates.
 * The nearest category is a strict inside-only gate; bilinear neighbours only
 * feather pixels already classified as hair, so the edit cannot leak outward.
 */
private fun sampleHairMaskCoverage(
    categories: ByteArray,
    maskWidth: Int,
    maskHeight: Int,
    photoWidth: Int,
    photoHeight: Int,
    photoX: Int,
    photoY: Int
): Float {
    if (maskWidth <= 0 || maskHeight <= 0 || photoWidth <= 0 || photoHeight <= 0) return 0f
    val nearestX = (photoX.toLong() * maskWidth / photoWidth).toInt().coerceIn(0, maskWidth - 1)
    val nearestY = (photoY.toLong() * maskHeight / photoHeight).toInt().coerceIn(0, maskHeight - 1)
    if ((categories[nearestY * maskWidth + nearestX].toInt() and 0xFF) != 1) return 0f
    val fx = ((photoX + 0.5f) * maskWidth / photoWidth - 0.5f).coerceIn(0f, (maskWidth - 1).toFloat())
    val fy = ((photoY + 0.5f) * maskHeight / photoHeight - 0.5f).coerceIn(0f, (maskHeight - 1).toFloat())
    val x0 = kotlin.math.floor(fx).toInt()
    val y0 = kotlin.math.floor(fy).toInt()
    val x1 = min(maskWidth - 1, x0 + 1)
    val y1 = min(maskHeight - 1, y0 + 1)
    val tx = fx - x0
    val ty = fy - y0
    // Inline the four category reads in this hot path. The sampler is called
    // for every pixel in several brush regions, so avoiding a local function
    // invocation keeps mask materialization cheaper on mid-range phones.
    val v00 = if ((categories[y0 * maskWidth + x0].toInt() and 0xFF) == 1) 1f else 0f
    val v10 = if ((categories[y0 * maskWidth + x1].toInt() and 0xFF) == 1) 1f else 0f
    val v01 = if ((categories[y1 * maskWidth + x0].toInt() and 0xFF) == 1) 1f else 0f
    val v11 = if ((categories[y1 * maskWidth + x1].toInt() and 0xFF) == 1) 1f else 0f
    val upper = v00 * (1f - tx) + v10 * tx
    val lower = v01 * (1f - tx) + v11 * tx
    val bilinear = (upper * (1f - ty) + lower * ty).coerceIn(0f, 1f)
    return bilinear * bilinear * (3f - 2f * bilinear)
}

/** Local, feathered hair polish brush. Both the stroke and every bilateral sample
 * are constrained to the segmented hair region, so skin/background stay untouched. */
internal fun polishHairStroke(
    source: Bitmap,
    categories: ByteArray,
    maskWidth: Int,
    maskHeight: Int,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled) return source
    val w = source.width
    val h = source.height
    if (w < 3 || h < 3 || categories.isEmpty() || maskWidth <= 0 || maskHeight <= 0 ||
        categories.size.toLong() < maskWidth.toLong() * maskHeight.toLong() ||
        points.isEmpty() || !radius.isFinite() || !strength.isFinite()) return source
    val finitePoints = points.filter { it.x.isFinite() && it.y.isFinite() }
    if (finitePoints.isEmpty()) return source
    // Preserve the end of a long finger gesture when reducing its sample count.
    // Taking the first N points silently dropped the final position after the UI
    // compacted a long path, leaving the last part of the stroke unapplied.
    val safe = if (finitePoints.size <= MAX_BRUSH_CENTERS) {
        finitePoints
    } else {
        val stride = kotlin.math.ceil((finitePoints.size - 1).toDouble() / (MAX_BRUSH_CENTERS - 1)).toInt()
        val reduced = ArrayList<Offset>(MAX_BRUSH_CENTERS)
        for (index in finitePoints.indices step stride) {
            if (reduced.size == MAX_BRUSH_CENTERS - 1) break
            reduced.add(finitePoints[index])
        }
        reduced.add(finitePoints.last())
        reduced
    }
    val r = radius.coerceIn(1f, min(w, h).toFloat())
    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0f) return source

    // Interpolate the path so fast finger movement cannot leave gaps in the polish.
    val centers = ArrayList<Offset>(min(MAX_BRUSH_CENTERS, safe.size * 2))
    centers.add(Offset(safe[0].x.coerceIn(0f, (w - 1).toFloat()), safe[0].y.coerceIn(0f, (h - 1).toFloat())))
    for (i in 1 until safe.size) {
        if (i % 64 == 0) checkCancelled()
        val a = centers.last()
        val b = Offset(safe[i].x.coerceIn(0f, (w - 1).toFloat()), safe[i].y.coerceIn(0f, (h - 1).toFloat()))
        val distance = kotlin.math.hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
        val steps = kotlin.math.ceil(distance / (r * 0.30f).coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        if (steps > MAX_BRUSH_CENTERS - centers.size) throw IllegalArgumentException("Слишком длинный мазок. Разделите приглаживание волос на несколько коротких движений.")
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            centers.add(Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
        }
    }

    val pad = kotlin.math.ceil(r.toDouble()).toInt() + 1
    val left = max(0, (centers.minOf { it.x } - pad).toInt())
    val right = min(w - 1, (centers.maxOf { it.x } + pad).toInt())
    val top = max(0, (centers.minOf { it.y } - pad).toInt())
    val bottom = min(h - 1, (centers.maxOf { it.y } + pad).toInt())
    val rw = right - left + 1
    val rh = bottom - top + 1
    val area = rw.toLong() * rh.toLong()
    if (area <= 0L || area > MAX_BRUSH_REGION_PIXELS) throw IllegalArgumentException("Область приглаживания слишком большая. Используйте несколько коротких мазков.")
    val regionSize = area.toInt()
    val brush = ByteArray(regionSize)
    val featherWidth = (r * 0.32f).coerceAtLeast(1f)
    val radiusSquared = r * r
    for (center in centers) {
        checkCancelled()
        val cx = center.x
        val cy = center.y
        val x0 = max(left, (cx - r).toInt())
        val x1 = min(right, (cx + r).toInt())
        val y0 = max(top, (cy - r).toInt())
        val y1 = min(bottom, (cy + r).toInt())
        for (y in y0..y1) {
            // A wide brush can cover millions of pixels. Check cancellation
            // during rasterization too, not only between path centers.
            if ((y - y0) % 8 == 0) checkCancelled()
            for (x in x0..x1) {
                if ((x - x0) % 256 == 0) checkCancelled()
                val dx = x - cx
                val dy = y - cy
                val d2 = dx * dx + dy * dy
                if (d2 >= radiusSquared) continue
                val distance = sqrt(d2)
                val t = ((r - distance) / featherWidth).coerceIn(0f, 1f)
                val alpha = t * t * (3f - 2f * t) * amount
                val index = (y - top) * rw + x - left
                val previous = (brush[index].toInt() and 0xFF) / 255f
                brush[index] = ((1f - (1f - previous) * (1f - alpha)) * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
    }

    val sourcePatch = IntArray(regionSize)
    source.getPixels(sourcePatch, 0, rw, left, top, rw, rh)
    // Materialize the segmentation once for this bounded brush region.
    // The 3x3 filter can then test center and neighbour pixels with a single
    // byte lookup instead of repeatedly mapping image coordinates to the model grid.
    val hairCoverage = ByteArray(regionSize)
    for (localY in 0 until rh) {
        checkCancelled()
        val rowOffset = localY * rw
        for (localX in 0 until rw) {
            if (localX % 512 == 0) checkCancelled()
            hairCoverage[rowOffset + localX] = (sampleHairMaskCoverage(categories, maskWidth, maskHeight, w, h, left + localX, top + localY) * 255f).toInt().coerceIn(0, 255).toByte()
        }
    }
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val row = IntArray(rw)
        for (y in top..bottom) {
            if ((y - top) % 4 == 0) checkCancelled()
            for (x in left..right) {
                if ((x - left) % 256 == 0) checkCancelled()
                val index = (y - top) * rw + x - left
                val brushAlpha = (brush[index].toInt() and 0xFF) / 255f
                val center = sourcePatch[index]
                val centerHairCoverage = (hairCoverage[index].toInt() and 0xFF) / 255f
                if (brushAlpha <= 0f || centerHairCoverage <= 0.001f) {
                    row[x - left] = center
                    continue
                }
                val cr = Color.red(center).toFloat()
                val cg = Color.green(center).toFloat()
                val cb = Color.blue(center).toFloat()
                // Filter luminance only so hair dye, highlights and natural color
                // variation are not averaged away by the polish brush.
                val centerLuma = 0.299f * cr + 0.587f * cg + 0.114f * cb
                var sumLuma = 0f
                var total = 0f
                var neighbours = 0
                for (oy in -1..1) for (ox in -1..1) {
                    val localX = x - left + ox
                    val localY = y - top + oy
                    if (localX < 0 || localX >= rw || localY < 0 || localY >= rh) continue
                    val neighbourIndex = localY * rw + localX
                    val neighbourHairCoverage = (hairCoverage[neighbourIndex].toInt() and 0xFF) / 255f
                    if (neighbourHairCoverage <= 0.001f) continue
                    val sample = sourcePatch[neighbourIndex]
                    val nr = Color.red(sample).toFloat()
                    val ng = Color.green(sample).toFloat()
                    val nb = Color.blue(sample).toFloat()
                    val sampleLuma = 0.299f * nr + 0.587f * ng + 0.114f * nb
                    val lumaDifference = sampleLuma - centerLuma
                    val spatial = if (ox == 0 && oy == 0) 4f else if (ox == 0 || oy == 0) 2f else 1f
                    val weight = spatial * neighbourHairCoverage / (1f + lumaDifference * lumaDifference / 650f)
                    sumLuma += sampleLuma * weight
                    total += weight
                    neighbours++
                }
                val confidence = (neighbours / 9f).coerceIn(0f, 1f)
                val blend = brushAlpha * centerHairCoverage * confidence * 0.32f
                if (total <= 0f || blend <= 0f) {
                    row[x - left] = center
                } else {
                    val delta = (sumLuma / total - centerLuma) * blend
                    row[x - left] = Color.argb(
                        255,
                        (cr + delta).toInt().coerceIn(0, 255),
                        (cg + delta).toInt().coerceIn(0, 255),
                        (cb + delta).toInt().coerceIn(0, 255)
                    )
                }
            }
            output.setPixels(row, 0, rw, left, y, rw, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}


/** Local soft shine brush restricted to the segmented hair mask. */
internal fun hairShineStroke(
    source: Bitmap,
    categories: ByteArray,
    maskWidth: Int,
    maskHeight: Int,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled || source.width < 1 || source.height < 1 ||
        categories.isEmpty() || maskWidth <= 0 || maskHeight <= 0 ||
        categories.size.toLong() < maskWidth.toLong() * maskHeight.toLong() ||
        points.isEmpty() || !radius.isFinite() || !strength.isFinite() ||
        points.any { !it.x.isFinite() || !it.y.isFinite() }) return source
    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0f) return source
    val w = source.width
    val h = source.height
    val r = radius.coerceIn(2f, min(w, h).toFloat())
    val safe = clampBrushPoints(points, w, h)
    val centers = ArrayList<Offset>()
    centers.add(safe.first())
    for (i in 1 until safe.size) {
        if (i % 64 == 0) checkCancelled()
        val from = safe[i - 1]
        val to = safe[i]
        val distance = kotlin.math.hypot((to.x - from.x).toDouble(), (to.y - from.y).toDouble())
        val stepsDouble = kotlin.math.ceil(distance / (r * 0.28f).coerceAtLeast(1f))
        if (!stepsDouble.isFinite() || stepsDouble > (MAX_BRUSH_CENTERS - centers.size).toDouble()) {
            throw IllegalArgumentException("Слишком длинный мазок блеска. Разделите его на несколько коротких движений.")
        }
        val steps = stepsDouble.toInt().coerceAtLeast(1)
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            centers.add(Offset(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t))
        }
    }
    val pad = kotlin.math.ceil(r.toDouble()).toInt() + 1
    val left = max(0, (centers.minOf { it.x } - pad).toInt())
    val right = min(w - 1, (centers.maxOf { it.x } + pad).toInt())
    val top = max(0, (centers.minOf { it.y } - pad).toInt())
    val bottom = min(h - 1, (centers.maxOf { it.y } + pad).toInt())
    val rw = right - left + 1
    val rh = bottom - top + 1
    val area = rw.toLong() * rh.toLong()
    if (area <= 0L || area > MAX_BRUSH_REGION_PIXELS) {
        throw IllegalArgumentException("Область блеска слишком большая. Уменьшите кисть или разделите мазок.")
    }
    val size = area.toInt()
    val coverage = ByteArray(size)
    val featherWidth = (r * 0.35f).coerceAtLeast(1f)
    val radiusSquared = r * r
    for (center in centers) {
        checkCancelled()
        val x0 = max(left, (center.x - r).toInt())
        val x1 = min(right, (center.x + r).toInt())
        val y0 = max(top, (center.y - r).toInt())
        val y1 = min(bottom, (center.y + r).toInt())
        for (y in y0..y1) {
            if ((y - y0) % 8 == 0) checkCancelled()
            for (x in x0..x1) {
                if ((x - x0) % 256 == 0) checkCancelled()
                val dx = x - center.x
                val dy = y - center.y
                val d2 = dx * dx + dy * dy
                if (d2 >= radiusSquared) continue
                val t = ((r - sqrt(d2)) / featherWidth).coerceIn(0f, 1f)
                val alpha = t * t * (3f - 2f * t) * amount
                val index = (y - top) * rw + x - left
                val previous = (coverage[index].toInt() and 0xFF) / 255f
                coverage[index] = ((1f - (1f - previous) * (1f - alpha)) * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
    }
    val sourcePixels = IntArray(size)
    source.getPixels(sourcePixels, 0, rw, left, top, rw, rh)
    val hairCoverage = ByteArray(size)
    for (y in 0 until rh) {
        if (y % 8 == 0) checkCancelled()
        for (x in 0 until rw) {
            if (x % 512 == 0) checkCancelled()
            hairCoverage[y * rw + x] = (sampleHairMaskCoverage(categories, maskWidth, maskHeight, w, h, left + x, top + y) * 255f).toInt().coerceIn(0, 255).toByte()
        }
    }
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val row = IntArray(rw)
        for (y in 0 until rh) {
            if (y % 4 == 0) checkCancelled()
            for (x in 0 until rw) {
                if (x % 256 == 0) checkCancelled()
                val index = y * rw + x
                val color = sourcePixels[index]
                val alpha = (coverage[index].toInt() and 0xFF) / 255f * ((hairCoverage[index].toInt() and 0xFF) / 255f)
                if (alpha <= 0.001f) {
                    row[x] = color
                    continue
                }
                val red = Color.red(color).toFloat()
                val green = Color.green(color).toFloat()
                val blue = Color.blue(color).toFloat()
                val luma = 0.299f * red + 0.587f * green + 0.114f * blue
                // Keep the shine subtle and preserve the existing strand colour.
                val lift = alpha * (1f - (luma / 255f).coerceIn(0f, 1f)) * 0.16f
                val scale = 1f + lift
                row[x] = Color.argb(255,
                    (red * scale).toInt().coerceIn(0, 255),
                    (green * scale).toInt().coerceIn(0, 255),
                    (blue * scale).toInt().coerceIn(0, 255))
            }
            output.setPixels(row, 0, rw, left, top + y, rw, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

/** Hair-mask-limited bilateral polish. Neighbour samples outside the hair mask are excluded,
 * preventing background/skin colours from bleeding across the hair silhouette. */
internal fun applyHairFinish(source: Bitmap, categories: ByteArray, maskWidth: Int, maskHeight: Int, smoothness: Float, shine: Float, checkCancelled: () -> Unit = {}): Bitmap {
    if (categories.isEmpty() || maskWidth <= 0 || maskHeight <= 0 ||
        categories.size.toLong() < maskWidth.toLong() * maskHeight.toLong()) return source
    val safeSmoothness = smoothness.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val safeShine = shine.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (safeSmoothness <= 0f && safeShine <= 0f) return source
    if (source.isRecycled) return source
    val w = source.width
    val h = source.height
    if (w < 3 || h < 3) return source

    // Hair occupies only a fraction of a portrait. Find its mask bounds first
    // and limit the bilateral pass to that mapped photo rectangle.
    var maskLeft = maskWidth
    var maskRight = -1
    var maskTop = maskHeight
    var maskBottom = -1
    for (my in 0 until maskHeight) {
        if (my % 8 == 0) checkCancelled()
        val row = my * maskWidth
        for (mx in 0 until maskWidth) {
            if (mx % 256 == 0) checkCancelled()
            if ((categories[row + mx].toInt() and 0xFF) == 1) {
                maskLeft = min(maskLeft, mx)
                maskRight = max(maskRight, mx)
                maskTop = min(maskTop, my)
                maskBottom = max(maskBottom, my)
            }
        }
    }
    if (maskRight < maskLeft || maskBottom < maskTop) return source

    // Expand by one mask cell for the 3x3 neighbourhood around the silhouette.
    val left = max(1, ((maskLeft - 1).toLong() * w / maskWidth).toInt())
    val right = min(w - 2, (((maskRight + 2).toLong() * w + maskWidth - 1) / maskWidth).toInt())
    val top = max(1, ((maskTop - 1).toLong() * h / maskHeight).toInt())
    val bottom = min(h - 2, (((maskBottom + 2).toLong() * h + maskHeight - 1) / maskHeight).toInt())
    if (left > right || top > bottom) return source

    // Keep a one-pixel guard band around the edited rectangle for neighbour reads.
    val readLeft = left - 1
    val readTop = top - 1
    val readRight = right + 1
    val readBottom = bottom + 1
    val regionWidth = readRight - readLeft + 1
    val regionHeight = readBottom - readTop + 1
    // ByteArray uses an Int length. Check the product in Long before multiplying
    // so unusually large source images cannot wrap the allocation size negative.
    val regionArea = regionWidth.toLong() * regionHeight.toLong()
    // A compact hair mask can still map to a huge photo rectangle. Bound its
    // auxiliary pixel grid explicitly for memory-constrained Android devices.
    if (regionArea <= 0L || regionArea > MAX_HAIR_FINISH_REGION_PIXELS) return source
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val above = IntArray(regionWidth)
        val current = IntArray(regionWidth)
        val below = IntArray(regionWidth)
        val outputRow = IntArray(regionWidth)
        val smooth = safeSmoothness * 0.38f
        val gloss = safeShine * 0.12f
        val maskX = IntArray(regionWidth) { index ->
            ((readLeft + index).toLong() * maskWidth / w).toInt().coerceIn(0, maskWidth - 1)
        }
        val maskY = IntArray(readBottom - readTop + 1) { index ->
            ((readTop + index).toLong() * maskHeight / h).toInt().coerceIn(0, maskHeight - 1)
        }
        // Build a soft, inside-only hair coverage map. Nearest category remains
        // the safety gate: interpolation can feather pixels already classified as
        // hair, but can never pull the effect across the silhouette into skin.
        val hairCoverage = ByteArray(regionArea.toInt())
        val maskPositionX = FloatArray(regionWidth) { index ->
            ((readLeft + index + 0.5f) * maskWidth / w - 0.5f).coerceIn(0f, (maskWidth - 1).toFloat())
        }
        val maskPositionY = FloatArray(regionHeight) { index ->
            ((readTop + index + 0.5f) * maskHeight / h - 0.5f).coerceIn(0f, (maskHeight - 1).toFloat())
        }
        fun isHair(mx: Int, my: Int): Float =
            if ((categories[my * maskWidth + mx].toInt() and 0xFF) == 1) 1f else 0f
        for (localY in 0 until regionHeight) {
            if (localY % 8 == 0) checkCancelled()
            val py = maskPositionY[localY]
            val y0 = kotlin.math.floor(py).toInt()
            val y1 = min(maskHeight - 1, y0 + 1)
            val fy = py - y0
            val rowOffset = localY * regionWidth
            for (localX in 0 until regionWidth) {
                if ((localX and 255) == 0) checkCancelled()
                val px = maskPositionX[localX]
                val x0 = kotlin.math.floor(px).toInt()
                val x1 = min(maskWidth - 1, x0 + 1)
                val fx = px - x0
                val nearestX = maskX[localX]
                val nearestY = maskY[localY]
                if ((categories[nearestY * maskWidth + nearestX].toInt() and 0xFF) != 1) continue
                val upper = isHair(x0, y0) * (1f - fx) + isHair(x1, y0) * fx
                val lower = isHair(x0, y1) * (1f - fx) + isHair(x1, y1) * fx
                val bilinear = (upper * (1f - fy) + lower * fy).coerceIn(0f, 1f)
                hairCoverage[rowOffset + localX] = (bilinear * bilinear * (3f - 2f * bilinear) * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }

        for (y in top..bottom) {
            if ((y - top) % 4 == 0) checkCancelled()
            source.getPixels(above, 0, regionWidth, readLeft, y - 1, regionWidth, 1)
            source.getPixels(current, 0, regionWidth, readLeft, y, regionWidth, 1)
            source.getPixels(below, 0, regionWidth, readLeft, y + 1, regionWidth, 1)
            current.copyInto(outputRow)
            val localY = y - readTop
            for (localX in 1 until regionWidth - 1) {
                if (localX % 256 == 0) checkCancelled()
                val centerCoverage = (hairCoverage[localY * regionWidth + localX].toInt() and 0xFF) / 255f
                if (centerCoverage <= 0.001f) continue
                val center = current[localX]
                val red = Color.red(center).toFloat()
                val green = Color.green(center).toFloat()
                val blue = Color.blue(center).toFloat()
                var sumR = 0f; var sumG = 0f; var sumB = 0f; var totalWeight = 0f
                var coverageSum = 0f
                for (oy in -1..1) for (ox in -1..1) {
                    val nx = localX + ox
                    val ny = localY + oy
                    val neighbourCoverage = (hairCoverage[ny * regionWidth + nx].toInt() and 0xFF) / 255f
                    if (neighbourCoverage <= 0.001f) continue
                    coverageSum += neighbourCoverage
                    val row = when (oy) { -1 -> above; 0 -> current; else -> below }
                    val color = row[nx]
                    val nr = Color.red(color).toFloat()
                    val ng = Color.green(color).toFloat()
                    val nb = Color.blue(color).toFloat()
                    val dr = nr - red
                    val dg = ng - green
                    val db = nb - blue
                    val colorDistance = dr * dr + dg * dg + db * db
                    val spatial = if (ox == 0 && oy == 0) 4f else if (ox == 0 || oy == 0) 2f else 1f
                    val weight = spatial * neighbourCoverage / (1f + colorDistance / 1500f)
                    sumR += nr * weight
                    sumG += ng * weight
                    sumB += nb * weight
                    totalWeight += weight
                }
                val edgeConfidence = (coverageSum / 9f).coerceIn(0f, 1f)
                val soften = if (totalWeight > 0f) smooth * centerCoverage * edgeConfidence else 0f
                val softR = if (totalWeight > 0f) red + (sumR / totalWeight - red) * soften else red
                val softG = if (totalWeight > 0f) green + (sumG / totalWeight - green) * soften else green
                val softB = if (totalWeight > 0f) blue + (sumB / totalWeight - blue) * soften else blue
                val luminance = 0.299f * red + 0.587f * green + 0.114f * blue
                val highlight = ((luminance - 90f) / 165f).coerceIn(0f, 1f) * gloss * centerCoverage * 255f
                val glossScale = if (luminance > 1f) (luminance + highlight) / luminance else 1f
                outputRow[localX] = Color.argb(
                    255,
                    (red + (softR * glossScale - red) * centerCoverage).toInt().coerceIn(0, 255),
                    (green + (softG * glossScale - green) * centerCoverage).toInt().coerceIn(0, 255),
                    (blue + (softB * glossScale - blue) * centerCoverage).toInt().coerceIn(0, 255)
                )
            }
            output.setPixels(outputRow, 0, regionWidth, readLeft, y, regionWidth, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}


/**
 * Local hair texture recovery/enhancement. A restrained luminance high-pass
 * emphasizes strand separation while preserving the existing hair colour.
 * Every center and neighbour is constrained to the segmented hair region.
 */
internal fun hairTextureStroke(
    source: Bitmap,
    categories: ByteArray,
    maskWidth: Int,
    maskHeight: Int,
    points: List<Offset>,
    radius: Float,
    strength: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    if (source.isRecycled || source.width < 3 || source.height < 3 ||
        categories.isEmpty() || maskWidth <= 0 || maskHeight <= 0 ||
        categories.size.toLong() < maskWidth.toLong() * maskHeight.toLong() ||
        points.isEmpty() || points.any { !it.x.isFinite() || !it.y.isFinite() } ||
        !radius.isFinite() || !strength.isFinite()) return source
    val amount = strength.coerceIn(0f, 1f)
    if (amount <= 0f) return source
    val w = source.width
    val h = source.height
    val r = radius.coerceIn(2f, min(w, h).toFloat())
    val safe = clampBrushPoints(points, w, h)
    val centers = ArrayList<Offset>()
    centers.add(safe.first())
    for (i in 1 until safe.size) {
        if (i % 64 == 0) checkCancelled()
        val from = safe[i - 1]
        val to = safe[i]
        val distance = kotlin.math.hypot((to.x - from.x).toDouble(), (to.y - from.y).toDouble())
        val required = kotlin.math.ceil(distance / (r * 0.30f).coerceAtLeast(1f))
        if (!required.isFinite() || required > (MAX_BRUSH_CENTERS - centers.size).toDouble()) {
            throw IllegalArgumentException("Слишком длинный мазок текстуры. Разделите его на несколько коротких движений.")
        }
        val steps = required.toInt().coerceAtLeast(1)
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            centers.add(Offset(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t))
        }
    }
    val pad = kotlin.math.ceil(r.toDouble()).toInt() + 1
    val left = max(0, (centers.minOf { it.x } - pad).toInt())
    val right = min(w - 1, (centers.maxOf { it.x } + pad).toInt())
    val top = max(0, (centers.minOf { it.y } - pad).toInt())
    val bottom = min(h - 1, (centers.maxOf { it.y } + pad).toInt())
    val rw = right - left + 1
    val rh = bottom - top + 1
    val area = rw.toLong() * rh.toLong()
    if (area <= 0L || area > MAX_BRUSH_REGION_PIXELS) {
        throw IllegalArgumentException("Область усиления текстуры слишком большая. Используйте несколько коротких мазков.")
    }
    val size = area.toInt()
    val coverage = ByteArray(size)
    val radiusSquared = r * r
    val feather = (r * 0.34f).coerceAtLeast(1f)
    for (center in centers) {
        checkCancelled()
        val x0 = max(left, (center.x - r).toInt())
        val x1 = min(right, (center.x + r).toInt())
        val y0 = max(top, (center.y - r).toInt())
        val y1 = min(bottom, (center.y + r).toInt())
        for (y in y0..y1) {
            if ((y - y0) % 8 == 0) checkCancelled()
            for (x in x0..x1) {
                if ((x - x0) % 256 == 0) checkCancelled()
                val dx = x - center.x
                val dy = y - center.y
                val d2 = dx * dx + dy * dy
                if (d2 >= radiusSquared) continue
                val t = ((r - sqrt(d2)) / feather).coerceIn(0f, 1f)
                val alpha = t * t * (3f - 2f * t) * amount
                val index = (y - top) * rw + x - left
                val previous = (coverage[index].toInt() and 0xFF) / 255f
                coverage[index] = ((1f - (1f - previous) * (1f - alpha)) * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
    }
    val pixels = IntArray(size)
    source.getPixels(pixels, 0, rw, left, top, rw, rh)
    val hair = ByteArray(size)
    for (y in 0 until rh) {
        checkCancelled()
        for (x in 0 until rw) {
            if (x % 512 == 0) checkCancelled()
            hair[y * rw + x] = (sampleHairMaskCoverage(categories, maskWidth, maskHeight, w, h, left + x, top + y) * 255f).toInt().coerceIn(0, 255).toByte()
        }
    }
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val row = IntArray(rw)
        for (y in 0 until rh) {
            if (y % 4 == 0) checkCancelled()
            for (x in 0 until rw) {
                if (x % 256 == 0) checkCancelled()
                val index = y * rw + x
                val center = pixels[index]
                val brush = (coverage[index].toInt() and 0xFF) / 255f
                val centerHairCoverage = (hair[index].toInt() and 0xFF) / 255f
                if (brush <= 0f || centerHairCoverage <= 0.001f) {
                    row[x] = center
                    continue
                }
                val cr = Color.red(center).toFloat()
                val cg = Color.green(center).toFloat()
                val cb = Color.blue(center).toFloat()
                val centerLuma = 0.2126f * cr + 0.7152f * cg + 0.0722f * cb
                var sum = 0f
                var total = 0f
                var neighbourCount = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx !in 0 until rw || ny !in 0 until rh) continue
                    val neighbourIndex = ny * rw + nx
                    val neighbourHairCoverage = (hair[neighbourIndex].toInt() and 0xFF) / 255f
                    if (neighbourHairCoverage <= 0.001f) continue
                    val sample = pixels[neighbourIndex]
                    val luma = 0.2126f * Color.red(sample) + 0.7152f * Color.green(sample) + 0.0722f * Color.blue(sample)
                    val difference = luma - centerLuma
                    val spatial = if (dx == 0 && dy == 0) 4f else if (dx == 0 || dy == 0) 2f else 1f
                    val weight = spatial * neighbourHairCoverage / (1f + difference * difference / 900f)
                    sum += luma * weight
                    total += weight
                    neighbourCount++
                }
                val confidence = (neighbourCount / 9f).coerceIn(0f, 1f)
                // Limit gain on low-contrast areas to prevent amplifying sensor noise.
                val highPass = centerLuma - if (total > 0f) sum / total else centerLuma
                // Keep the effect visible at the moderate default brush strength while
                // scaling with actual local strand contrast. The mask and feathered brush
                // still bound every changed pixel to the painted hair region.
                val textureGain = (2.4f + kotlin.math.abs(highPass) * 0.15f).coerceAtMost(4f)
                val delta = highPass * brush * centerHairCoverage * confidence * textureGain
                row[x] = Color.argb(Color.alpha(center),
                    (cr + delta).toInt().coerceIn(0, 255),
                    (cg + delta).toInt().coerceIn(0, 255),
                    (cb + delta).toInt().coerceIn(0, 255))
            }
            output.setPixels(row, 0, rw, left, top + y, rw, 1)
        }
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}
