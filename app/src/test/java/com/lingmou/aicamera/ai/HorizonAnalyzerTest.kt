package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.tan

class HorizonAnalyzerTest {
    private fun tiltedLineFrame(
        w: Int = 140,
        h: Int = 90,
        tiltDegrees: Float,
        noise: Boolean = false,
    ): LumaFrame {
        val cx = w / 2f
        val cy = h / 2f
        val slope = tan(Math.toRadians(tiltDegrees.toDouble())).toFloat()
        val values = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val lineY = cy + slope * (x - cx)
            // Anti-aliased 3px ramp keeps the gradient normal aligned with the line slope:
            // low above, high below => gradient points down; positive slope => positive tilt.
            val d = y - lineY
            val ramp = ((d + 1.5f) / 3f).coerceIn(0f, 1f)
            val base = (25f + 200f * ramp).toInt()
            if (noise) (base - ((x * 37 + y * 17) % 11)).coerceIn(0, 255) else base
        }
        return LumaFrame.fromInts(w, h, values)
    }

    @Test
    fun estimatesTiltForLevelAndInclinedLines() {
        val level = HorizonAnalyzer.analyze(tiltedLineFrame(tiltDegrees = 0f))
        assertTrue(level.valid)
        assertTrue("tilt=${level.tiltDegrees} conf=${level.confidence}", kotlin.math.abs(level.tiltDegrees) <= 1.0f)

        val plus = HorizonAnalyzer.analyze(tiltedLineFrame(tiltDegrees = 3.5f))
        assertTrue(plus.valid)
        assertEquals(3.5f, plus.tiltDegrees, 1.5f)

        val minus = HorizonAnalyzer.analyze(tiltedLineFrame(tiltDegrees = -4.0f))
        assertTrue(minus.valid)
        assertEquals(-4.0f, minus.tiltDegrees, 1.5f)
    }

    @Test
    fun ambiguousOrFlatFramesAreInvalidRatherThanForcingAnAngle() {
        val flat = LumaFrame.fromInts(80, 60, IntArray(80 * 60) { 120 })
        assertFalse(HorizonAnalyzer.analyze(flat).valid)

        // Diagonal 45-degree checker texture is outside the near-horizontal search window.
        val checker = LumaFrame.fromInts(80, 80, IntArray(80 * 80) { i ->
            val x = i % 80; val y = i / 80
            if (((x + y) / 4) % 2 == 0) 30 else 220
        })
        assertFalse(HorizonAnalyzer.analyze(checker).valid)

        // Very weak edge contrast below threshold.
        val weak = LumaFrame.fromInts(80, 60, IntArray(80 * 60) { i ->
            if (i / 80 > 30) 128 else 120
        })
        assertFalse(HorizonAnalyzer.analyze(weak, HorizonConfig(minEdgeGradient = 20f, minEdgeWeight = 5000f)).valid)
    }

    @Test
    fun advisorRequiresValidConfidenceTiltThresholdAndEligibleScene() {
        val good = HorizonEstimate(tiltDegrees = -3.2f, confidence = 0.7f, valid = true)
        val advice = HorizonAdvisor.advise(SceneCategory.LANDSCAPE, good)
        assertNotNull(advice)
        assertTrue(advice!!.message.contains("3.2"))
        assertTrue(advice.message.contains("向左下"))
        assertNotNull(HorizonAdvisor.advise(SceneCategory.BUILDING_CITY, good))
        assertNotNull(HorizonAdvisor.advise(SceneCategory.SKY_COAST_MOUNTAIN, good))
        assertNull(HorizonAdvisor.advise(SceneCategory.PORTRAIT, good))
        assertNull(HorizonAdvisor.advise(SceneCategory.FOOD, good))
        assertNull(HorizonAdvisor.advise(null, good))

        // Threshold boundary: default 1.5 deg; 1.4 hidden, 1.6 shown.
        assertNull(HorizonAdvisor.advise(SceneCategory.LANDSCAPE, good.copy(tiltDegrees = 1.4f)))
        assertNotNull(HorizonAdvisor.advise(SceneCategory.LANDSCAPE, good.copy(tiltDegrees = 1.6f)))
        // Low confidence or invalid estimate hidden.
        assertNull(HorizonAdvisor.advise(SceneCategory.LANDSCAPE, good.copy(confidence = 0.05f, valid = false)))
        val lowValidFlag = HorizonEstimate(tiltDegrees = 3f, confidence = 0.10f, valid = true)
        assertNull(HorizonAdvisor.advise(SceneCategory.LANDSCAPE, lowValidFlag))
    }
}
