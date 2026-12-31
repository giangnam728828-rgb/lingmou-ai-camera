package com.lingmou.aicamera.ai

import kotlin.math.max

data class SceneEvaluatorConfig(
    val minScore: Float = 0.55f,
    val minMargin: Float = 0.06f,
    val requiredStableFrames: Int = 2,
    val clearAfterUncertainFrames: Int = 3,
    val confidenceSmoothing: Float = 0.55f,
    val facePortraitScore: Float = 0.85f,
)

/**
 * Converts per-frame mapped scene scores into a stable, debounced scene state. A single frame can
 * never switch the displayed scene; ambiguous or low-confidence frames are reported as uncertain
 * rather than guessing a scene.
 */
class SceneConfidenceEvaluator(
    private val config: SceneEvaluatorConfig = SceneEvaluatorConfig(),
) {
    private var stableCategory: SceneCategory? = null
    private var stableConfidence: Float = 0f
    private var candidate: SceneCategory? = null
    private var candidateFrames: Int = 0
    private var uncertainFrames: Int = 0
    private var smoothed: Float = 0f

    fun reset() {
        stableCategory = null
        stableConfidence = 0f
        candidate = null
        candidateFrames = 0
        uncertainFrames = 0
        smoothed = 0f
    }

    fun evaluate(mapped: List<SceneScore>, faceCount: Int = 0): SceneState {
        val combined = mapped
            .filter { it.category != SceneCategory.OTHER && it.score.isFinite() && it.score > 0f }
            .associate { it.category to it.score }
            .toMutableMap()
        if (faceCount > 0) {
            // A detected face is a strong portrait signal; boost it so it wins over ambiguous
            // scene labels while still requiring multi-frame confirmation.
            combined[SceneCategory.PORTRAIT] = max(
                combined[SceneCategory.PORTRAIT] ?: 0f,
                config.facePortraitScore,
            ) + 0.25f
        }
        val sorted = combined.entries.sortedByDescending { it.value }
        val top = sorted.firstOrNull()
        val second = sorted.getOrNull(1)
        val topScore = top?.value ?: 0f
        val marginOk = second == null || topScore - second.value >= config.minMargin
        val confident = top != null && topScore >= config.minScore && marginOk

        if (!confident) {
            uncertainFrames++
            candidate = null
            candidateFrames = 0
            if (uncertainFrames >= config.clearAfterUncertainFrames) {
                stableCategory = null
                stableConfidence = 0f
                smoothed = 0f
            }
            return if (stableCategory != null) {
                SceneState(stableCategory, stableConfidence, SceneStatus.STABLE)
            } else {
                SceneState(null, 0f, SceneStatus.UNCERTAIN)
            }
        }

        uncertainFrames = 0
        val cat = top!!.key
        if (cat == stableCategory) {
            candidate = null
            candidateFrames = 0
            smoothed = if (smoothed == 0f) topScore else smoothed * (1f - config.confidenceSmoothing) + topScore * config.confidenceSmoothing
            stableConfidence = smoothed
            return SceneState(stableCategory, stableConfidence, SceneStatus.STABLE)
        }
        if (cat == candidate) {
            candidateFrames++
        } else {
            candidate = cat
            candidateFrames = 1
        }
        return if (candidateFrames >= config.requiredStableFrames) {
            stableCategory = cat
            stableConfidence = topScore.coerceAtMost(1f)
            smoothed = topScore.coerceAtMost(1f)
            candidate = null
            candidateFrames = 0
            SceneState(stableCategory, stableConfidence, SceneStatus.STABLE)
        } else {
            // Keep the previous stable scene until the new candidate is confirmed.
            if (stableCategory != null) {
                SceneState(stableCategory, stableConfidence, SceneStatus.STABLE)
            } else {
                SceneState(null, topScore, SceneStatus.INITIALIZING)
            }
        }
    }
}
