package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhotoSkinToneEveningTest {
    private fun photo(): Bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until 48) for (x in 0 until 48) {
            val variation = if ((x + y) % 2 == 0) 26 else -22
            setPixel(x, y, Color.rgb((174 + variation).coerceIn(0,255), (125 + variation).coerceIn(0,255), (112 + variation).coerceIn(0,255)))
        }
    }

    @Test fun eveningChangesPixelsInsideFaceAndKeepsSourceImmutable() {
        val source = photo()
        val before = source.getPixel(24, 24)
        val result = evenSkinToneStroke(source, FloatArray(48 * 48) { 1f }, 48, 48,
            listOf(Offset(24f, 24f)), 12f, 0.9f)
        assertNotSame(source, result)
        assertEquals(before, source.getPixel(24, 24))
        assertNotEquals(before, result.getPixel(24, 24))
        result.recycle(); source.recycle()
    }

    @Test fun pixelsOutsideFaceMaskRemainBitExact() {
        val source = photo()
        val mask = FloatArray(48 * 48)
        for (y in 12..35) for (x in 12..35) mask[y * 48 + x] = 1f
        val result = evenSkinToneStroke(source, mask, 48, 48, listOf(Offset(24f,24f)), 14f, 1f)
        for (y in 0 until 48) for (x in 0 until 48) if (mask[y * 48 + x] == 0f)
            assertEquals("Outside face at $x,$y", source.getPixel(x,y), result.getPixel(x,y))
        if (result !== source) result.recycle(); source.recycle()
    }

    @Test fun zeroStrengthAndInvalidInputsReturnOriginal() {
        val source = photo()
        assertSame(source, evenSkinToneStroke(source, FloatArray(48 * 48) { 1f }, 48,48,
            listOf(Offset(24f,24f)), 12f, 0f))
        assertSame(source, evenSkinToneStroke(source, FloatArray(48 * 48) { 1f }, 48,48,
            listOf(Offset(Float.NaN,24f)), 12f, 1f))
        source.recycle()
    }

    @Test fun cancellationDoesNotReturnPartialBitmap() {
        val source = photo()
        var cancelled = false
        try {
            evenSkinToneStroke(source, FloatArray(48 * 48) { 1f }, 48,48,
                listOf(Offset(24f,24f)), 12f, 1f) { throw java.util.concurrent.CancellationException() }
        } catch (_: java.util.concurrent.CancellationException) { cancelled = true }
        assertTrue(cancelled)
        assertFalse(source.isRecycled)
        source.recycle()
    }
}
