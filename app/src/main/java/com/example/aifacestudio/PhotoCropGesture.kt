package com.example.aifacestudio

import kotlin.math.max

internal data class PhotoCropGestureUpdate(
    val zoom: Float,
    val offsetX: Float,
    val offsetY: Float
)

/**
 * Converts pinch and drag deltas from the preview surface into crop-window state.
 * Dragging the image right/down moves the crop window in the opposite direction.
 */
internal fun updatePhotoCropGesture(
    currentZoom: Float,
    currentOffsetX: Float,
    currentOffsetY: Float,
    panX: Float,
    panY: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    zoomChange: Float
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
    // One full offset unit moves the crop window by half of its available travel.
    val travelX = max(1f - 1f / nextZoom, 0.001f)
    val travelY = max(1f - 1f / nextZoom, 0.001f)
    val nextX = (oldX - 2f * panX / (width * travelX)).coerceIn(-1f, 1f)
    val nextY = (oldY - 2f * panY / (height * travelY)).coerceIn(-1f, 1f)
    return PhotoCropGestureUpdate(nextZoom, nextX, nextY)
}
