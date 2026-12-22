package com.example.aifacestudio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhotoSkinRednessTest {
    private fun photo(): Bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(210, 95, 85)) }

    @Test fun rednessIsReducedInsideFaceAndSourceIsImmutable() {
        val source = photo()
        val before = source.getPixel(20,20)
        val result = reduceSkinRednessStroke(source, FloatArray(40*40) { 1f },40,40,
            listOf(Offset(20f,20f)),12f,1f)
        assertNotSame(source,result)
        val after = result.getPixel(20,20)
        assertTrue(Color.red(after) < Color.red(before))
        assertTrue(Color.green(after) >= Color.green(before))
        assertEquals(before,source.getPixel(20,20))
        result.recycle(); source.recycle()
    }

    @Test fun nonFacePixelsAreUnchanged() {
        val source = photo()
        val mask = FloatArray(40*40)
        for(y in 10..29) for(x in 10..29) mask[y*40+x]=1f
        val result = reduceSkinRednessStroke(source,mask,40,40,listOf(Offset(20f,20f)),14f,1f)
        for(y in 0 until 40) for(x in 0 until 40) if(mask[y*40+x]==0f)
            assertEquals(source.getPixel(x,y),result.getPixel(x,y))
        if(result!==source) result.recycle(); source.recycle()
    }

    @Test fun neutralPixelsAreNotShifted() {
        val source=Bitmap.createBitmap(40,40,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(120,120,120)) }
        val result=reduceSkinRednessStroke(source,FloatArray(40*40){1f},40,40,listOf(Offset(20f,20f)),12f,1f)
        assertEquals(source.getPixel(20,20),result.getPixel(20,20))
        if(result!==source) result.recycle(); source.recycle()
    }

    @Test fun cancellationPropagatesWithoutRecyclingSource() {
        val source=photo()
        var cancelled=false
        try { reduceSkinRednessStroke(source,FloatArray(40*40){1f},40,40,listOf(Offset(20f,20f)),12f,1f) { throw java.util.concurrent.CancellationException() } }
        catch(_:java.util.concurrent.CancellationException){ cancelled=true }
        assertTrue(cancelled); assertFalse(source.isRecycled); source.recycle()
    }
}
