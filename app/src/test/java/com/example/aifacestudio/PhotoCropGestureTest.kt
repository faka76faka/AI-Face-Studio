package com.example.aifacestudio

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoCropGestureTest {
    @Test
    fun pinchZoomIsClampedToEditorRange() {
        val zoomIn = updatePhotoCropGesture(1f, 0f, 0f, 0f, 0f, 400f, 600f, 9f)
        assertEquals(2.2f, zoomIn.zoom, 0.0001f)
        val zoomOut = updatePhotoCropGesture(2f, 0.2f, -0.2f, 0f, 0f, 400f, 600f, 0.01f)
        assertEquals(1f, zoomOut.zoom, 0.0001f)
        assertEquals(0f, zoomOut.offsetX, 0.0001f)
        assertEquals(0f, zoomOut.offsetY, 0.0001f)
    }

    @Test
    fun draggingImageRightMovesCropWindowLeft() {
        val result = updatePhotoCropGesture(2f, 0f, 0f, 40f, 0f, 400f, 600f, 1f)
        assertEquals(-0.4f, result.offsetX, 0.0001f)
        assertEquals(0f, result.offsetY, 0.0001f)
    }

    @Test
    fun draggingImageDownMovesCropWindowUp() {
        val result = updatePhotoCropGesture(2f, 0f, 0f, 0f, 60f, 400f, 600f, 1f)
        assertEquals(-0.4f, result.offsetY, 0.0001f)
        assertEquals(0f, result.offsetX, 0.0001f)
    }

    @Test
    fun cropOffsetsNeverEscapeValidRange() {
        val result = updatePhotoCropGesture(2.2f, 0.95f, -0.95f, -900f, 900f, 300f, 500f, 1f)
        assertEquals(1f, result.offsetX, 0.0001f)
        assertEquals(-1f, result.offsetY, 0.0001f)
    }

    @Test
    fun invalidViewportAndDeltasAreIgnoredSafely() {
        val result = updatePhotoCropGesture(1.5f, 0.25f, -0.25f, Float.NaN, 20f, 0f, Float.NaN, Float.NaN)
        assertEquals(1.5f, result.zoom, 0.0001f)
        assertEquals(0.25f, result.offsetX, 0.0001f)
        assertEquals(-0.25f, result.offsetY, 0.0001f)
    }

    @Test
    fun zoomingAtOneToOneResetsStaleOffsets() {
        val result = updatePhotoCropGesture(1.2f, 0.8f, -0.8f, 0f, 0f, 400f, 600f, 0.5f)
        assertEquals(1f, result.zoom, 0.0001f)
        assertEquals(0f, result.offsetX, 0.0001f)
        assertEquals(0f, result.offsetY, 0.0001f)
    }
}
