package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max

/**
 * Subtle background-only finishing driven by the existing person confidence mask.
 * Confidence is foreground probability: low values affect the background.
 */
internal fun applyPortraitBackgroundFinish(
    source: Bitmap,
    confidence: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
    exposure: Float,
    saturation: Float,
    warmth: Float,
    checkCancelled: () -> Unit = {},
    hueShift: Float = 0f,
    contrast: Float = 0f
): Bitmap {
    val ev = exposure.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val sat = saturation.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val warm = warmth.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val hue = hueShift.takeIf { it.isFinite() }?.coerceIn(-45f, 45f) ?: 0f
    val con = contrast.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    if (abs(ev) < 0.001f && abs(sat) < 0.001f && abs(warm) < 0.001f &&
        abs(hue) < 0.01f && abs(con) < 0.001f) return source
    val width = source.width
    val height = source.height
    val area = maskWidth.toLong() * maskHeight.toLong()
    if (width <= 0 || height <= 0 || maskWidth <= 0 || maskHeight <= 0 ||
        area <= 0L || area > confidence.size.toLong()) return source
    // If every valid mask sample is already fully foreground, the background
    // weight is zero everywhere. Skip the full-frame copy and pixel pass.
    var hasEditableBackground = false
    for (index in 0 until area.toInt()) {
        val value = confidence[index]
        if (value.isFinite() && value < 0.74f) {
            hasEditableBackground = true
            break
        }
    }
    if (!hasEditableBackground) return source

    // Precompute person-mask interpolation coordinates once per image axis.
    // This avoids repeating scaling, clamping and integer conversion for every
    // photo pixel in the full-resolution background finishing pass.
    val maskX0 = IntArray(width)
    val maskX1 = IntArray(width)
    val maskFx = FloatArray(width)
    for (x in 0 until width) {
        val position = ((x + 0.5f) * maskWidth / width - 0.5f).coerceIn(0f, (maskWidth - 1).toFloat())
        val lower = position.toInt()
        maskX0[x] = lower
        maskX1[x] = (lower + 1).coerceAtMost(maskWidth - 1)
        maskFx[x] = position - lower
    }
    val maskY0 = IntArray(height)
    val maskY1 = IntArray(height)
    val maskFy = FloatArray(height)
    for (y in 0 until height) {
        val position = ((y + 0.5f) * maskHeight / height - 0.5f).coerceIn(0f, (maskHeight - 1).toFloat())
        val lower = position.toInt()
        maskY0[y] = lower
        maskY1[y] = (lower + 1).coerceAtMost(maskHeight - 1)
        maskFy[y] = position - lower
    }
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    val exposureScale = 0.20f
    val saturationScale = 0.42f
    val warmthScale = 10f
    var keepOutput = false
    try {
        val row = IntArray(width)
        val hsv = FloatArray(3)
        for (y in 0 until height) {
            if ((y and 7) == 0) checkCancelled()
            source.getPixels(row, 0, width, 0, y, width, 1)
            val row0 = maskY0[y] * maskWidth
            val row1 = maskY1[y] * maskWidth
            val fy = maskFy[y]
            val inverseFy = 1f - fy
            for (x in 0 until width) {
                if ((x and 255) == 0) checkCancelled()
                val fx = maskFx[x]
                val inverseFx = 1f - fx
                val i00 = confidence[row0 + maskX0[x]]
                val i10 = confidence[row0 + maskX1[x]]
                val i01 = confidence[row1 + maskX0[x]]
                val i11 = confidence[row1 + maskX1[x]]
                // Invalid model values are treated as foreground for safety.
                val raw = if (i00.isFinite() && i10.isFinite() && i01.isFinite() && i11.isFinite()) {
                    val top = i00 * inverseFx + i10 * fx
                    val bottom = i01 * inverseFx + i11 * fx
                    top * inverseFy + bottom * fy
                } else 1f
                val foregroundLinear = ((raw.coerceIn(0f, 1f) - 0.26f) / 0.48f).coerceIn(0f, 1f)
                // Feather background-only colour and exposure adjustments at
                // the subject boundary. This avoids a visible colour seam and
                // protects fine hair edges from abrupt tonal changes.
                val foreground = foregroundLinear * foregroundLinear * (3f - 2f * foregroundLinear)
                val background = 1f - foreground
                if (background <= 0.005f) continue

                val pixel = row[x]
                val red = Color.red(pixel).toFloat()
                val green = Color.green(pixel).toFloat()
                val blue = Color.blue(pixel).toFloat()
                val luma = 0.2126f * red + 0.7152f * green + 0.0722f * blue
                val exposureGain = (1f + ev * exposureScale * background).coerceIn(0.72f, 1.28f)
                val saturationMix = sat * saturationScale * background
                val warmthShift = warm * warmthScale * background
                val contrastGain = (1f + con * 0.42f * background).coerceIn(0.72f, 1.28f)
                var r = (((luma + (red - luma) * (1f + saturationMix) + warmthShift) * exposureGain - 128f) * contrastGain + 128f)
                    .toInt().coerceIn(0, 255)
                var g = (((luma + (green - luma) * (1f + saturationMix)) * exposureGain - 128f) * contrastGain + 128f)
                    .toInt().coerceIn(0, 255)
                var b = (((luma + (blue - luma) * (1f + saturationMix) - warmthShift) * exposureGain - 128f) * contrastGain + 128f)
                    .toInt().coerceIn(0, 255)
                val effectiveHue = hue * background
                if (abs(effectiveHue) > 0.01f) {
                    Color.RGBToHSV(r, g, b, hsv)
                    hsv[0] = (hsv[0] + effectiveHue + 360f) % 360f
                    val shifted = Color.HSVToColor(Color.alpha(pixel), hsv)
                    r = Color.red(shifted)
                    g = Color.green(shifted)
                    b = Color.blue(shifted)
                }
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
