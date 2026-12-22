package com.example.aifacestudio

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewRenderPolicyTest {

    @Test
    fun largeLandscapePhotoIsScaledToPixelBudget() {
        assertEquals(PreviewDimensions(1024, 768), calculatePreviewDimensions(4000, 3000))
    }

    @Test
    fun largePortraitPhotoKeepsOrientationAndAspectRatio() {
        assertEquals(PreviewDimensions(768, 1024), calculatePreviewDimensions(3000, 4000))
    }

    @Test
    fun smallPhotoIsNotUpscaled() {
        assertEquals(PreviewDimensions(800, 600), calculatePreviewDimensions(800, 600))
    }

    @Test
    fun customBudgetIsRespected() {
        assertEquals(PreviewDimensions(720, 540), calculatePreviewDimensions(1600, 1200, 720))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidSourceDimensionsAreRejected() {
        calculatePreviewDimensions(0, 1200)
    }
}
