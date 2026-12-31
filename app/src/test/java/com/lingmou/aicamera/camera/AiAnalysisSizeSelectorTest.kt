package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiAnalysisSizeSelectorTest {
    @Test
    fun prefers640x360For16By9PreviewAnd640x480For4By3Preview() {
        val sizes = listOf(
            SizeI(1920, 1080),
            SizeI(1280, 720),
            SizeI(640, 480),
            SizeI(640, 360),
            SizeI(320, 240),
        )
        assertEquals(
            SizeI(640, 360),
            AiAnalysisSizeSelector.selectAnalysisSize(sizes, previewWidth = 4096, previewHeight = 2304),
        )
        assertEquals(
            SizeI(640, 480),
            AiAnalysisSizeSelector.selectAnalysisSize(sizes, previewWidth = 4000, previewHeight = 3000),
        )
    }

    @Test
    fun choosesClosestAvailableWhenPreferredSizesAbsentAndHandlesEmptyOrInvalid() {
        val onlyLarge = listOf(SizeI(1920, 1080), SizeI(1280, 720))
        assertEquals(
            SizeI(1280, 720),
            AiAnalysisSizeSelector.selectAnalysisSize(onlyLarge, previewWidth = 1920, previewHeight = 1080),
        )
        assertEquals(
            SizeI(640, 480),
            AiAnalysisSizeSelector.selectAnalysisSize(
                listOf(SizeI(0, 0), SizeI(640, 480)),
                previewWidth = 1080,
                previewHeight = 1920,
            ),
        )
        assertNull(AiAnalysisSizeSelector.selectAnalysisSize(emptyList(), 1920, 1080))
        assertNull(AiAnalysisSizeSelector.selectAnalysisSize(listOf(SizeI(-1, 480)), 1920, 1080))
        // Preview aspect selection works with rotated (portrait) preview dimensions too.
        assertEquals(
            SizeI(640, 360),
            AiAnalysisSizeSelector.selectAnalysisSize(
                listOf(SizeI(640, 480), SizeI(640, 360)),
                previewWidth = 1080,
                previewHeight = 1920,
            ),
        )
    }
}
