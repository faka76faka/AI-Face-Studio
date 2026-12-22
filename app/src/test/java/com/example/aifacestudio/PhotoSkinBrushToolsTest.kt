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
class PhotoSkinBrushToolsTest {

    private fun texturedPhoto(): Bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until height) for (x in 0 until width) {
            val shade = if ((x + y) % 2 == 0) 150 else 190
            setPixel(x, y, Color.rgb(shade, shade - 12, shade - 24))
        }
    }

    @Test
    fun emptyStrokeDoesNotAllocateOrChangePhoto() {
        val source = texturedPhoto()
        val result = smoothSkinStroke(
            source, FloatArray(40 * 40) { 1f }, 40, 40,
            emptyList(), 12f, 0.8f
        )
        assertSame(source, result)
        source.recycle()
    }

    @Test
    fun zeroFaceMaskProtectsEveryPixel() {
        val source = texturedPhoto()
        val result = smoothSkinStroke(
            source, FloatArray(40 * 40), 40, 40,
            listOf(Offset(20f, 20f)), 14f, 1f
        )
        assertNotSame(source, result)
        for (y in 0 until 40) for (x in 0 until 40) {
            assertEquals("Protected pixel changed at $x,$y", source.getPixel(x, y), result.getPixel(x, y))
        }
        result.recycle()
        source.recycle()
    }

    @Test
    fun pixelsOutsideFaceMaskRemainBitExact() {
        val source = texturedPhoto()
        val mask = FloatArray(40 * 40)
        for (y in 8 until 32) for (x in 8 until 32) mask[y * 40 + x] = 1f
        val result = smoothSkinStroke(
            source, mask, 40, 40,
            listOf(Offset(20f, 20f)), 14f, 1f
        )
        for (y in 0 until 40) for (x in 0 until 40) {
            if (mask[y * 40 + x] == 0f) {
                assertEquals("Outside-face pixel changed at $x,$y", source.getPixel(x, y), result.getPixel(x, y))
            }
        }
        if (result !== source) result.recycle()
        source.recycle()
    }

    @Test
    fun invalidMaskDimensionsReturnOriginalPhoto() {
        val source = texturedPhoto()
        val result = smoothSkinStroke(
            source, FloatArray(8), 0, 40,
            listOf(Offset(20f, 20f)), 14f, 1f
        )
        assertSame(source, result)
        source.recycle()
    }

    @Test
    fun cancellationIsPropagated() {
        val source = texturedPhoto()
        var cancelled = false
        try {
            smoothSkinStroke(
                source, FloatArray(40 * 40) { 1f }, 40, 40,
                listOf(Offset(20f, 20f)), 14f, 1f
            ) { throw java.util.concurrent.CancellationException("test cancellation") }
        } catch (_: java.util.concurrent.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        source.recycle()
    }

    @Test
    fun nonFiniteStrokeReturnsOriginalPhoto() {
        val source = texturedPhoto()
        val result = smoothSkinStroke(
            source, FloatArray(40 * 40) { 1f }, 40, 40,
            listOf(Offset(Float.POSITIVE_INFINITY, 20f)), 14f, 1f
        )
        assertSame(source, result)
        source.recycle()
    }
}
