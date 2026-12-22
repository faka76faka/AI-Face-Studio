package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SlidingFilterRegressionTest {

    private fun patterned(width: Int, height: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width) {
                val value = ((x * 17 + y * 29) % 220) + 20
                setPixel(x, y, Color.argb(255, value, (value * 3 / 4), (255 - value)))
            }
        }

    @Test
    fun luminanceNoiseFilterWritesEveryRowForTwoPixelHeight() {
        val source = patterned(9, 2)
        val result = applyPhotoNoiseReduction(source, 0.8f)
        assertNotSame(source, result)
        for (y in 0 until 2) for (x in 0 until 9) {
            assertEquals(255, Color.alpha(result.getPixel(x, y)))
        }
        result.recycle()
        source.recycle()
    }

    @Test
    fun chromaFilterWritesEveryRowForTwoPixelHeight() {
        val source = patterned(9, 2)
        val result = applyChromaNoiseReduction(source, 0.8f)
        assertNotSame(source, result)
        for (y in 0 until 2) for (x in 0 until 9) {
            assertEquals(255, Color.alpha(result.getPixel(x, y)))
        }
        result.recycle()
        source.recycle()
    }

    @Test
    fun filtersPreserveTopAndBottomRowsAsValidPixels() {
        val source = patterned(11, 7)
        val outputs = listOf(
            applyPhotoNoiseReduction(source, 0.6f),
            applyChromaNoiseReduction(source, 0.6f),
            applyPhotoSoftGlow(source, 0.9f),
            applyPhotoClarity(source, 0.5f, 0.4f, 0.2f)
        )
        for (result in outputs) {
            assertEquals(source.width, result.width)
            assertEquals(source.height, result.height)
            for (x in 0 until source.width) {
                assertEquals(255, Color.alpha(result.getPixel(x, 0)))
                assertEquals(255, Color.alpha(result.getPixel(x, source.height - 1)))
            }
        }
        outputs.forEach { if (it !== source) it.recycle() }
        source.recycle()
    }

    @Test
    fun rowWindowFiltersKeepSourceBitmapUnchanged() {
        val source = patterned(13, 8)
        val before = IntArray(source.width * source.height)
        source.getPixels(before, 0, source.width, 0, 0, source.width, source.height)
        val outputs = listOf(
            applyPhotoNoiseReduction(source, 0.7f),
            applyChromaNoiseReduction(source, 0.7f),
            applyPhotoSoftGlow(source, 0.8f),
            applyPhotoClarity(source, 0.6f, 0.4f, 0.1f)
        )
        val after = IntArray(before.size)
        source.getPixels(after, 0, source.width, 0, 0, source.width, source.height)
        assertTrue(before.contentEquals(after))
        outputs.forEach { if (it !== source) it.recycle() }
        source.recycle()
    }
}
