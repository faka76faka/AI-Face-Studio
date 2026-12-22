package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhotoFinishingRegressionTest {

    private fun source(width: Int = 24, height: Int = 24): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width) {
                val base = 70 + ((x * 7 + y * 11) % 150)
                setPixel(x, y, Color.argb(255, base, (base - 18).coerceAtLeast(0), (base - 36).coerceAtLeast(0)))
            }
        }

    @Test
    fun zeroStrengthFinishingToolsAreNoOps() {
        val bitmap = source()
        assertSame(bitmap, applyPhotoNoiseReduction(bitmap, 0f))
        assertSame(bitmap, applyChromaNoiseReduction(bitmap, 0f))
        assertSame(bitmap, applyPhotoSoftGlow(bitmap, 0f))
        assertSame(bitmap, applyPhotoClarity(bitmap, 0f, 0f, 0f))
        assertSame(bitmap, applyPhotoFinish(bitmap, 0f, 0f))
        assertSame(bitmap, applyPortraitToneCurve(bitmap, 0f, 0f, 0f))
        bitmap.recycle()
    }

    @Test
    fun toneCurveCreatesIndependentOutputAndPreservesSource() {
        val bitmap = source()
        val original = bitmap.getPixel(12, 12)
        val result = applyPortraitToneCurve(bitmap, 0.7f, 0.25f, 0.4f)
        assertNotSame(bitmap, result)
        assertEquals(original, bitmap.getPixel(12, 12))
        assertTrue(Color.red(result.getPixel(12, 12)) in 0..255)
        result.recycle()
        bitmap.recycle()
    }

    @Test
    fun toneCurvePreservesOpaqueAlpha() {
        val bitmap = source()
        val result = applyPortraitToneCurve(bitmap, 0.5f, 0.3f, 0.2f)
        for (y in 0 until result.height) for (x in 0 until result.width) {
            assertEquals(255, Color.alpha(result.getPixel(x, y)))
        }
        result.recycle()
        bitmap.recycle()
    }

    @Test
    fun noiseReductionPreservesImageDimensionsAndAlpha() {
        val bitmap = source()
        val result = applyPhotoNoiseReduction(bitmap, 0.65f)
        assertEquals(bitmap.width, result.width)
        assertEquals(bitmap.height, result.height)
        for (y in 0 until result.height) for (x in 0 until result.width) {
            assertEquals(255, Color.alpha(result.getPixel(x, y)))
        }
        if (result !== bitmap) result.recycle()
        bitmap.recycle()
    }

    @Test
    fun chromaReductionPreservesImageDimensionsAndAlpha() {
        val bitmap = source()
        val result = applyChromaNoiseReduction(bitmap, 0.7f)
        assertEquals(bitmap.width, result.width)
        assertEquals(bitmap.height, result.height)
        for (y in 0 until result.height) for (x in 0 until result.width) {
            assertEquals(255, Color.alpha(result.getPixel(x, y)))
        }
        if (result !== bitmap) result.recycle()
        bitmap.recycle()
    }

    @Test
    fun softGlowDoesNotMutateInput() {
        val bitmap = source()
        val original = bitmap.getPixel(12, 12)
        val result = applyPhotoSoftGlow(bitmap, 0.8f)
        assertEquals(original, bitmap.getPixel(12, 12))
        assertEquals(bitmap.width, result.width)
        assertEquals(bitmap.height, result.height)
        if (result !== bitmap) result.recycle()
        bitmap.recycle()
    }

    @Test
    fun clarityDoesNotMutateInput() {
        val bitmap = source()
        val original = bitmap.getPixel(12, 12)
        val result = applyPhotoClarity(bitmap, 0.7f, 0.5f, 0.2f)
        assertEquals(original, bitmap.getPixel(12, 12))
        assertEquals(bitmap.width, result.width)
        assertEquals(bitmap.height, result.height)
        if (result !== bitmap) result.recycle()
        bitmap.recycle()
    }

    @Test
    fun photoFinishPreservesDimensionsAndAlpha() {
        val bitmap = source()
        val result = applyPhotoFinish(bitmap, 0.35f, 0.4f)
        assertEquals(bitmap.width, result.width)
        assertEquals(bitmap.height, result.height)
        for (y in 0 until result.height) for (x in 0 until result.width) {
            assertEquals(255, Color.alpha(result.getPixel(x, y)))
        }
        if (result !== bitmap) result.recycle()
        bitmap.recycle()
    }

    @Test
    fun backgroundFinishIsNoOpWhenForegroundMaskCoversWholePhoto() {
        val bitmap = source()
        val mask = FloatArray(8 * 8) { 1f }
        val result = applyPortraitBackgroundFinish(
            bitmap, mask, 8, 8, 0.8f, 0.7f, 0.4f,
            hueShift = 15f, contrast = 0.3f
        )
        assertSame(bitmap, result)
        bitmap.recycle()
    }

    @Test
    fun backgroundFinishDoesNotMutateInput() {
        val bitmap = source()
        val original = bitmap.getPixel(12, 12)
        val mask = FloatArray(8 * 8)
        val result = applyPortraitBackgroundFinish(
            bitmap, mask, 8, 8, 0.5f, 0.2f, 0.1f
        )
        assertEquals(original, bitmap.getPixel(12, 12))
        assertEquals(bitmap.width, result.width)
        assertEquals(bitmap.height, result.height)
        if (result !== bitmap) result.recycle()
        bitmap.recycle()
    }

    @Test
    fun cancellationPropagatesAcrossPixelProcessingTools() {
        val actions: List<(Bitmap, () -> Unit) -> Bitmap> = listOf(
            { b, cancel -> applyPhotoNoiseReduction(b, 0.8f, cancel) },
            { b, cancel -> applyChromaNoiseReduction(b, 0.8f, cancel) },
            { b, cancel -> applyPhotoSoftGlow(b, 0.8f, cancel) },
            { b, cancel -> applyPhotoClarity(b, 0.8f, 0.5f, 0.2f, cancel) },
            { b, cancel -> applyPhotoFinish(b, 0.3f, 0.4f, cancel) },
            { b, cancel -> applyPortraitToneCurve(b, 0.5f, 0.4f, 0.3f, cancel) }
        )
        for (action in actions) {
            val bitmap = source()
            var cancelled = false
            try {
                action(bitmap) { throw java.util.concurrent.CancellationException("regression test") }
            } catch (_: java.util.concurrent.CancellationException) {
                cancelled = true
            }
            assertTrue("Cancellation callback must propagate", cancelled)
            bitmap.recycle()
        }
    }

    @Test
    fun nonFiniteParametersAreSafelyClampedOrIgnored() {
        val bitmap = source()
        val results = listOf(
            applyPhotoNoiseReduction(bitmap, Float.NaN),
            applyChromaNoiseReduction(bitmap, Float.POSITIVE_INFINITY),
            applyPhotoSoftGlow(bitmap, Float.NaN),
            applyPhotoClarity(bitmap, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
            applyPhotoFinish(bitmap, Float.NaN, Float.POSITIVE_INFINITY),
            applyPortraitToneCurve(bitmap, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        )
        assertTrue(results.all { it === bitmap })
        bitmap.recycle()
    }
}
