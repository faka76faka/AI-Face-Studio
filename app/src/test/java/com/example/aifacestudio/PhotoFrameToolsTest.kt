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
class PhotoFrameToolsTest {

    private fun photo(width: Int = 40, height: Int = 30): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(180, 90, 45)) }

    @Test
    fun zeroFrameSettingsReturnOriginalBitmap() {
        val source = photo()
        val result = applyPhotoFrame(source, 0f, 0f, 0f, 0f, Color.WHITE, Color.BLACK)
        assertSame(source, result)
        source.recycle()
    }

    @Test
    fun paddingExpandsCanvasAndKeepsPhotoCentered() {
        val source = photo(40, 30)
        val result = applyPhotoFrame(source, 0f, 0.1f, 0f, 0f, Color.WHITE, Color.BLACK)
        assertNotSame(source, result)
        assertEquals(46, result.width)
        assertEquals(36, result.height)
        assertEquals(Color.rgb(180, 90, 45), result.getPixel(result.width / 2, result.height / 2))
        assertEquals(Color.BLACK, result.getPixel(0, 0))
        result.recycle()
        source.recycle()
    }

    @Test
    fun borderIsDrawnInRequestedColor() {
        val source = photo(80, 80)
        val borderColor = Color.MAGENTA
        val result = applyPhotoFrame(source, 0.08f, 0f, 0f, 0f, borderColor, Color.BLACK)
        assertEquals(borderColor, result.getPixel(result.width / 2, 1))
        assertEquals(Color.rgb(180, 90, 45), result.getPixel(result.width / 2, result.height / 2))
        result.recycle()
        source.recycle()
    }

    @Test
    fun roundedCornersExposeBackgroundAtTheOuterCorner() {
        val source = photo(60, 60)
        val result = applyPhotoFrame(source, 0f, 0f, 0.2f, 0f, Color.WHITE, Color.BLUE)
        assertEquals(Color.BLUE, result.getPixel(0, 0))
        assertEquals(Color.rgb(180, 90, 45), result.getPixel(result.width / 2, result.height / 2))
        result.recycle()
        source.recycle()
    }

    @Test
    fun roundedCornersExposeBackgroundAtAllFourCorners() {
        val source = photo(60, 60)
        val background = Color.rgb(12, 34, 56)
        val result = applyPhotoFrame(source, 0f, 0f, 0.2f, 0f, Color.WHITE, background)
        assertEquals(background, result.getPixel(0, 0))
        assertEquals(background, result.getPixel(result.width - 1, 0))
        assertEquals(background, result.getPixel(0, result.height - 1))
        assertEquals(background, result.getPixel(result.width - 1, result.height - 1))
        assertEquals(Color.rgb(180, 90, 45), result.getPixel(result.width / 2, result.height / 2))
        result.recycle()
        source.recycle()
    }

    @Test
    fun shadowAddsCanvasPaddingAroundPhoto() {
        val source = photo(60, 40)
        val result = applyPhotoFrame(source, 0f, 0f, 0f, 1f, Color.WHITE, Color.WHITE)
        assertTrue(result.width > source.width)
        assertTrue(result.height > source.height)
        result.recycle()
        source.recycle()
    }

    @Test
    fun combinedFramePreservesPhotoContentAndSource() {
        val source = photo(64, 48)
        val original = source.getPixel(32, 24)
        val result = applyPhotoFrame(source, 0.04f, 0.08f, 0.12f, 0.6f, Color.WHITE, Color.rgb(235, 230, 220))
        assertNotSame(source, result)
        assertEquals(original, source.getPixel(32, 24))
        assertEquals(original, result.getPixel(result.width / 2, result.height / 2))
        assertTrue(result.width > source.width)
        assertTrue(result.height > source.height)
        result.recycle()
        source.recycle()
    }

    @Test
    fun invalidNumericSettingsAreIgnoredWithoutAllocation() {
        val source = photo()
        val result = applyPhotoFrame(
            source, Float.NaN, Float.POSITIVE_INFINITY, Float.NaN,
            Float.NEGATIVE_INFINITY, Color.WHITE, Color.BLACK
        )
        assertSame(source, result)
        source.recycle()
    }

    @Test
    fun oversizedSettingsAreClampedAndOutputRemainsValid() {
        val source = photo(48, 32)
        val result = applyPhotoFrame(source, 10f, 10f, 10f, 10f, Color.WHITE, Color.BLACK)
        assertTrue(result.width >= source.width)
        assertTrue(result.height >= source.height)
        assertTrue(result.width.toLong() * result.height.toLong() <= 16_000_000L)
        result.recycle()
        source.recycle()
    }

    @Test
    fun cancellationPropagatesAndLeavesSourceUnchanged() {
        val source = photo()
        val original = source.getPixel(10, 10)
        var cancelled = false
        try {
            applyPhotoFrame(source, 0.04f, 0.08f, 0.12f, 0.6f, Color.WHITE, Color.BLACK) {
                throw java.util.concurrent.CancellationException("frame cancelled")
            }
        } catch (_: java.util.concurrent.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(original, source.getPixel(10, 10))
        source.recycle()
    }

    @Test
    fun framePreservesOpaqueAlphaForOpaqueSourceAndBackground() {
        val source = photo(24, 24)
        val result = applyPhotoFrame(source, 0.03f, 0.06f, 0.1f, 0.3f, Color.WHITE, Color.BLACK)
        for (y in 0 until result.height) for (x in 0 until result.width) {
            assertEquals("Unexpected alpha at $x,$y", 255, Color.alpha(result.getPixel(x, y)))
        }
        result.recycle()
        source.recycle()
    }
}
