package com.example.aifacestudio

internal val PHOTO_CROP_ZOOM_PRESETS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 2.2f)

internal fun centerPhotoCrop(currentZoom: Float): PhotoCropGestureUpdate {
    val safeZoom = currentZoom.takeIf { it.isFinite() }?.coerceIn(1f, 2.2f) ?: 1f
    return PhotoCropGestureUpdate(safeZoom, 0f, 0f)
}
