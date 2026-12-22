package com.example.aifacestudio

import kotlin.math.max

internal data class PhotoCropGestureUpdate(val zoom: Float, val offsetX: Float, val offsetY: Float)

internal fun updatePhotoCropGesture(
    currentZoom: Float, currentOffsetX: Float, currentOffsetY: Float,
    panX: Float, panY: Float, viewportWidth: Float, viewportHeight: Float, zoomChange: Float
): PhotoCropGestureUpdate {
    val zoom = currentZoom.takeIf { it.isFinite() }?.coerceIn(1f, 2.2f) ?: 1f
    val safeZoomChange = zoomChange.takeIf { it.isFinite() && it > 0f } ?: 1f
    val nextZoom = (zoom * safeZoomChange).coerceIn(1f, 2.2f)
    val oldX = currentOffsetX.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val oldY = currentOffsetY.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val width = viewportWidth.takeIf { it.isFinite() && it > 0f } ?: 0f
    val height = viewportHeight.takeIf { it.isFinite() && it > 0f } ?: 0f
    if (nextZoom <= 1.001f || width <= 0f || height <= 0f) {
        return PhotoCropGestureUpdate(nextZoom, if (nextZoom <= 1.001f) 0f else oldX, if (nextZoom <= 1.001f) 0f else oldY)
    }
    val travel = max(1f - 1f / nextZoom, 0.001f)
    val dx = panX.takeIf { it.isFinite() } ?: 0f
    val dy = panY.takeIf { it.isFinite() } ?: 0f
    return PhotoCropGestureUpdate(
        nextZoom,
        (oldX - 2f * dx / (width * travel)).coerceIn(-1f, 1f),
        (oldY - 2f * dy / (height * travel)).coerceIn(-1f, 1f)
    )
}
