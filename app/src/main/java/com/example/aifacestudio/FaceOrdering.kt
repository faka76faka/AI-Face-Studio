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
/** Carry per-face editor state across detector refreshes without relying on result order. */
internal data class FaceSettingsAssociation<T>(val settings: List<T>, val selectedIndex: Int)

internal fun <T> associateFaceSettings(
    previousBounds: List<FaceOrderBounds>,
    previousSettings: List<T>,
    nextBounds: List<FaceOrderBounds>,
    selectedPreviousIndex: Int,
    defaultValue: () -> T
): FaceSettingsAssociation<T> {
    if (nextBounds.isEmpty()) return FaceSettingsAssociation(emptyList(), -1)
    if (previousBounds.isEmpty() || previousSettings.isEmpty()) {
        return FaceSettingsAssociation(List(nextBounds.size) { defaultValue() }, -1)
    }
    data class Candidate(val oldIndex: Int, val newIndex: Int, val score: Float)
    val candidates = ArrayList<Candidate>()
    for (oldIndex in previousBounds.indices) {
        val old = previousBounds[oldIndex]
        if (oldIndex >= previousSettings.size || old.width <= 0L || old.height <= 0L) continue
        val oldCx = (old.left.toDouble() + old.right.toDouble()) / 2.0
        val oldCy = (old.top.toDouble() + old.bottom.toDouble()) / 2.0
        for (newIndex in nextBounds.indices) {
            val next = nextBounds[newIndex]
            if (next.width <= 0L || next.height <= 0L) continue
            val iw = (minOf(old.right, next.right).toLong() - maxOf(old.left, next.left).toLong()).coerceAtLeast(0L)
            val ih = (minOf(old.bottom, next.bottom).toLong() - maxOf(old.top, next.top).toLong()).coerceAtLeast(0L)
            val intersection = iw.toDouble() * ih.toDouble()
            val union = old.area.toDouble() + next.area.toDouble() - intersection
            val iou = if (union > 0.0) (intersection / union).toFloat() else 0f
            val nextCx = (next.left.toDouble() + next.right.toDouble()) / 2.0
            val nextCy = (next.top.toDouble() + next.bottom.toDouble()) / 2.0
            val scale = maxOf(old.width, old.height, next.width, next.height).toDouble().coerceAtLeast(1.0)
            val distance = (kotlin.math.hypot(oldCx - nextCx, oldCy - nextCy) / scale).toFloat()
            if (iou >= 0.12f || distance <= 0.38f) candidates += Candidate(oldIndex, newIndex, iou * 2f - distance)
        }
    }
    val oldUsed = BooleanArray(previousBounds.size)
    val newUsed = BooleanArray(nextBounds.size)
    val result = MutableList(nextBounds.size) { defaultValue() }
    val oldToNew = IntArray(previousBounds.size) { -1 }
    candidates.sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.oldIndex }.thenBy { it.newIndex })
        .forEach { candidate ->
            if (!oldUsed[candidate.oldIndex] && !newUsed[candidate.newIndex]) {
                oldUsed[candidate.oldIndex] = true
                newUsed[candidate.newIndex] = true
                result[candidate.newIndex] = previousSettings[candidate.oldIndex]
                oldToNew[candidate.oldIndex] = candidate.newIndex
            }
        }
    return FaceSettingsAssociation(result, oldToNew.getOrNull(selectedPreviousIndex) ?: -1)
}

/**
 * Resolves overlapping face regions to the closest normalized face centre.
 * Distances are normalized independently by each face's half-width/height,
 * so differently sized faces compete fairly. Ties retain the lower stable index.
 */
internal fun faceOwnsPixel(
    bounds: List<FaceOrderBounds>,
    ownerIndex: Int,
    x: Int,
    y: Int
): Boolean {
    if (ownerIndex !in bounds.indices) return false
    val owner = bounds[ownerIndex]
    if (owner.width <= 0L || owner.height <= 0L) return false
    fun distance(face: FaceOrderBounds): Double {
        if (face.width <= 0L || face.height <= 0L) return Double.POSITIVE_INFINITY
        val halfWidth = face.width.toDouble() * 0.5
        val halfHeight = face.height.toDouble() * 0.5
        val dx = (x.toDouble() - (face.left.toDouble() + face.right.toDouble()) * 0.5) / halfWidth
        val dy = (y.toDouble() - (face.top.toDouble() + face.bottom.toDouble()) * 0.5) / halfHeight
        return dx * dx + dy * dy
    }
    val ownerDistance = distance(owner)
    if (ownerDistance > 1.0) return false
    for (index in bounds.indices) {
        if (index == ownerIndex) continue
        val otherDistance = distance(bounds[index])
        if (otherDistance < ownerDistance || (otherDistance == ownerDistance && index < ownerIndex)) return false
    }
    return true
}
