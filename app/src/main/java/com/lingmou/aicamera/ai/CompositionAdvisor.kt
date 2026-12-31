package com.lingmou.aicamera.ai

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

data class CompositionConfig(
    val centerDeadZoneX: Float = 0.08f,
    val centerDeadZoneY: Float = 0.12f,
    val thirdsX: Float = 1f / 3f,
    val thirdsY: Float = 1f / 3f,
    val thirdsTolerance: Float = 0.11f,
    val headroomMin: Float = 0.07f,
    val crowdFaceCount: Int = 3,
    val crowdAverageDistance: Float = 0.24f,
    val saliencyMinConfidence: Float = 0.32f,
    val saliencySideThreshold: Float = 0.40f,
    val saliencyTopThreshold: Float = 0.12f,
) {
    companion object {
        val DEFAULT = CompositionConfig()
    }
}

/** Portrait composition guidance based on face bounding boxes already mapped into view space. */
object PortraitCompositionAnalyzer {
    fun analyze(
        faces: List<NormalizedRect>,
        config: CompositionConfig = CompositionConfig.DEFAULT,
    ): CompositionAdvice? {
        val valid = faces.filter { it.isValid }.map { it.clamped() }
        if (valid.isEmpty()) return null

        if (valid.size >= config.crowdFaceCount) {
            var sum = 0f
            var pairs = 0
            for (i in valid.indices) {
                for (j in i + 1 until valid.size) {
                    sum += hypot(valid[i].centerX - valid[j].centerX, valid[i].centerY - valid[j].centerY)
                    pairs++
                }
            }
            val avgDist = if (pairs > 0) sum / pairs else 0f
            if (avgDist < config.crowdAverageDistance) {
                return CompositionAdvice("CROWDED", "多人画面可能较拥挤，建议靠近或分散主体", severity = 2)
            }
        }

        val subject = valid.maxByOrNull { it.area } ?: valid.first()
        if (subject.top < config.headroomMin) {
            return CompositionAdvice("HEADROOM_TIGHT", "头顶留白可能偏少，建议稍抬高取景", severity = 2)
        }

        val cx = subject.centerX
        val cy = subject.centerY
        val centered = abs(cx - 0.5f) <= config.centerDeadZoneX && abs(cy - 0.5f) <= config.centerDeadZoneY
        if (centered) {
            return if (cx <= 0.5f) {
                CompositionAdvice("TOO_CENTERED", "主体较居中，可略向右调整", severity = 1)
            } else {
                CompositionAdvice("TOO_CENTERED", "主体较居中，可略向左调整", severity = 1)
            }
        }

        val tx = if (cx < 0.5f) config.thirdsX else 1f - config.thirdsX
        val ty = if (cy < 0.5f) config.thirdsY else 1f - config.thirdsY
        val distance = hypot(cx - tx, cy - ty)
        if (distance > config.thirdsTolerance) {
            return if (cx < 0.5f) {
                CompositionAdvice("OFF_RECOMMENDED_AREA", "主体可略向右调整", severity = 1)
            } else {
                CompositionAdvice("OFF_RECOMMENDED_AREA", "主体可略向左调整", severity = 1)
            }
        }
        return null
    }
}

/**
 * Heuristic visual saliency from luma gradients. It estimates where the most textured/high-detail
 * region is; it is NOT semantic object detection and is reported with a confidence that can be too
 * low to produce advice.
 */
object SaliencyAnalyzer {
    fun analyze(frame: LumaFrame): SaliencyRegion {
        val w = frame.width
        val h = frame.height
        var totalWeight = 0.0
        var sumX = 0.0
        var sumY = 0.0
        var strongCount = 0
        var minX = w.toFloat()
        var maxX = 0f
        var minY = h.toFloat()
        var maxY = 0f
        var maxMag = 0f
        val mags = FloatArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val gx = frame.at(x + 1, y) - frame.at(x - 1, y)
                val gy = frame.at(x, y + 1) - frame.at(x, y - 1)
                val mag = sqrt((gx * gx + gy * gy).toFloat())
                mags[y * w + x] = mag
                if (mag > maxMag) maxMag = mag
            }
        }
        val floor = maxOf(12f, maxMag * 0.25f)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val mag = mags[y * w + x]
                if (mag < floor) continue
                val weight = mag - floor + 1f
                totalWeight += weight
                sumX += weight * (x + 0.5)
                sumY += weight * (y + 0.5)
                strongCount++
                if (x < minX) minX = x.toFloat()
                if (x > maxX) maxX = x.toFloat()
                if (y < minY) minY = y.toFloat()
                if (y > maxY) maxY = y.toFloat()
            }
        }
        if (totalWeight <= 0.0 || strongCount == 0) {
            return SaliencyRegion(0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0f, false)
        }
        val cx = (sumX / totalWeight / w).toFloat().coerceIn(0f, 1f)
        val cy = (sumY / totalWeight / h).toFloat().coerceIn(0f, 1f)
        val coverage = strongCount.toFloat() / (w * h).toFloat()
        val energyConfidence = (maxMag / 90f).coerceIn(0f, 1f)
        val spreadConfidence = (coverage * 6f).coerceIn(0f, 1f)
        val confidence = (energyConfidence * (0.45f + 0.55f * spreadConfidence)).coerceIn(0f, 1f)
        return SaliencyRegion(
            centerX = cx,
            centerY = cy,
            left = (minX / w).coerceIn(0f, 1f),
            top = (minY / h).coerceIn(0f, 1f),
            right = (maxX / w).coerceIn(0f, 1f),
            bottom = (maxY / h).coerceIn(0f, 1f),
            confidence = confidence,
            reliable = confidence >= CompositionConfig.DEFAULT.saliencyMinConfidence,
        )
    }
}

/** Non-portrait guidance based on the heuristic saliency region only. */
object NonPortraitCompositionAdvisor {
    fun analyze(
        saliency: SaliencyRegion?,
        config: CompositionConfig = CompositionConfig.DEFAULT,
    ): CompositionAdvice? {
        if (saliency == null || !saliency.reliable || saliency.confidence < config.saliencyMinConfidence) {
            return null
        }
        if (saliency.top < config.saliencyTopThreshold) {
            return CompositionAdvice("HEADROOM_TIGHT", "上方留白可能偏少，建议稍抬高取景", severity = 1)
        }
        return when {
            saliency.centerX < config.saliencySideThreshold ->
                CompositionAdvice("SUBJECT_LEFT", "主体可能偏左，建议调整取景靠近三分线", severity = 1)
            saliency.centerX > 1f - config.saliencySideThreshold ->
                CompositionAdvice("SUBJECT_RIGHT", "主体可能偏右，建议调整取景靠近三分线", severity = 1)
            else -> null
        }
    }
}
