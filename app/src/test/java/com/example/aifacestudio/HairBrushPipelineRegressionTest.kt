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
class HairBrushPipelineRegressionTest {

    private fun patternedPhoto(width: Int = 32, height: Int = 32): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            val pixels = IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                // Several broad, directional strand bands create both smooth gradients
                // and visible ridges. Edge-aware brushes should preserve the bands while
                // still producing a measurable local adjustment within the painted region.
                val strand = when (x % 8) {
                    0, 1 -> 42
                    2, 3 -> 20
                    4, 5 -> -20
                    else -> -42
                }
                Color.argb(
                    255,
                    (55 + x * 3 + strand).coerceIn(0, 255),
                    (35 + y * 4 + strand / 2).coerceIn(0, 255),
                    (45 + (x + y) * 2 + strand).coerceIn(0, 255)
                )
            }
            setPixels(pixels, 0, width, 0, 0, width, height)
        }

    private fun hairMask(width: Int = 32, height: Int = 32): ByteArray =
        ByteArray(width * height).also { mask ->
            for (y in 7..24) for (x in 7..24) mask[y * width + x] = 1
        }

    private fun assertOutsideHairUnchanged(source: Bitmap, result: Bitmap, mask: ByteArray) {
        for (y in 0 until source.height) {
            for (x in 0 until source.width) {
                if ((mask[y * source.width + x].toInt() and 0xFF) != 1) {
                    assertEquals("Pixel outside hair mask changed at ($x,$y)",
                        source.getPixel(x, y), result.getPixel(x, y))
                }
            }
        }
    }

    private fun assertHairBrushIntegrity(name: String, apply: (Bitmap, ByteArray, List<Offset>) -> Bitmap) {
        val source = patternedPhoto()
        val originalPixels = IntArray(source.width * source.height)
        source.getPixels(originalPixels, 0, source.width, 0, 0, source.width, source.height)
        val mask = hairMask()
        val path = listOf(Offset(12f, 15f), Offset(16f, 16f), Offset(20f, 17f))
        val result = apply(source, mask, path)
        assertEquals("$name width", source.width, result.width)
        assertEquals("$name height", source.height, result.height)
        assertOutsideHairUnchanged(source, result, mask)
        var changedHairPixels = 0
        for (y in 0 until result.height) for (x in 0 until result.width) {
            val before = source.getPixel(x, y)
            val afterPixel = result.getPixel(x, y)
            assertEquals("$name changed alpha at ($x,$y)", Color.alpha(before), Color.alpha(afterPixel))
            if ((mask[y * source.width + x].toInt() and 0xFF) == 1 && before != afterPixel) changedHairPixels++
        }
        assertTrue("$name did not visibly affect any pixel inside the hair mask", changedHairPixels > 0)
        val after = IntArray(source.width * source.height)
        source.getPixels(after, 0, source.width, 0, 0, source.width, source.height)
        assertTrue("$name mutated its source bitmap", originalPixels.contentEquals(after))
        if (result !== source) result.recycle()
        source.recycle()
    }

    @Test
    fun volumeBrushKeepsOutputShapeAlphaAndSourceIntegrity() =
        assertHairBrushIntegrity("volume") { photo, mask, path ->
            liquifyStroke(photo, path, 8f, 0.45f, hairCategories = mask, maskWidth = 32, maskHeight = 32)
        }

    @Test
    fun flyawayCleanupKeepsProtectedFacePixelsUnchangedAtFullResolution() {
        val source = patternedPhoto()
        val hair = ByteArray(32 * 32) { 1 }
        val face = FloatArray(256 * 256)
        for (y in 88..168) for (x in 88..168) face[y * 256 + x] = 1f
        val centerBefore = source.getPixel(16, 16)
        val result = healStroke(
            source,
            listOf(Offset(8f, 16f), Offset(24f, 16f)),
            10f,
            hairCategories = hair,
            hairMaskWidth = 32,
            hairMaskHeight = 32,
            faceProtectionMask = face,
            faceMaskWidth = 256,
            faceMaskHeight = 256,
            strength = 1f
        )
        assertEquals(centerBefore, result.getPixel(16, 16))
        if (result !== source) result.recycle()
        source.recycle()
    }

    @Test
    fun volumeIncreaseAndDecreaseProduceOppositeDisplacements() {
        val source = patternedPhoto()
        val mask = hairMask()
        val path = listOf(Offset(10f, 16f), Offset(22f, 16f))
        val increase = liquifyStroke(source, path, 9f, 0.65f,
            maskWidth = 32, maskHeight = 32, hairCategories = mask)
        val decrease = liquifyStroke(source, path, 9f, 0.65f,
            maskWidth = 32, maskHeight = 32, hairCategories = mask, reverseDirection = true)
        assertNotSame(source, increase)
        assertNotSame(source, decrease)
        var differentPixels = 0
        for (y in 0 until 32) for (x in 0 until 32) {
            if (increase.getPixel(x, y) != decrease.getPixel(x, y)) differentPixels++
        }
        assertTrue("Opposite volume modes must produce distinct deformation fields", differentPixels > 0)
        assertOutsideHairUnchanged(source, increase, mask)
        assertOutsideHairUnchanged(source, decrease, mask)
        increase.recycle()
        decrease.recycle()
        source.recycle()
    }

    @Test
    fun flyawayBrushKeepsOutputShapeAlphaAndSourceIntegrity() =
        assertHairBrushIntegrity("flyaways") { photo, mask, path ->
            healStroke(photo, path, 5f, hairCategories = mask, hairMaskWidth = 32, hairMaskHeight = 32, strength = 0.65f)
        }

    @Test
    fun polishBrushKeepsOutputShapeAlphaAndSourceIntegrity() =
        assertHairBrushIntegrity("polish") { photo, mask, path ->
            polishHairStroke(photo, mask, 32, 32, path, 6f, 0.55f)
        }

    @Test
    fun shineBrushKeepsOutputShapeAlphaAndSourceIntegrity() =
        assertHairBrushIntegrity("shine") { photo, mask, path ->
            hairShineStroke(photo, mask, 32, 32, path, 6f, 0.55f)
        }

    @Test
    fun textureBrushKeepsOutputShapeAlphaAndSourceIntegrity() =
        assertHairBrushIntegrity("texture") { photo, mask, path ->
            hairTextureStroke(photo, mask, 32, 32, path, 6f, 0.55f)
        }

    @Test
    fun densityBrushKeepsOutputShapeAlphaAndSourceIntegrity() =
        assertHairBrushIntegrity("density") { photo, mask, path ->
            hairDensityStroke(photo, mask, 32, 32, path, 6f, 0.30f)
        }

    @Test
    fun allMaskAwareHairBrushesRejectMalformedMasksWithoutTouchingPhoto() {
        val source = patternedPhoto()
        val before = source.getPixel(16, 16)
        val shortMask = ByteArray(12) { 1 }
        val path = listOf(Offset(16f, 16f))
        val results = listOf(
            liquifyStroke(source, listOf(Offset(12f, 16f), Offset(20f, 16f)), 8f, 0.5f,
                hairCategories = shortMask, maskWidth = 32, maskHeight = 32),
            healStroke(source, path, 6f, hairCategories = shortMask, hairMaskWidth = 32, hairMaskHeight = 32),
            polishHairStroke(source, shortMask, 32, 32, path, 6f, 0.5f),
            hairShineStroke(source, shortMask, 32, 32, path, 6f, 0.5f),
            hairTextureStroke(source, shortMask, 32, 32, path, 6f, 0.5f),
            hairDensityStroke(source, shortMask, 32, 32, path, 6f, 0.5f)
        )
        results.forEachIndexed { index, result ->
            assertSame("Brush $index should reject a malformed mask", source, result)
        }
        assertEquals(before, source.getPixel(16, 16))
        source.recycle()
    }

    @Test
    fun volumeBrushDoesNotDeformPixelsOutsideHairSegmentation() {
        val source = patternedPhoto()
        val mask = hairMask()
        val outsideBefore = source.getPixel(4, 16)
        val centerBefore = source.getPixel(16, 16)
        val result = liquifyStroke(
            source,
            listOf(Offset(11f, 16f), Offset(20f, 16f)),
            radius = 9f,
            strength = 0.6f,
            hairCategories = mask,
            maskWidth = 32,
            maskHeight = 32
        )
        assertNotSame(source, result)
        assertEquals(outsideBefore, result.getPixel(4, 16))
        assertEquals(source.getPixel(4, 4), result.getPixel(4, 4))
        assertEquals("Volume brush must not mutate source", centerBefore, source.getPixel(16, 16))
        result.recycle()
        source.recycle()
    }

    @Test
    fun flyawayCleanupDoesNotPaintOutsideHairSegmentation() {
        val source = patternedPhoto()
        val mask = hairMask()
        val outsideBefore = source.getPixel(4, 16)
        val result = healStroke(
            source, listOf(Offset(14f, 15f), Offset(18f, 16f)), 5f,
            hairCategories = mask, hairMaskWidth = 32, hairMaskHeight = 32, strength = 0.8f
        )
        assertEquals(outsideBefore, result.getPixel(4, 16))
        if (result !== source) result.recycle()
        source.recycle()
    }


    @Test
    fun flyawayCleanupRespectsDetectedFaceProtectionMask() {
        val source = patternedPhoto()
        val hair = ByteArray(32 * 32) { 1 }
        val face = FloatArray(32 * 32) { index ->
            val x = index % 32
            val y = index / 32
            if (x in 12..20 && y in 12..20) 1f else 0f
        }
        val before = source.getPixel(16, 16)
        val result = healStroke(
            source,
            listOf(Offset(10f, 16f), Offset(22f, 16f)),
            radius = 7f,
            hairCategories = hair,
            hairMaskWidth = 32,
            hairMaskHeight = 32,
            faceProtectionMask = face,
            faceMaskWidth = 32,
            faceMaskHeight = 32,
            strength = 0.9f
        )
        assertEquals("Flyaway cleanup must not alter protected face pixels", before, result.getPixel(16, 16))
        if (result !== source) result.recycle()
        source.recycle()
    }

    @Test
    fun cancelledHairBrushDoesNotReturnPartialOutput() {
        val source = patternedPhoto()
        val before = source.getPixel(16, 16)
        var checks = 0
        var cancelled = false
        try {
            polishHairStroke(source, hairMask(), 32, 32,
                listOf(Offset(12f, 16f), Offset(20f, 16f)), 7f, 0.7f) {
                checks++
                if (checks >= 2) throw java.util.concurrent.CancellationException("test cancellation")
            }
        } catch (_: java.util.concurrent.CancellationException) {
            cancelled = true
        }
        assertTrue("Cancellation should propagate", cancelled)
        assertTrue("Cancellation callback should be checked", checks >= 2)
        assertEquals("Source must remain unchanged after cancellation", before, source.getPixel(16, 16))
        source.recycle()
    }
}
