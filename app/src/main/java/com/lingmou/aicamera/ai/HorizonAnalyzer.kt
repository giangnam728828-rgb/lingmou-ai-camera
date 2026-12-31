package com.lingmou.aicamera.ai

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

data class HorizonConfig(
    val minEdgeGradient: Float = 28f,
    val maxTiltDegrees: Float = 25f,
    val binDegrees: Float = 1f,
    val minConfidence: Float = 0.16f,
    val minEdgeWeight: Float = 400f,
    val minTiltToWarnDegrees: Float = 1.5f,
    val maxTiltToWarnDegrees: Float = 20f,
) {
    companion object {
        val DEFAULT = HorizonConfig()
    }
}

/**
 * Estimates the dominant near-horizontal line angle from a screen-oriented luma grid using image
 * gradients and an angle histogram. Returns valid=false when edge evidence is insufficient; no
 * angle is forced when the image has no line-like structure.
 */
object HorizonAnalyzer {
    fun analyze(
        frame: LumaFrame,
        config: HorizonConfig = HorizonConfig.DEFAULT,
    ): HorizonEstimate {
        val w = frame.width
        val h = frame.height
        if (w < 8 || h < 8) return HorizonEstimate(0f, 0f, false)
        val maxAngle = config.maxTiltDegrees
        val bins = (2 * maxAngle / config.binDegrees).roundToInt().coerceAtLeast(1)
        val weights = FloatArray(bins)
        var totalWeight = 0.0
        var edgeCount = 0
        for (y in 2 until h - 2) {
            for (x in 2 until w - 2) {
                val gx = (frame.at(x + 1, y) - frame.at(x - 1, y)).toFloat()
                val gy = (frame.at(x, y + 1) - frame.at(x, y - 1)).toFloat()
                val mag = abs(gx) + abs(gy)
                if (mag < config.minEdgeGradient) continue
                // Edge direction relative to horizontal: horizontal edge has gx~0, gy!=0.
                val angle = Math.toDegrees(atan2(-gx.toDouble(), gy.toDouble())).toFloat()
                if (abs(angle) > maxAngle) continue
                val idx = ((angle + maxAngle) / config.binDegrees).roundToInt().coerceIn(0, bins - 1)
                weights[idx] += mag
                totalWeight += mag
                edgeCount++
            }
        }
        if (edgeCount == 0 || totalWeight < config.minEdgeWeight) {
            return HorizonEstimate(0f, 0f, false, totalWeight.toFloat())
        }
        var peak = 0
        for (i in 1 until bins) if (weights[i] > weights[peak]) peak = i
        val peakWeight = weights[peak]
        if (peakWeight <= 0f) return HorizonEstimate(0f, 0f, false, totalWeight.toFloat())
        // Weighted average over the peak neighbourhood for sub-bin angle estimate.
        var num = 0.0
        var den = 0.0
        for (i in maxOf(0, peak - 2)..minOf(bins - 1, peak + 2)) {
            val wt = weights[i]
            if (wt <= 0f) continue
            val angle = -maxAngle + (i + 0.5f) * config.binDegrees
            num += wt * angle
            den += wt
        }
        val tilt = (num / den).toFloat()
        // Require the peak to dominate enough to be a line candidate, not isotropic texture.
        val confidence = (peakWeight / totalWeight * 1.6f).toFloat().coerceIn(0f, 1f)
        val valid = confidence >= config.minConfidence
        return HorizonEstimate(
            tiltDegrees = if (valid) tilt else 0f,
            confidence = confidence,
            valid = valid,
            edgeWeight = totalWeight.toFloat(),
        )
    }
}

object HorizonAdvisor {
    private val eligibleScenes = setOf(
        SceneCategory.LANDSCAPE,
        SceneCategory.SKY_COAST_MOUNTAIN,
        SceneCategory.BUILDING_CITY,
    )

    fun isSceneEligible(scene: SceneCategory?): Boolean = scene in eligibleScenes

    fun advise(
        scene: SceneCategory?,
        estimate: HorizonEstimate?,
        config: HorizonConfig = HorizonConfig.DEFAULT,
    ): HorizonAdvice? {
        if (estimate == null || !estimate.valid) return null
        if (!isSceneEligible(scene)) return null
        if (estimate.confidence < config.minConfidence) return null
        val tilt = estimate.tiltDegrees
        if (abs(tilt) < config.minTiltToWarnDegrees || abs(tilt) > config.maxTiltToWarnDegrees) return null
        val direction = if (tilt > 0f) "向右下" else "向左下"
        return HorizonAdvice(
            tiltDegrees = tilt,
            confidence = estimate.confidence,
            message = "画面可能倾斜约 %.1f°（%s），建议保持水平".format(abs(tilt), direction),
        )
    }
}
