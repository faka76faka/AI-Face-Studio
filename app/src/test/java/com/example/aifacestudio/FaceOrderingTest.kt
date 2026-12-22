package com.example.aifacestudio

import org.junit.Assert.assertEquals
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
}
