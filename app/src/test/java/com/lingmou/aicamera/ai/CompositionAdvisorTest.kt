package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositionAdvisorTest {
    private fun rect(l: Float, t: Float, r: Float, b: Float) = NormalizedRect(l, t, r, b)

    @Test
    fun portraitCenteredSubjectSuggestsShiftingToThirds() {
        val advice = PortraitCompositionAnalyzer.analyze(listOf(rect(0.44f, 0.42f, 0.56f, 0.60f)))
        assertNotNull(advice)
        assertEquals("TOO_CENTERED", advice!!.code)
        assertEquals("主体较居中，可略向右调整", advice.message)
    }

    @Test
    fun portraitSubjectOnThirdHasNoAdviceAndOffAreaGetsDirection() {
        assertNull(PortraitCompositionAnalyzer.analyze(listOf(rect(0.30f, 0.30f, 0.42f, 0.46f))))
        val leftOff = PortraitCompositionAnalyzer.analyze(listOf(rect(0.15f, 0.45f, 0.25f, 0.65f)))
        assertNotNull(leftOff)
        assertEquals("主体可略向右调整", leftOff!!.message)
        val rightOff = PortraitCompositionAnalyzer.analyze(listOf(rect(0.75f, 0.45f, 0.85f, 0.65f)))
        assertNotNull(rightOff)
        assertEquals("主体可略向左调整", rightOff!!.message)
    }

    @Test
    fun portraitHeadroomAndCrowdedRulesTrigger() {
        val tight = PortraitCompositionAnalyzer.analyze(listOf(rect(0.30f, 0.02f, 0.42f, 0.20f)))
        assertNotNull(tight)
        assertEquals("HEADROOM_TIGHT", tight!!.code)

        val crowded = PortraitCompositionAnalyzer.analyze(
            listOf(
                rect(0.42f, 0.35f, 0.50f, 0.50f),
                rect(0.48f, 0.36f, 0.56f, 0.51f),
                rect(0.45f, 0.42f, 0.53f, 0.57f),
            ),
        )
        assertNotNull(crowded)
        assertEquals("CROWDED", crowded!!.code)
    }

    @Test
    fun saliencyLocatesTexturedRegionAndSuppressesLowConfidence() {
        val left = texturedFrame(120, 80, leftBlock = true)
        val leftRegion = SaliencyAnalyzer.analyze(left)
        assertTrue(leftRegion.reliable)
        assertTrue(leftRegion.centerX < 0.40f)
        val leftAdvice = NonPortraitCompositionAdvisor.analyze(leftRegion)
        assertNotNull(leftAdvice)
        assertEquals("SUBJECT_LEFT", leftAdvice!!.code)
        assertTrue(leftAdvice.message.contains("偏左"))

        val right = texturedFrame(120, 80, leftBlock = false)
        val rightRegion = SaliencyAnalyzer.analyze(right)
        assertTrue(rightRegion.centerX > 0.60f)
        val rightAdvice = NonPortraitCompositionAdvisor.analyze(rightRegion)
        assertNotNull(rightAdvice)
        assertEquals("SUBJECT_RIGHT", rightAdvice!!.code)

        val flat = LumaFrame.fromInts(60, 40, IntArray(60 * 40) { 128 })
        val flatRegion = SaliencyAnalyzer.analyze(flat)
        assertFalse(flatRegion.reliable)
        assertNull(NonPortraitCompositionAdvisor.analyze(flatRegion))
    }

    private fun texturedFrame(w: Int, h: Int, leftBlock: Boolean): LumaFrame {
        val x0 = if (leftBlock) 10 else 80
        val x1 = x0 + 30
        val values = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in x0 until x1 && y in 20 until 60) {
                if ((x + y) % 2 == 0) 20 else 235
            } else {
                128
            }
        }
        return LumaFrame.fromInts(w, h, values)
    }
}
