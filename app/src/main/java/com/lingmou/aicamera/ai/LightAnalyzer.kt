package com.lingmou.aicamera.ai

import kotlin.math.abs
import kotlin.math.sqrt

/** Analyzes the low-resolution luma grid for brightness, contrast, region balance and backlight. */
object LightAnalyzer {
    private const val HIST_SIZE = 256

    fun analyze(
        frame: LumaFrame,
        faceRects: List<NormalizedRect> = emptyList(),
        config: LightConfig = LightConfig.DEFAULT,
    ): LightAnalysis {
        val total = frame.width * frame.height
        val histogram = IntArray(HIST_SIZE)
        var sum = 0.0
        for (y in 0 until frame.height) {
            for (x in 0 until frame.width) {
                val v = frame.at(x, y)
                histogram[v]++
                sum += v
            }
        }
        val mean = (sum / total).toFloat()
        var variance = 0.0
        var darkCount = 0
        var highlightCount = 0
        for (y in 0 until frame.height) {
            for (x in 0 until frame.width) {
                val v = frame.at(x, y)
                val d = v - mean
                variance += d * d
                if (v <= config.darkLumaThreshold) darkCount++
                if (v >= config.highlightLumaThreshold) highlightCount++
            }
        }
        val median = percentileFromHistogram(histogram, total, 0.5f).toFloat()
        val p10 = percentileFromHistogram(histogram, total, 0.10f).toFloat()
        val p90 = percentileFromHistogram(histogram, total, 0.90f).toFloat()
        val stdDev = sqrt((variance / total).toFloat())
        val darkFraction = darkCount.toFloat() / total
        val highlightFraction = highlightCount.toFloat() / total

        var topSum = 0.0; var topN = 0
        var bottomSum = 0.0; var bottomN = 0
        var leftSum = 0.0; var leftN = 0
        var rightSum = 0.0; var rightN = 0
        var centerSum = 0.0; var centerN = 0
        var edgeSum = 0.0; var edgeN = 0
        var faceSum = 0.0; var faceN = 0
        var bgSum = 0.0; var bgN = 0
        val faces = faceRects.filter { it.isValid }.map { it.clamped() }
        val cx0 = 0.25f; val cx1 = 0.75f; val cy0 = 0.25f; val cy1 = 0.75f
        for (y in 0 until frame.height) {
            val ny = (y + 0.5f) / frame.height
            for (x in 0 until frame.width) {
                val nx = (x + 0.5f) / frame.width
                val v = frame.at(x, y)
                if (ny < 0.5f) { topSum += v; topN++ } else { bottomSum += v; bottomN++ }
                if (nx < 0.5f) { leftSum += v; leftN++ } else { rightSum += v; rightN++ }
                if (nx in cx0..cx1 && ny in cy0..cy1) { centerSum += v; centerN++ } else { edgeSum += v; edgeN++ }
                if (faces.isNotEmpty()) {
                    val inFace = faces.any { nx in it.left..it.right && ny in it.top..it.bottom }
                    if (inFace) { faceSum += v; faceN++ } else { bgSum += v; bgN++ }
                }
            }
        }
        val faceMean = if (faceN > 0) (faceSum / faceN).toFloat() else null
        val backgroundMean = if (bgN > 0) (bgSum / bgN).toFloat() else null
        val metrics = LightMetrics(
            mean = mean,
            median = median,
            contrast = p90 - p10,
            stdDev = stdDev,
            darkFraction = darkFraction,
            highlightFraction = highlightFraction,
            topMean = (topSum / topN).toFloat(),
            bottomMean = (bottomSum / bottomN).toFloat(),
            leftMean = (leftSum / leftN).toFloat(),
            rightMean = (rightSum / rightN).toFloat(),
            centerMean = (centerSum / centerN).toFloat(),
            edgeMean = (edgeSum / edgeN).toFloat(),
            faceMean = faceMean,
            backgroundMean = backgroundMean,
        )

        val advices = mutableListOf<LightAdvice>()
        val backlight = faceMean != null && backgroundMean != null &&
            backgroundMean - faceMean >= config.backlightFaceDelta &&
            backgroundMean >= config.backlightBackgroundMin
        if (backlight) {
            advices += LightAdvice(
                LightAdviceCode.BACKLIGHT,
                "背景较亮，可能存在逆光，建议侧移或为面部补光",
                severity = 3,
            )
        }
        val dark = mean < config.darkMeanThreshold || darkFraction >= config.darkFractionThreshold
        if (dark) {
            advices += LightAdvice(
                LightAdviceCode.LOW_LIGHT,
                "画面可能偏暗，建议增加光线或靠近主体",
                severity = 3,
            )
        }
        val overexposed = highlightFraction >= config.highlightFractionThreshold
        if (overexposed) {
            advices += LightAdvice(
                LightAdviceCode.OVEREXPOSED,
                "高光可能过曝，建议降低曝光或避开强光",
                severity = 2,
            )
        }
        val shadowDetail = darkFraction >= config.shadowFractionThreshold && !dark
        if (shadowDetail) {
            advices += LightAdvice(
                LightAdviceCode.SHADOW_DETAIL,
                "暗部细节可能不足，建议调整角度或补充光线",
                severity = 2,
            )
        }
        val uneven = abs(metrics.topMean - metrics.bottomMean) >= config.unevenDelta ||
            abs(metrics.leftMean - metrics.rightMean) >= config.unevenDelta
        if (uneven) {
            advices += LightAdvice(
                LightAdviceCode.UNEVEN_LIGHT,
                "光线分布可能不均匀，建议调整构图或补光",
                severity = 1,
            )
        }
        if (advices.isEmpty() && mean in config.goodMeanMin..config.goodMeanMax) {
            advices += LightAdvice(
                LightAdviceCode.GOOD,
                "当前光线条件较好",
                severity = 0,
            )
        }
        return LightAnalysis(metrics, advices.sortedBy { it.code.priority })
    }

    private fun percentileFromHistogram(histogram: IntArray, total: Int, fraction: Float): Int {
        val target = (total * fraction).toInt().coerceIn(0, total - 1)
        var acc = 0
        for (v in 0 until HIST_SIZE) {
            acc += histogram[v]
            if (acc > target) return v
        }
        return HIST_SIZE - 1
    }
}
