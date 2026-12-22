package com.example.aifacestudio

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoTransformPresetsTest {
    @Test
    fun rotationQuickActionsNormalizeToSignedHalfTurn() {
        assertEquals(90f, normalizePhotoRotation(450f), 0.0001f)
        assertEquals(-90f, normalizePhotoRotation(270f), 0.0001f)
        assertEquals(-180f, normalizePhotoRotation(180f), 0.0001f)
        assertEquals(0f, normalizePhotoRotation(Float.NaN), 0.0001f)
    }

    @Test
    fun fineStraightenStepsStayWithinSafeRange() {
        assertEquals(0.5f, adjustPhotoStraighten(0f, 0.5f), 0.0001f)
        assertEquals(-0.5f, adjustPhotoStraighten(0f, -0.5f), 0.0001f)
        assertEquals(15f, adjustPhotoStraighten(14.8f, 0.5f), 0.0001f)
        assertEquals(-15f, adjustPhotoStraighten(-14.8f, -0.5f), 0.0001f)
    }

    @Test
    fun invalidStraightenValuesAreSanitized() {
        assertEquals(0f, adjustPhotoStraighten(Float.NaN, 1f), 0.0001f)
        assertEquals(3f, adjustPhotoStraighten(3f, Float.NaN), 0.0001f)
    }

    @Test
    fun straightenClampsFiniteCurrentBeforeApplyingDelta() {
        assertEquals(15f, adjustPhotoStraighten(90f, 0f), 0.0001f)
        assertEquals(-15f, adjustPhotoStraighten(-90f, 0f), 0.0001f)
        assertEquals(14.5f, adjustPhotoStraighten(14f, 0.5f), 0.0001f)
        assertEquals(-14.5f, adjustPhotoStraighten(-14f, -0.5f), 0.0001f)
    }

    @Test
    fun resetDefaultsClearEveryTransformAndCropAdjustment() {
        val reset = defaultPhotoTransformReset()
        assertEquals(0f, reset.rotationDegrees, 0.0001f)
        assertEquals(0f, reset.straightenDegrees, 0.0001f)
        assertEquals(false, reset.flipHorizontal)
        assertEquals(false, reset.flipVertical)
        assertEquals(0f, reset.cropAspectRatio, 0.0001f)
        assertEquals(1f, reset.cropZoom, 0.0001f)
        assertEquals(0f, reset.cropOffsetX, 0.0001f)
        assertEquals(0f, reset.cropOffsetY, 0.0001f)
    }
}
