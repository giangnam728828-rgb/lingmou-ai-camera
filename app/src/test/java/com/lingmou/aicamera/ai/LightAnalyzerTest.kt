package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LightAnalyzerTest {
    private fun uniform(w: Int, h: Int, value: Int): LumaFrame =
        LumaFrame.fromInts(w, h, IntArray(w * h) { value })

    private fun splitVertical(w: Int, h: Int, left: Int, right: Int): LumaFrame =
        LumaFrame.fromInts(w, h, IntArray(w * h) { i -> if (i % w < w / 2) left else right })

    @Test
    fun uniformFramesReportHistogramMetricsAndExpectedAdvice() {
        val good = LightAnalyzer.analyze(uniform(20, 20, 120))
        assertEquals(120f, good.metrics.mean, 0.01f)
        assertEquals(120f, good.metrics.median, 0.01f)
        assertEquals(0f, good.metrics.contrast, 0.01f)
        assertEquals(0f, good.metrics.darkFraction, 0.001f)
        assertEquals(0f, good.metrics.highlightFraction, 0.001f)
        assertEquals(LightAdviceCode.GOOD, good.primary?.code)
        assertNull(good.metrics.faceMean)

        val dark = LightAnalyzer.analyze(uniform(20, 20, 30))
        assertEquals(1f, dark.metrics.darkFraction, 0.001f)
        assertEquals(LightAdviceCode.LOW_LIGHT, dark.primary?.code)
        assertTrue(dark.advices.none { it.code == LightAdviceCode.GOOD })

        val bright = LightAnalyzer.analyze(uniform(20, 20, 245))
        assertEquals(1f, bright.metrics.highlightFraction, 0.001f)
        assertEquals(LightAdviceCode.OVEREXPOSED, bright.primary?.code)
    }

    @Test
    fun darkFractionThresholdAndShadowDetailAreDistinctFromLowLight() {
        val w = 20; val h = 20
        // 35% dark pixels + rest bright: darkFraction 0.35 crosses shadow threshold, mean stays high.
        val frame = LumaFrame.fromInts(w, h, IntArray(w * h) { i -> if (i < 140) 20 else 180 })
        val result = LightAnalyzer.analyze(frame)
        assertTrue(result.metrics.darkFraction >= 0.34f)
        assertTrue(result.metrics.mean > LightConfig.DEFAULT.darkMeanThreshold)
        assertTrue(result.advices.any { it.code == LightAdviceCode.SHADOW_DETAIL })
        assertTrue(result.advices.none { it.code == LightAdviceCode.LOW_LIGHT })

        // 50% dark crosses dark-fraction threshold -> LOW_LIGHT even with mean ~100.
        val half = splitVertical(w, h, 20, 180)
        val halfLight = LightAnalyzer.analyze(half)
        assertEquals(0.5f, halfLight.metrics.darkFraction, 0.001f)
        assertTrue(halfLight.advices.any { it.code == LightAdviceCode.LOW_LIGHT })
        assertEquals(LightAdviceCode.LOW_LIGHT, halfLight.primary?.code)
    }

    @Test
    fun backlightDetectionUsesFaceBackgroundDifferenceAndBoundaries() {
        val frame = splitVertical(20, 20, 155, 180)
        val face = listOf(NormalizedRect(0f, 0f, 0.5f, 1f))
        val boundaryHit = LightAnalyzer.analyze(frame, face)
        assertNotNull(boundaryHit.metrics.faceMean)
        assertNotNull(boundaryHit.metrics.backgroundMean)
        assertEquals(155f, boundaryHit.metrics.faceMean!!, 0.5f)
        assertEquals(180f, boundaryHit.metrics.backgroundMean!!, 0.5f)
        assertTrue(boundaryHit.advices.any { it.code == LightAdviceCode.BACKLIGHT })
        assertEquals(LightAdviceCode.BACKLIGHT, boundaryHit.primary?.code)
        assertTrue(boundaryHit.primary!!.message.contains("可能"))

        // Delta one below threshold: no backlight.
        val deltaMiss = LightAnalyzer.analyze(splitVertical(20, 20, 156, 180), face)
        assertTrue(deltaMiss.advices.none { it.code == LightAdviceCode.BACKLIGHT })

        // Background below minimum brightness: no backlight even with large difference.
        val dimBackground = LightAnalyzer.analyze(splitVertical(20, 20, 120, 164), face)
        assertTrue(dimBackground.advices.none { it.code == LightAdviceCode.BACKLIGHT })

        // Custom threshold makes the boundary configurable.
        val custom = LightAnalyzer.analyze(
            splitVertical(20, 20, 156, 180),
            face,
            LightConfig(backlightFaceDelta = 24f, backlightBackgroundMin = 165f),
        )
        assertTrue(custom.advices.any { it.code == LightAdviceCode.BACKLIGHT })

        // No face => face/background metrics absent and no backlight inference.
        val noFace = LightAnalyzer.analyze(frame)
        assertNull(noFace.metrics.faceMean)
        assertNull(noFace.metrics.backgroundMean)
        assertTrue(noFace.advices.none { it.code == LightAdviceCode.BACKLIGHT })
    }

    @Test
    fun unevenLightComparesQuadrantsAndCanBeConfigured() {
        val topBright = LumaFrame.fromInts(20, 20, IntArray(400) { i -> if (i / 20 < 10) 170 else 100 })
        val result = LightAnalyzer.analyze(topBright)
        assertTrue(result.metrics.topMean - result.metrics.bottomMean >= 55f)
        assertTrue(result.advices.any { it.code == LightAdviceCode.UNEVEN_LIGHT })

        val relaxed = LightAnalyzer.analyze(
            topBright,
            config = LightConfig(unevenDelta = 100f),
        )
        assertTrue(relaxed.advices.none { it.code == LightAdviceCode.UNEVEN_LIGHT })
    }

    @Test
    fun contrastAndPercentilesReflectDistribution() {
        val values = IntArray(200) { if (it < 100) 20 else 240 }
        val frame = LumaFrame.fromInts(20, 10, values)
        val result = LightAnalyzer.analyze(frame)
        assertTrue(result.metrics.contrast > 180f)
        assertTrue(result.metrics.stdDev > 80f)
        assertNotNull(result.metrics.centerMean)
        assertTrue(result.metrics.edgeMean > 0f)
    }
}
