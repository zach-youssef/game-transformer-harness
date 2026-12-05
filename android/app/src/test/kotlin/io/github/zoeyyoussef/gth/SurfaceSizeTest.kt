package io.github.zoeyyoussef.gth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SurfaceSizeTest {
    // A portrait phone's space, and a 256x224 4:3 picture.
    private val w = 1080
    private val h = 2200

    @Test
    fun fullWidthAtTheAspectRatio() {
        assertEquals(1080 to 810, SurfaceSize.of(false, w, h, 256, 224, 4f / 3f))
    }

    @Test
    fun fullWidthFitsByHeightWhenTooTall() {
        // A tate game (3:4) on a short space: the full width would be 1440 high.
        assertEquals(750 to 1000, SurfaceSize.of(false, w, 1000, 224, 256, 3f / 4f))
    }

    @Test
    fun integerTakesTheLargestScaleThatFitsBothWays() {
        assertEquals(1024 to 896, SurfaceSize.of(true, w, h, 256, 224, 4f / 3f))
        // Width allows 4, height only 2.
        assertEquals(512 to 448, SurfaceSize.of(true, w, 500, 256, 224, 4f / 3f))
        // Never below 1, even when the picture is larger than the space.
        assertEquals(256 to 224, SurfaceSize.of(true, 200, 100, 256, 224, 4f / 3f))
    }

    @Test
    fun nothingWithoutSpaceOrPicture() {
        assertNull(SurfaceSize.of(false, 0, h, 256, 224, 4f / 3f))
        assertNull(SurfaceSize.of(true, w, h, 0, 224, 4f / 3f))
        assertNull(SurfaceSize.of(false, w, h, 256, 224, 0f))
    }
}
