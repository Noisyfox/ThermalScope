package com.thermalscope.app.thermal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageTransformTest {

    @Test
    fun `rot180 with flipH and flipV normalizes to identity and skips copy`() {
        val redundant = ImageTransform(rotationDegrees = 180, flipHorizontal = true, flipVertical = true)
        assertEquals(ImageTransform(0, false, false), redundant.normalized())
        assertTrue(redundant.isIdentity)

        val src = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f)
        val (outW, outH, out) = ThermalRenderer.applyTransform(src, 3, 2, redundant)
        assertEquals(3, outW)
        assertEquals(2, outH)
        assertSame(src, out)
    }

    @Test
    fun `flipH and flipV with 90 or 270 folds cleanly into pure rotation`() {
        val t90 = ImageTransform(90, flipHorizontal = true, flipVertical = true)
        assertEquals(ImageTransform(270, false, false), t90.normalized())
        assertFalse(t90.isIdentity)

        val t270 = ImageTransform(270, flipHorizontal = true, flipVertical = true)
        assertEquals(ImageTransform(90, false, false), t270.normalized())

        val src = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f)
        val (_, _, outNorm) = ThermalRenderer.applyTransform(src, 3, 2, t90)
        val (_, _, outPure) = ThermalRenderer.applyTransform(src, 3, 2, ImageTransform(270, false, false))
        assertArrayEquals(outPure, outNorm, 1e-6f)
    }
}
