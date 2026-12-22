package com.example.aifacestudio

/**
 * Geometry-only key used to keep detected faces in a deterministic order.
 * Coordinates are in the source image's pixel space.
 */
internal data class FaceOrderBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Long get() = (right.toLong() - left.toLong()).coerceAtLeast(0L)
    val height: Long get() = (bottom.toLong() - top.toLong()).coerceAtLeast(0L)
    val area: Long get() = width * height
}

/**
 * Returns source indices in stable visual order. Faces are ordered from top to
 * bottom, then left to right. Geometry-based tie breakers make coincident or
 * overlapping detections deterministic without changing their original data.
 */
internal fun orderFaceIndices(bounds: List<FaceOrderBounds>): List<Int> =
    bounds.indices.sortedWith(
        compareBy<Int> { bounds[it].top }
            .thenBy { bounds[it].left }
            .thenByDescending { bounds[it].area }
            .thenBy { bounds[it].bottom }
            .thenBy { bounds[it].right }
            .thenBy { it }
    )
