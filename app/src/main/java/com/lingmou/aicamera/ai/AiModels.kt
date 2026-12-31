package com.lingmou.aicamera.ai

/** User-facing scene categories. Raw ML Kit labels are never shown directly. */
enum class SceneCategory(val displayName: String) {
    PORTRAIT("人像"),
    LANDSCAPE("风景"),
    FOOD("食物"),
    PET("宠物"),
    BUILDING_CITY("建筑 / 城市"),
    PLANT("植物"),
    INDOOR("室内"),
    SKY_COAST_MOUNTAIN("天空 / 海岸 / 山景"),
    NIGHT_LOW_LIGHT("夜景 / 低光"),
    OTHER("其他 / 未知"),
}

data class RawLabel(val text: String, val confidence: Float)

data class SceneScore(
    val category: SceneCategory,
    val score: Float,
    val matchedLabels: List<String>,
)

enum class SceneStatus { INITIALIZING, STABLE, UNCERTAIN }

data class SceneState(
    val category: SceneCategory?,
    val confidence: Float,
    val status: SceneStatus,
) {
    val displayText: String
        get() = when {
            category != null && status == SceneStatus.STABLE -> category.displayName
            status == SceneStatus.UNCERTAIN -> "未识别"
            else -> "正在识别"
        }
}

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val area: Float get() = (width * height).coerceAtLeast(0f)
    val isValid: Boolean
        get() = left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
            right > left && bottom > top

    fun clamped(): NormalizedRect = NormalizedRect(
        left = left.coerceIn(0f, 1f),
        top = top.coerceIn(0f, 1f),
        right = right.coerceIn(0f, 1f),
        bottom = bottom.coerceIn(0f, 1f),
    )
}

data class LightConfig(
    val darkLumaThreshold: Int = 40,
    val highlightLumaThreshold: Int = 230,
    val darkMeanThreshold: Float = 55f,
    val darkFractionThreshold: Float = 0.45f,
    val shadowFractionThreshold: Float = 0.32f,
    val highlightFractionThreshold: Float = 0.20f,
    val backlightFaceDelta: Float = 25f,
    val backlightBackgroundMin: Float = 165f,
    val unevenDelta: Float = 55f,
    val goodMeanMin: Float = 70f,
    val goodMeanMax: Float = 190f,
    val minGoodContrast: Float = 22f,
) {
    companion object {
        val DEFAULT = LightConfig()
    }
}

data class LightMetrics(
    val mean: Float,
    val median: Float,
    val contrast: Float,
    val stdDev: Float,
    val darkFraction: Float,
    val highlightFraction: Float,
    val topMean: Float,
    val bottomMean: Float,
    val leftMean: Float,
    val rightMean: Float,
    val centerMean: Float,
    val edgeMean: Float,
    val faceMean: Float?,
    val backgroundMean: Float?,
)

enum class LightAdviceCode(val priority: Int) {
    BACKLIGHT(0),
    LOW_LIGHT(1),
    OVEREXPOSED(2),
    SHADOW_DETAIL(3),
    UNEVEN_LIGHT(4),
    GOOD(5),
}

data class LightAdvice(val code: LightAdviceCode, val message: String, val severity: Int)

data class LightAnalysis(
    val metrics: LightMetrics,
    val advices: List<LightAdvice>,
) {
    val primary: LightAdvice? get() = advices.firstOrNull()
}

data class SaliencyRegion(
    val centerX: Float,
    val centerY: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float,
    val reliable: Boolean,
) {
    val rect: NormalizedRect get() = NormalizedRect(left, top, right, bottom)
}

data class CompositionAdvice(
    val code: String,
    val message: String,
    val severity: Int = 1,
)

data class HorizonEstimate(
    val tiltDegrees: Float,
    val confidence: Float,
    val valid: Boolean,
    val edgeWeight: Float = 0f,
)

data class HorizonAdvice(
    val tiltDegrees: Float,
    val confidence: Float,
    val message: String,
)

enum class AiStatus { OFF, STARTING, ANALYZING, ACTIVE, UNAVAILABLE, DEGRADED }

data class AiViewState(
    val enabled: Boolean = true,
    val available: Boolean = true,
    val status: AiStatus = AiStatus.STARTING,
    val sceneText: String = "正在识别",
    val primaryAdvice: String? = null,
    val compositionAdvice: String? = null,
    val lightAdvice: String? = null,
    val horizonAdvice: String? = null,
    val horizonTiltDegrees: Float? = null,
    val faces: List<NormalizedRect> = emptyList(),
    val unavailableMessage: String? = null,
)

data class FrameAnalysis(
    val scene: SceneState,
    val light: LightAnalysis,
    val composition: CompositionAdvice?,
    val saliency: SaliencyRegion?,
    val horizon: HorizonEstimate,
    val horizonAdvice: HorizonAdvice?,
    val faces: List<NormalizedRect>,
)
