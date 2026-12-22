package com.example.aifacestudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceOrderingTest {

    @Test
    fun facesAreOrderedTopToBottomThenLeftToRight() {
        val bounds = listOf(
            FaceOrderBounds(220, 20, 300, 120),
            FaceOrderBounds(20, 20, 100, 120),
            FaceOrderBounds(30, 180, 110, 280),
            FaceOrderBounds(140, 20, 210, 110)
        )

        assertEquals(listOf(1, 3, 0, 2), orderFaceIndices(bounds))
    }

    @Test
    fun overlappingFacesKeepDeterministicGeometryTieBreakers() {
        val bounds = listOf(
            FaceOrderBounds(40, 30, 120, 130),
            FaceOrderBounds(40, 30, 150, 150),
            FaceOrderBounds(40, 30, 120, 130)
        )

        assertEquals(listOf(1, 0, 2), orderFaceIndices(bounds))
    }

    @Test
    fun identicalBoundsRetainOriginalOrder() {
        val bounds = List(4) { FaceOrderBounds(10, 10, 90, 90) }

        assertEquals(listOf(0, 1, 2, 3), orderFaceIndices(bounds))
    }

    @Test
    fun invalidOrEmptyBoundsRemainSafeAndDeterministic() {
        val bounds = listOf(
            FaceOrderBounds(0, 0, 0, 0),
            FaceOrderBounds(5, 5, 2, 2),
            FaceOrderBounds(-10, -10, 20, 20)
        )

        assertEquals(listOf(2, 0, 1), orderFaceIndices(bounds))
        assertEquals(emptyList<Int>(), orderFaceIndices(emptyList()))
    }

    @Test
    fun settingsFollowFaceWhenDetectorOrderChanges() {
        val previous = listOf(FaceOrderBounds(10, 10, 110, 130), FaceOrderBounds(220, 15, 320, 135))
        val next = listOf(FaceOrderBounds(222, 16, 322, 136), FaceOrderBounds(12, 11, 112, 131))
        val association = associateFaceSettings(previous, listOf("left-person", "right-person"), next, 0) { "default" }
        assertEquals(listOf("right-person", "left-person"), association.settings)
        assertEquals(1, association.selectedIndex)
    }

    @Test
    fun newFaceGetsDefaultWithoutShiftingExistingFaceSettings() {
        val association = associateFaceSettings(
            listOf(FaceOrderBounds(10, 10, 110, 130)), listOf("edited"),
            listOf(FaceOrderBounds(220, 10, 320, 130), FaceOrderBounds(11, 10, 111, 130)), 0
        ) { "default" }
        assertEquals(listOf("default", "edited"), association.settings)
        assertEquals(1, association.selectedIndex)
    }

    @Test
    fun removedSelectedFaceClearsSelection() {
        val association = associateFaceSettings(
            listOf(FaceOrderBounds(10, 10, 110, 130), FaceOrderBounds(220, 10, 320, 130)),
            listOf("first", "second"), listOf(FaceOrderBounds(12, 10, 112, 130)), 1
        ) { "default" }
        assertEquals(listOf("first"), association.settings)
        assertEquals(-1, association.selectedIndex)
    }

    @Test
    fun emptyDetectionClearsFaceSettingsAndSelection() {
        val association = associateFaceSettings(
            listOf(FaceOrderBounds(0, 0, 100, 100)), listOf("edited"), emptyList(), 0
        ) { "default" }
        assertEquals(emptyList<String>(), association.settings)
        assertEquals(-1, association.selectedIndex)
    }

    @Test
    fun overlappingFacesAssignSharedPixelsToNearestFace() {
        val bounds = listOf(
            FaceOrderBounds(0, 0, 100, 100),
            FaceOrderBounds(60, 0, 160, 100)
        )
        assertTrue(faceOwnsPixel(bounds, 0, 40, 50))
        assertTrue(faceOwnsPixel(bounds, 1, 120, 50))
        // Equal normalized distance: stable lower index owns the shared pixel.
        assertTrue(faceOwnsPixel(bounds, 0, 80, 50))
        assertFalse(faceOwnsPixel(bounds, 1, 80, 50))
    }

    @Test
    fun overlappingFaceTieIsResolvedByStableIndex() {
        val bounds = listOf(
            FaceOrderBounds(0, 0, 100, 100),
            FaceOrderBounds(60, 0, 160, 100)
        )
        assertTrue(faceOwnsPixel(bounds, 0, 80, 50))
        assertFalse(faceOwnsPixel(bounds, 1, 80, 50))
    }

    @Test
    fun pixelOutsideOwnerEllipseIsRejected() {
        val bounds = listOf(FaceOrderBounds(10, 10, 90, 90))
        assertFalse(faceOwnsPixel(bounds, 0, 95, 50))
        assertFalse(faceOwnsPixel(bounds, -1, 50, 50))
    }
}
