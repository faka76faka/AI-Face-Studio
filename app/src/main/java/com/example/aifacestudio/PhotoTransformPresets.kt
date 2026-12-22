package com.example.aifacestudio

internal fun normalizePhotoRotation(degrees: Float): Float {
    if (!degrees.isFinite()) return 0f
    return ((degrees % 360f + 540f) % 360f) - 180f
}

internal fun adjustPhotoStraighten(current: Float, delta: Float): Float {
    if (!current.isFinite()) return 0f
    val safeCurrent = current.coerceIn(-15f, 15f)
    val safeDelta = delta.takeIf { it.isFinite() } ?: 0f
    return (safeCurrent + safeDelta).coerceIn(-15f, 15f)
}
