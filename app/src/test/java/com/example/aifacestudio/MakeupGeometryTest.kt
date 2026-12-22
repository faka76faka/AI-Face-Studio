package com.example.aifacestudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MakeupGeometryTest {

    @Test
    fun underEyeCoveragePeaksBelowTheDetectedEye() {
        val peak = underEyeCoverage(50f, 57.5f, 50f, 50f, 100f, 100f)
        assertEquals(1f, peak, 0.0001f)
        assertEquals(0f, underEyeCoverage(50f, 50f, 50f, 50f, 100f, 100f), 0.0001f)
    }

    @Test
    fun underEyeCoverageIsIndependentAndSymmetricForBothEyes() {
        val left = underEyeCoverage(30f, 57.5f, 30f, 50f, 100f, 100f)
        val right = underEyeCoverage(70f, 57.5f, 70f, 50f, 100f, 100f)
        assertEquals(left, right, 0.0001f)
        assertEquals(1f, left, 0.0001f)
    }

    @Test
    fun underEyeCoverageFadesOutsideItsLocalArea() {
        assertEquals(0f, underEyeCoverage(80f, 57.5f, 50f, 50f, 100f, 100f), 0.0001f)
        assertEquals(0f, underEyeCoverage(50f, 30f, 50f, 50f, 100f, 100f), 0.0001f)
    }

    @Test
    fun underEyeCoverageRejectsInvalidGeometry() {
        assertEquals(0f, underEyeCoverage(Float.NaN, 1f, 1f, 1f, 100f, 100f), 0f)
        assertEquals(0f, underEyeCoverage(1f, 1f, 1f, 1f, 0f, 100f), 0f)
    }

    @Test
    fun polygonScanlineBoundsClipPixelsToFaceOval() {
        val polygon = listOf(2f to 2f, 8f to 2f, 8f to 8f, 2f to 8f)
        val bounds = createPolygonScanlineBounds(polygon, 0, 9, 10)
        assertNotNull(bounds)
        assertTrue(bounds!!.contains(2, 2))
        assertTrue(bounds.contains(7, 7))
        assertFalse(bounds.contains(1, 4))
        assertFalse(bounds.contains(8, 4))
        assertFalse(bounds.contains(4, 8))
    }

    @Test
    fun invalidPolygonReturnsNoBounds() {
        assertNull(createPolygonScanlineBounds(emptyList(), 0, 5, 10))
        assertNull(createPolygonScanlineBounds(listOf(1f to 1f, Float.NaN to 2f, 3f to 3f), 0, 5, 10))
    }
}
