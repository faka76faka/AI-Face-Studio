package com.example.aifacestudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoExportPresetsTest {
    @Test fun qualityIsClampedToEncoderSafeRange() {
        assertEquals(60, normalizePhotoExportQuality(-10))
        assertEquals(60, normalizePhotoExportQuality(60))
        assertEquals(87, normalizePhotoExportQuality(87))
        assertEquals(100, normalizePhotoExportQuality(140))
    }

    @Test fun originalExportSizeKeepsFullResolution() {
        assertEquals(4032 to 3024, calculatePhotoExportSize(4032, 3024, 0))
        assertEquals(4032 to 3024, calculatePhotoExportSize(4032, 3024, 5000))
    }

    @Test fun resizedExportRespectsMaximumDimensionAndAspectRatio() {
        val result = calculatePhotoExportSize(6000, 4000, 3000)
        assertEquals(3000, result.first)
        assertEquals(2000, result.second)
    }

    @Test fun portraitExportKeepsOrientationAndBounds() {
        val result = calculatePhotoExportSize(3000, 5000, 1600)
        assertEquals(960, result.first)
        assertEquals(1600, result.second)
    }

    @Test fun tinyAndInvalidDimensionsRemainSafe() {
        assertEquals(1 to 1, calculatePhotoExportSize(0, 300, 100))
        assertEquals(1 to 1, calculatePhotoExportSize(-2, -4, 100))
        assertEquals(1 to 1, calculatePhotoExportSize(1, 1, 0))
    }

    @Test fun extremePanoramaKeepsAtLeastOnePixelAndRespectsLongestEdge() {
        val result = calculatePhotoExportSize(100_000, 1, 2048)
        assertEquals(2048, result.first)
        assertEquals(1, result.second)
    }

    @Test fun onePixelPortraitKeepsItsNarrowEdgeAndRespectsExportLimit() {
        assertEquals(1 to 1024, calculatePhotoExportSize(1, 100_000, 1024))
    }

    @Test fun invalidQualityExtremesAreClampedWithoutOverflow() {
        assertEquals(60, normalizePhotoExportQuality(Int.MIN_VALUE))
        assertEquals(100, normalizePhotoExportQuality(Int.MAX_VALUE))
    }

    @Test fun exportSizePresetsAreUniqueAndIncludeOriginalAndWebReadyOptions() {
        assertEquals(0, PHOTO_EXPORT_SIZE_PRESETS.first().maxDimension)
        assertTrue(PHOTO_EXPORT_SIZE_PRESETS.any { it.label == "16 Мп" })
        assertTrue(PHOTO_EXPORT_SIZE_PRESETS.any { it.label == "1 Мп" })
        assertEquals(PHOTO_EXPORT_SIZE_PRESETS.size, PHOTO_EXPORT_SIZE_PRESETS.map { it.maxDimension }.distinct().size)
    }
}
