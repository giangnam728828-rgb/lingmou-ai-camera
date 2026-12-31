package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneConfidenceEvaluatorTest {
    private fun scores(vararg pairs: Pair<SceneCategory, Float>): List<SceneScore> =
        pairs.map { SceneScore(it.first, it.second, emptyList()) }

    @Test
    fun singleFrameCannotBecomeStableUntilRequiredFramesAndDebouncesSwitches() {
        val evaluator = SceneConfidenceEvaluator(SceneEvaluatorConfig(requiredStableFrames = 2))
        val portrait = scores(SceneCategory.PORTRAIT to 0.9f)
        val first = evaluator.evaluate(portrait)
        assertNull(first.category)
        assertEquals(SceneStatus.INITIALIZING, first.status)
        assertEquals("正在识别", first.displayText)
        val second = evaluator.evaluate(portrait)
        assertEquals(SceneCategory.PORTRAIT, second.category)
        assertEquals(SceneStatus.STABLE, second.status)
        assertEquals("人像", second.displayText)

        // One food frame must not switch the displayed scene.
        val food = scores(SceneCategory.FOOD to 0.95f)
        val afterOneFood = evaluator.evaluate(food)
        assertEquals(SceneCategory.PORTRAIT, afterOneFood.category)
        assertEquals(SceneStatus.STABLE, afterOneFood.status)
        // Second consecutive food frame switches.
        val afterTwoFood = evaluator.evaluate(food)
        assertEquals(SceneCategory.FOOD, afterTwoFood.category)
        assertEquals("食物", afterTwoFood.displayText)
    }

    @Test
    fun lowConfidenceOrAmbiguousResultsBecomeUncertainAndClearAfterConsecutiveFrames() {
        val evaluator = SceneConfidenceEvaluator(
            SceneEvaluatorConfig(requiredStableFrames = 1, clearAfterUncertainFrames = 3),
        )
        val low = scores(SceneCategory.FOOD to 0.30f)
        val state = evaluator.evaluate(low)
        assertNull(state.category)
        assertEquals(SceneStatus.UNCERTAIN, state.status)
        assertEquals("未识别", state.displayText)

        // Build stable portrait, then inconsistent/ambiguous frames keep it briefly and clear later.
        evaluator.evaluate(scores(SceneCategory.PORTRAIT to 0.9f))
        val ambiguous = scores(
            SceneCategory.PORTRAIT to 0.70f,
            SceneCategory.FOOD to 0.68f,
        )
        assertEquals(SceneCategory.PORTRAIT, evaluator.evaluate(ambiguous).category)
        assertEquals(SceneCategory.PORTRAIT, evaluator.evaluate(ambiguous).category)
        val cleared = evaluator.evaluate(ambiguous)
        assertNull(cleared.category)
        assertEquals(SceneStatus.UNCERTAIN, cleared.status)
    }

    @Test
    fun detectedFaceBoostsPortraitOverCompetingSceneLabel() {
        val evaluator = SceneConfidenceEvaluator(SceneEvaluatorConfig(requiredStableFrames = 1))
        val result = evaluator.evaluate(
            scores(SceneCategory.FOOD to 0.95f),
            faceCount = 1,
        )
        assertEquals(SceneCategory.PORTRAIT, result.category)
        assertTrue(result.confidence >= 0.55f)
    }

    @Test
    fun resetForgetsStableSceneAndSmoothing() {
        val evaluator = SceneConfidenceEvaluator(SceneEvaluatorConfig(requiredStableFrames = 2))
        evaluator.evaluate(scores(SceneCategory.PET to 0.9f))
        evaluator.evaluate(scores(SceneCategory.PET to 0.9f))
        evaluator.reset()
        val state = evaluator.evaluate(scores(SceneCategory.PET to 0.9f))
        assertNull(state.category)
        assertEquals(SceneStatus.INITIALIZING, state.status)
    }
}
