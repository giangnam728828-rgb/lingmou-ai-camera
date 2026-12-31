package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraSizeSelectorTest {
    @Test
    fun previewSelectsSizeClosestTo16By9WithinCap() {
        val sizes = listOf(
            SizeI(4096, 2304), // 9.4MP > cap
            SizeI(1920, 1080), // 2.07MP, 16:9
            SizeI(1600, 1200), // 1.92MP, 4:3
            SizeI(1280, 720),  // 0.92MP, 16:9
        )
        assertEquals(SizeI(1920, 1080), CameraSizeSelector.selectPreviewSize(sizes))
        assertEquals(
            SizeI(1280, 720),
            CameraSizeSelector.selectPreviewSize(sizes, maxPixels = 1_000_000L),
        )
    }

    @Test
    fun previewFallsBackToSmallestValidWhenAllSizesExceedCap() {
        val sizes = listOf(SizeI(4096, 2160), SizeI(3840, 2160), SizeI(3000, 2000))
        assertEquals(SizeI(3000, 2000), CameraSizeSelector.selectPreviewSize(sizes, maxPixels = 100_000L))
    }

    @Test
    fun previewIgnoresInvalidSizesAndReturnsNullWhenNoneUsable() {
        val sizes = listOf(SizeI(0, 1080), SizeI(1920, -1), SizeI(1920, 1080))
        assertEquals(SizeI(1920, 1080), CameraSizeSelector.selectPreviewSize(sizes))
        assertNull(CameraSizeSelector.selectPreviewSize(listOf(SizeI(0, 0), SizeI(-10, 20))))
        assertNull(CameraSizeSelector.selectPreviewSize(emptyList()))
    }

    @Test
    fun jpegSelectsLargestSizeWithinCap() {
        val sizes = listOf(
            SizeI(8192, 6144), // 50MP > 12MP cap
            SizeI(4096, 3072), // 12.6MP > cap
            SizeI(4096, 2304), // 9.4MP <= cap
            SizeI(1920, 1080),
        )
        assertEquals(SizeI(4096, 2304), CameraSizeSelector.selectJpegSize(sizes))
        assertEquals(
            SizeI(1920, 1080),
            CameraSizeSelector.selectJpegSize(sizes, maxPixels = 3_000_000L),
        )
    }

    @Test
    fun jpegCapBoundaryIsInclusiveAndOversizedOnlyFallsBackToSmallestValid() {
        assertEquals(
            SizeI(4000, 3000),
            CameraSizeSelector.selectJpegSize(listOf(SizeI(4000, 3000)), maxPixels = 12_000_000L),
        )
        // 8000x3000 = 24MP is over cap; 3000x2000 = 6MP is under.
        assertEquals(
            SizeI(3000, 2000),
            CameraSizeSelector.selectJpegSize(
                listOf(SizeI(8000, 3000), SizeI(3000, 2000), SizeI(2000, 2000)),
                maxPixels = 12_000_000L,
            ),
        )
        // No size within cap -> smallest valid size is used instead of failing.
        val oversized = listOf(SizeI(8000, 6000), SizeI(5000, 4000))
        assertEquals(SizeI(5000, 4000), CameraSizeSelector.selectJpegSize(oversized, maxPixels = 1_000_000L))
    }

    @Test
    fun jpegHandlesAbnormalAndEmptyLists() {
        assertTrue(SizeI(1920, 1080).isValid)
        assertTrue(!SizeI(0, 1080).isValid)
        assertNull(CameraSizeSelector.selectJpegSize(listOf(SizeI(0, 1080), SizeI(-1, 200))))
        assertNull(CameraSizeSelector.selectJpegSize(emptyList()))
        assertEquals(SizeI(1280, 720), CameraSizeSelector.selectJpegSize(listOf(SizeI(0, 0), SizeI(1280, 720))))
    }
}
