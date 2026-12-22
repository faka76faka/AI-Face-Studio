package com.example.aifacestudio

internal data class PreviewDimensions(val width: Int, val height: Int)

/**
 * Bound interactive preview work to a predictable pixel budget.
 * Small photos remain at native resolution; large photos are reduced without
 * changing aspect ratio or ever being enlarged.
 */
internal fun calculatePreviewDimensions(
    sourceWidth: Int,
    sourceHeight: Int,
    maxDimension: Int = 1024
): PreviewDimensions {
    require(sourceWidth > 0 && sourceHeight > 0) { "Source dimensions must be positive" }
    require(maxDimension > 0) { "Maximum dimension must be positive" }
    val largest = maxOf(sourceWidth, sourceHeight)
    if (largest <= maxDimension) return PreviewDimensions(sourceWidth, sourceHeight)
    val scale = maxDimension.toDouble() / largest.toDouble()
    return PreviewDimensions(
        width = (sourceWidth * scale).toInt().coerceAtLeast(1),
        height = (sourceHeight * scale).toInt().coerceAtLeast(1)
    )
}
