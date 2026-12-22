package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhotoHairDensityToolsTest {

    private fun photo(width: Int = 32, height: Int = 32, color: Int = Color.rgb(120, 100, 80)): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun fullHairMask(width: Int = 32, height: Int = 32): ByteArray =
        ByteArray(width * height) { 1 }

    @Test
    fun invalidMaskReturnsOriginalBitmapWithoutMutation() {
        val source = photo()
        val before = source.getPixel(16, 16)
        val result = hairDensityStroke(
            source = source,
            categories = byteArrayOf(1),
            maskWidth = 0,
            maskHeight = 32,
            points = listOf(Offset(16f, 16f)),
            radius = 8f,
            strength = 0.8f
        )
        assertSame(source, result)
        assertEquals(before, source.getPixel(16, 16))
    }

    @Test
    fun emptyStrokeReturnsOriginalBitmap() {
        val source = photo()
        val result = hairDensityStroke(
            source, fullHairMask(), 32, 32, emptyList(), 8f, 0.8f
        )
        assertSame(source, result)
    }

    @Test
    fun zeroStrengthReturnsOriginalBitmap() {
        val source = photo()
        val result = hairDensityStroke(
            source, fullHairMask(), 32, 32, listOf(Offset(16f, 16f)), 8f, 0f
        )
        assertSame(source, result)
    }

    @Test
    fun hairPixelsAreAdjustedAndSourceRemainsUnchanged() {
        val source = photo(color = Color.rgb(120, 100, 80))
        val original = source.getPixel(16, 16)
        val result = hairDensityStroke(
            source, fullHairMask(), 32, 32,
            listOf(Offset(16f, 16f)), 10f, 1f
        )
        assertNotSame(source, result)
        assertEquals(original, source.getPixel(16, 16))
        val changed = result.getPixel(16, 16)
        assertTrue(Color.red(changed) <= Color.red(original))
        assertTrue(Color.green(changed) <= Color.green(original))
        assertTrue(Color.blue(changed) <= Color.blue(original))
        result.recycle()
        source.recycle()
    }

    @Test
    fun nonHairPixelsRemainBitExact() {
        val source = photo()
        val categories = ByteArray(32 * 32) { 0 }
        val result = hairDensityStroke(
            source, categories, 32, 32,
            listOf(Offset(16f, 16f)), 10f, 1f
        )
        assertEquals(source.getPixel(16, 16), result.getPixel(16, 16))
        if (result !== source) result.recycle()
        source.recycle()
    }

    @Test
    fun mixedMaskDoesNotPaintOutsideHairCategory() {
        val source = photo()
        val categories = ByteArray(32 * 32)
        for (y in 8..23) for (x in 8..23) categories[y * 32 + x] = 1
        val result = hairDensityStroke(
            source, categories, 32, 32,
            listOf(Offset(16f, 16f)), 12f, 1f
        )
        for (y in 0 until 32) for (x in 0 until 32) {
            if (categories[y * 32 + x].toInt() != 1) {
                assertEquals("Pixel outside hair mask changed at $x,$y",
                    source.getPixel(x, y), result.getPixel(x, y))
            }
        }
        if (result !== source) result.recycle()
        source.recycle()
    }

    @Test
    fun cancellationIsPropagatedAndPartialOutputIsNotReturned() {
        val source = photo()
        var checks = 0
        var cancelled = false
        try {
            hairDensityStroke(
                source, fullHairMask(), 32, 32,
                listOf(Offset(16f, 16f)), 10f, 1f
            ) {
                checks++
                if (checks >= 2) throw java.util.concurrent.CancellationException("test cancellation")
            }
        } catch (_: java.util.concurrent.CancellationException) {
            cancelled = true
        }
        assertTrue("Cancellation callback should stop processing", cancelled)
        assertTrue("Cancellation callback should be checked", checks >= 2)
        source.recycle()
    }

    @Test
    fun nonFiniteStrokeCoordinatesReturnOriginalBitmap() {
        val source = photo()
        val result = hairDensityStroke(
            source, fullHairMask(), 32, 32,
            listOf(Offset(Float.NaN, 16f)), 10f, 1f
        )
        assertSame(source, result)
        source.recycle()
    }
}
