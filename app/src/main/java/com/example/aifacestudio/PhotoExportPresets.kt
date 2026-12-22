package com.example.aifacestudio

internal data class PhotoExportSizePreset(val label: String, val maxDimension: Int)

internal val PHOTO_EXPORT_SIZE_PRESETS = listOf(
    PhotoExportSizePreset("Оригинал", 0),
    PhotoExportSizePreset("16 Мп", 4898),
    PhotoExportSizePreset("12 Мп", 4000),
    PhotoExportSizePreset("8 Мп", 3264),
    PhotoExportSizePreset("4 Мп", 2304),
    PhotoExportSizePreset("2 Мп", 1600),
    PhotoExportSizePreset("1 Мп", 1024)
)

internal fun normalizePhotoExportQuality(quality: Int): Int = quality.coerceIn(60, 100)

internal fun calculatePhotoExportSize(width: Int, height: Int, maxDimension: Int): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return 1 to 1
    if (maxDimension <= 0 || maxOf(width, height) <= maxDimension) return width to height
    val scale = maxDimension.toFloat() / maxOf(width, height).toFloat()
    return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
}
