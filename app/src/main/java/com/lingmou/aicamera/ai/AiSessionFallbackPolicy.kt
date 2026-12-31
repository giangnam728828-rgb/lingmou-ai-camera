package com.lingmou.aicamera.ai

/** Output plan for one Camera2 capture session with optional AI analysis YUV surface. */
data class SessionOutputPlan(
    val includeAnalysis: Boolean,
    val aiAvailable: Boolean,
    val fallbackReason: String? = null,
)

/**
 * P0 fallback policy: if adding the AI YUV output fails (session configure or reader creation or
 * model initialization), the next plan drops the AI output and retries preview+JPEG only. It never
 * escalates an AI output problem into a whole-camera startup failure.
 */
object AiSessionFallbackPolicy {
    const val REASON_SESSION_CONFIGURE_FAILED = "ai_session_configure_failed"
    const val REASON_ANALYSIS_OUTPUT_FAILED = "ai_analysis_output_unavailable"
    const val REASON_MODEL_UNAVAILABLE = "ai_model_unavailable"
    const val REASON_UNSUPPORTED = "ai_analysis_not_supported"

    fun initial(aiEnabled: Boolean, analysisSupported: Boolean): SessionOutputPlan = when {
        !aiEnabled -> SessionOutputPlan(includeAnalysis = false, aiAvailable = true)
        !analysisSupported -> SessionOutputPlan(
            includeAnalysis = false,
            aiAvailable = false,
            fallbackReason = REASON_UNSUPPORTED,
        )
        else -> SessionOutputPlan(includeAnalysis = true, aiAvailable = true)
    }

    fun onSessionConfigureFailed(plan: SessionOutputPlan): SessionOutputPlan = plan.copy(
        includeAnalysis = false,
        aiAvailable = false,
        fallbackReason = plan.fallbackReason ?: REASON_SESSION_CONFIGURE_FAILED,
    )

    fun onAnalysisOutputFailed(plan: SessionOutputPlan): SessionOutputPlan = plan.copy(
        includeAnalysis = false,
        aiAvailable = false,
        fallbackReason = plan.fallbackReason ?: REASON_ANALYSIS_OUTPUT_FAILED,
    )

    fun onModelUnavailable(plan: SessionOutputPlan): SessionOutputPlan = plan.copy(
        includeAnalysis = false,
        aiAvailable = false,
        fallbackReason = REASON_MODEL_UNAVAILABLE,
    )

    fun onUserEnable(analysisSupported: Boolean): SessionOutputPlan = initial(true, analysisSupported)

    fun onUserDisable(plan: SessionOutputPlan): SessionOutputPlan = plan.copy(includeAnalysis = false)
}
