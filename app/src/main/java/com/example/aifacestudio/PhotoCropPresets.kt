package com.example.aifacestudio

internal val PHOTO_CROP_ZOOM_PRESETS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 2.2f)

internal enum class PhotoCropGuide(
    val title: String,
    val fractions: List<Float>,
    val diagonal: Boolean = false
) {
    THIRDS("Трети", listOf(1f / 3f, 2f / 3f)),
    GOLDEN("Золотое сечение", listOf(0.382f, 0.618f)),
    CENTER("Центр", listOf(0.5f)),
    DIAGONAL("Диагонали", emptyList(), diagonal = true)
}

internal fun centerPhotoCrop(currentZoom: Float): PhotoCropGestureUpdate {
    val safeZoom = currentZoom.takeIf { it.isFinite() }?.coerceIn(1f, 2.2f) ?: 1f
    return PhotoCropGestureUpdate(safeZoom, 0f, 0f)
}
