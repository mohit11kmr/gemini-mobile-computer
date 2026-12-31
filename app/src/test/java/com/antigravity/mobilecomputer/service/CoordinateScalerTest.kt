package com.antigravity.mobilecomputer.service

import org.junit.Assert.assertEquals
import org.junit.Test

class CoordinateScalerTest {

    @Test
    fun denormalize_midpoint_mapsToCenterPixels() {
        val pt = CoordinateScaler.denormalize(500, 500, 1080, 2400)
        assertEquals(540f, pt.x, 0.01f)
        assertEquals(1200f, pt.y, 0.01f)
    }

    @Test
    fun denormalize_outOfBounds_clampsWithinScreen() {
        val pt = CoordinateScaler.denormalize(-20, 1400, 1080, 2400)
        assertEquals(0f, pt.x, 0.01f)
        assertEquals(2399f, pt.y, 0.01f)
    }

    @Test
    fun denormalize_zeroOrNegativeDimensions_returnsOriginSafely() {
        val pt = CoordinateScaler.denormalize(500, 500, 0, -100)
        assertEquals(0f, pt.x, 0.01f)
        assertEquals(0f, pt.y, 0.01f)
    }

    @Test
    fun scaledBitmapSize_tallScreen_preservesAspectRatioAtMaxEdge() {
        val dims = CoordinateScaler.scaledBitmapSize(1080, 2400, maxLongEdge = 1280)
        assertEquals(576, dims.width)
        assertEquals(1280, dims.height)
    }

    @Test
    fun scaledBitmapSize_alreadyWithinLimit_keepsOriginalDimensions() {
        val dims = CoordinateScaler.scaledBitmapSize(720, 1280, maxLongEdge = 1280)
        assertEquals(720, dims.width)
        assertEquals(1280, dims.height)
    }
}
