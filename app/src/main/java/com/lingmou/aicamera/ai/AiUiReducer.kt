package com.lingmou.aicamera.ai

/** Pure state transitions for the AI overlay; unit-testable without Android or ML Kit. */
object AiUiReducer {
    const val UNAVAILABLE_TEXT = "AI 分析暂不可用，传统相机继续可用"
    const val DEGRADED_TEXT = "AI 分析已降级（推理超时），传统相机继续可用"

    fun initial(enabled: Boolean = true): AiViewState = if (enabled) {
        AiViewState(
            enabled = true,
            available = true,
            status = AiStatus.STARTING,
            sceneText = "正在识别",
        )
    } else {
        AiViewState(
            enabled = false,
            available = true,
            status = AiStatus.OFF,
            sceneText = "AI 辅助已关闭",
        )
    }

    fun onToggle(state: AiViewState, enabled: Boolean, analysisSupported: Boolean = true): AiViewState {
        if (!enabled) {
            return AiViewState(
                enabled = false,
                available = state.available,
                status = AiStatus.OFF,
                sceneText = "AI 辅助已关闭",
                unavailableMessage = state.unavailableMessage,
            )
        }
        if (!analysisSupported) {
            return AiViewState(
                enabled = true,
                available = false,
                status = AiStatus.UNAVAILABLE,
                sceneText = "AI 分析暂不可用",
                unavailableMessage = UNAVAILABLE_TEXT,
            )
        }
        return AiViewState(
            enabled = true,
            available = true,
            status = AiStatus.STARTING,
            sceneText = "正在识别",
        )
    }

    fun onSessionFallback(state: AiViewState): AiViewState = state.copy(
        available = false,
        status = AiStatus.UNAVAILABLE,
        sceneText = "AI 分析暂不可用",
        primaryAdvice = null,
        compositionAdvice = null,
        lightAdvice = null,
        horizonAdvice = null,
        horizonTiltDegrees = null,
        faces = emptyList(),
        unavailableMessage = UNAVAILABLE_TEXT,
    )

    /**
     * Explicit timeout-degraded state: AI analysis is stopped and clearly marked degraded, while
     * the traditional preview/JPEG path stays available. Not to be confused with a recoverable
     * "starting" state; the engine only leaves this state after a safe recovery.
     */
    fun onWatchdogTimeoutDegraded(state: AiViewState): AiViewState = state.copy(
        available = false,
        status = AiStatus.DEGRADED,
        sceneText = "AI 分析已降级",
        primaryAdvice = null,
        compositionAdvice = null,
        lightAdvice = null,
        horizonAdvice = null,
        horizonTiltDegrees = null,
        faces = emptyList(),
        unavailableMessage = DEGRADED_TEXT,
    )

    fun onCameraRestart(state: AiViewState): AiViewState {
        if (!state.enabled || !state.available) return state
        return state.copy(
            status = AiStatus.STARTING,
            sceneText = "正在识别",
            primaryAdvice = null,
            compositionAdvice = null,
            lightAdvice = null,
            horizonAdvice = null,
            horizonTiltDegrees = null,
            faces = emptyList(),
        )
    }

    fun onAnalysis(state: AiViewState, analysis: FrameAnalysis): AiViewState {
        if (!state.enabled || !state.available) return state
        val scene = analysis.scene
        val composition = analysis.composition?.message
        val light = analysis.light.primary?.message
        val lightCode = analysis.light.primary?.code
        val horizon = analysis.horizonAdvice?.message
        val primary = composition
            ?: light?.takeIf { lightCode != LightAdviceCode.GOOD }
            ?: horizon
            ?: light
        return state.copy(
            status = if (scene.status == SceneStatus.STABLE) AiStatus.ACTIVE else AiStatus.ANALYZING,
            sceneText = scene.displayText,
            primaryAdvice = primary,
            compositionAdvice = composition,
            lightAdvice = light,
            horizonAdvice = horizon,
            horizonTiltDegrees = analysis.horizonAdvice?.tiltDegrees,
            faces = analysis.faces,
            unavailableMessage = null,
        )
    }
}
