package com.example.aifacestudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoSkinSmoothingQualityTest {
    @Test
    fun flatAreasAllowFullSmoothing() {
        assertEquals(1f, skinSmoothingDetailProtection(0f), 0.0001f)
    }

    @Test
    fun fineTextureReceivesLessSmoothingThanFlatSkin() {
        val flat = skinSmoothingDetailProtection(0f)
        val textured = skinSmoothingDetailProtection(24f)
        val highlyDetailed = skinSmoothingDetailProtection(96f)
        assertTrue(textured < flat)
        assertTrue(highlyDetailed < textured)
        assertTrue(highlyDetailed >= 0.25f)
    }

    @Test
    fun protectionNeverFallsBelowSafeFloor() {
        assertEquals(0.25f, skinSmoothingDetailProtection(Float.MAX_VALUE), 0.0001f)
    }

    @Test
    fun invalidContrastFailsClosed() {
        assertEquals(0f, skinSmoothingDetailProtection(Float.NaN), 0f)
        assertEquals(0f, skinSmoothingDetailProtection(Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun negativeContrastIsTreatedAsFlat() {
        assertEquals(1f, skinSmoothingDetailProtection(-10f), 0.0001f)
    }
}
