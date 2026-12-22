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
class PhotoTransformToolsTest {

    private fun patterned(width: Int = 12, height: Int = 8): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width) {
                setPixel(x, y, Color.rgb(x * 17, y * 25, (x + y) * 11))
            }
        }

    @Test
    fun defaultTransformReturnsOriginalBitmapWithoutAllocation() {
        val source = patterned()
        val result = applyPhotoTransform(source, 0f, 0f, false, false, 0f, 1f, 0f, 0f)
        assertSame(source, result)
        source.recycle()
    }

    @Test
    fun horizontalFlipReversesPixelColumnsAndPreservesSource() {
        val source = patterned()
        val originalLeft = source.getPixel(0, 3)
        val originalRight = source.getPixel(source.width - 1, 3)
        val result = applyPhotoTransform(source, 0f, 0f, true, false, 0f, 1f, 0f, 0f)
        assertNotSame(source, result)
        assertEquals(originalRight, result.getPixel(0, 3))
        assertEquals(originalLeft, result.getPixel(result.width - 1, 3))
        assertEquals(originalLeft, source.getPixel(0, 3))
        result.recycle()
        source.recycle()
    }

    @Test
    fun verticalFlipReversesPixelRows() {
        val source = patterned()
        val originalTop = source.getPixel(4, 0)
        val originalBottom = source.getPixel(4, source.height - 1)
        val result = applyPhotoTransform(source, 0f, 0f, false, true, 0f, 1f, 0f, 0f)
        assertEquals(originalBottom, result.getPixel(4, 0))
        assertEquals(originalTop, result.getPixel(4, result.height - 1))
        result.recycle()
        source.recycle()
    }

    @Test
    fun quarterTurnSwapsOutputDimensions() {
        val source = patterned(12, 8)
        val result = applyPhotoTransform(source, 90f, 0f, false, false, 0f, 1f, 0f, 0f)
        assertEquals(8, result.width)
        assertEquals(12, result.height)
        assertEquals(12, source.width)
        assertEquals(8, source.height)
        if (result !== source) result.recycle()
        source.recycle()
    }

    @Test
    fun straightenCreatesExpandedCanvasWithoutClippingCorners() {
        val source = patterned(24, 12)
        val result = applyPhotoTransform(source, 0f, 12f, false, false, 0f, 1f, 0f, 0f)
        assertTrue(result.width > source.width)
        assertTrue(result.height > source.height)
        result.recycle()
        source.recycle()
    }

    @Test
    fun squareAspectRatioProducesSquareCrop() {
        val source = patterned(24, 12)
        val result = applyPhotoTransform(source, 0f, 0f, false, false, 1f, 1f, 0f, 0f)
        assertEquals(result.width, result.height)
        assertEquals(12, result.width)
        result.recycle()
        source.recycle()
    }

    @Test
    fun zoomReducesVisibleCropArea() {
        val source = patterned(24, 16)
        val result = applyPhotoTransform(source, 0f, 0f, false, false, 0f, 2f, 0f, 0f)
        assertEquals(12, result.width)
        assertEquals(8, result.height)
        result.recycle()
        source.recycle()
    }

    @Test
    fun horizontalCropOffsetMovesWindowAcrossImage() {
        val source = patterned(24, 12)
        val left = applyPhotoTransform(source, 0f, 0f, false, false, 0f, 2f, -1f, 0f)
        val right = applyPhotoTransform(source, 0f, 0f, false, false, 0f, 2f, 1f, 0f)
        assertTrue(Color.red(left.getPixel(0, 4)) < Color.red(right.getPixel(0, 4)))
        left.recycle()
        right.recycle()
        source.recycle()
    }

    @Test
    fun verticalCropOffsetMovesWindowAcrossImage() {
        val source = patterned(12, 24)
        val top = applyPhotoTransform(source, 0f, 0f, false, false, 0f, 2f, 0f, -1f)
        val bottom = applyPhotoTransform(source, 0f, 0f, false, false, 0f, 2f, 0f, 1f)
        assertTrue(Color.green(top.getPixel(4, 0)) < Color.green(bottom.getPixel(4, 0)))
        top.recycle()
        bottom.recycle()
        source.recycle()
    }

    @Test
    fun invalidNumericParametersAreSafelyIgnored() {
        val source = patterned()
        val result = applyPhotoTransform(
            source, Float.NaN, Float.POSITIVE_INFINITY, false, false,
            Float.NaN, Float.NaN, Float.NEGATIVE_INFINITY, Float.NaN
        )
        assertSame(source, result)
        source.recycle()
    }

    @Test
    fun extremeValuesAreClampedToSafeBounds() {
        val source = patterned(20, 10)
        val result = applyPhotoTransform(source, 900f, 900f, false, false, 100f, 100f, 10f, -10f)
        assertTrue(result.width > 0 && result.height > 0)
        assertTrue(result.width.toLong() * result.height.toLong() <= 16_000_000L)
        if (result !== source) result.recycle()
        source.recycle()
    }

    @Test
    fun cancellationPropagatesAndDoesNotMutateSource() {
        val source = patterned()
        val before = source.getPixel(3, 3)
        var cancelled = false
        try {
            applyPhotoTransform(source, 45f, 0f, false, false, 1f, 1.5f, 0f, 0f) {
                throw java.util.concurrent.CancellationException("transform cancelled")
            }
        } catch (_: java.util.concurrent.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(before, source.getPixel(3, 3))
        source.recycle()
    }

    @Test
    fun combinedFlipRotationAndCropKeepValidDimensions() {
        val source = patterned(32, 20)
        val result = applyPhotoTransform(source, 90f, 0f, true, false, 0.8f, 1.2f, 0.2f, -0.2f)
        assertTrue(result.width > 0 && result.height > 0)
        assertTrue(kotlin.math.abs(result.width.toFloat() / result.height - 0.8f) < 0.08f)
        result.recycle()
        source.recycle()
    }
    @Test
    fun cancelledMirrorDoesNotReturnPartialOutputOrMutateSource() {
        val source = patterned(80, 48)
        val before = source.getPixel(3, 7)
        var checks = 0
        var cancelled = false
        try {
            applyPhotoTransform(source, 0f, 0f, true, true, 0f, 1f, 0f, 0f) {
                checks++
                if (checks >= 2) throw java.util.concurrent.CancellationException("mirror cancelled")
            }
        } catch (_: java.util.concurrent.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(before, source.getPixel(3, 7))
        source.recycle()
    }

    @Test
    fun mirroredOutputPreservesEverySourceAlphaValue() {
        val source = Bitmap.createBitmap(12, 8, Bitmap.Config.ARGB_8888)
        for (y in 0 until source.height) for (x in 0 until source.width) {
            source.setPixel(x, y, Color.argb((x * 17 + y * 11) % 256, x * 17, y * 25, (x + y) * 11))
        }
        val result = applyPhotoTransform(source, 0f, 0f, true, true, 0f, 1f, 0f, 0f)
        for (y in 0 until source.height) for (x in 0 until source.width) {
            assertEquals(Color.alpha(source.getPixel(source.width - 1 - x, source.height - 1 - y)),
                Color.alpha(result.getPixel(x, y)))
        }
        result.recycle()
        source.recycle()
    }

}
