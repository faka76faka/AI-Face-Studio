package com.example.aifacestudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoCropPresetsTest {
    @Test
    fun zoomPresetsAreOrderedAndWithinEditorBounds() {
        assertEquals(6, PHOTO_CROP_ZOOM_PRESETS.size)
        assertEquals(1f, PHOTO_CROP_ZOOM_PRESETS.first(), 0.0001f)
        assertEquals(2.2f, PHOTO_CROP_ZOOM_PRESETS.last(), 0.0001f)
        assertTrue(PHOTO_CROP_ZOOM_PRESETS.zipWithNext().all { (a, b) -> b > a })
        assertTrue(PHOTO_CROP_ZOOM_PRESETS.all { it in 1f..2.2f })
    }

    @Test
    fun cropGuideModesExposeExpectedCompositionLines() {
        assertEquals(listOf(1f / 3f, 2f / 3f), PhotoCropGuide.THIRDS.fractions)
        assertEquals(listOf(0.382f, 0.618f), PhotoCropGuide.GOLDEN.fractions)
        assertEquals(listOf(0.5f), PhotoCropGuide.CENTER.fractions)
        assertTrue(PhotoCropGuide.DIAGONAL.diagonal)
        assertTrue(PhotoCropGuide.entries.all { it.title.isNotBlank() })
    }

    @Test
    fun centerCommandClearsOffsetsWithoutChangingValidZoom() {
        val result = centerPhotoCrop(1.75f)
        assertEquals(1.75f, result.zoom, 0.0001f)
        assertEquals(0f, result.offsetX, 0.0001f)
        assertEquals(0f, result.offsetY, 0.0001f)
    }

    @Test
    fun centerCommandSanitizesInvalidZoom() {
        assertEquals(1f, centerPhotoCrop(Float.NaN).zoom, 0.0001f)
        assertEquals(2.2f, centerPhotoCrop(99f).zoom, 0.0001f)
        assertEquals(1f, centerPhotoCrop(-3f).zoom, 0.0001f)
    }
    @Test
    fun centerCommandPreservesZoomAtBothSupportedLimits() {
        assertEquals(1f, centerPhotoCrop(1f).zoom, 0.0001f)
        assertEquals(2.2f, centerPhotoCrop(2.2f).zoom, 0.0001f)
    }

}
