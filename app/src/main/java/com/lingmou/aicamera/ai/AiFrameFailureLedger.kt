package com.lingmou.aicamera.ai

enum class AiFrameFailureKind {
    MODEL_INIT,
    FRAME_INPUT,
    FRAME_INFERENCE,
    TASK_CANCELED,
    UNKNOWN,
}

/**
 * Applies AI failure accounting only to results that are both current and not watchdog-expired.
 * A watchdog expiration is counted once by [onWatchdogExpired]; its eventual underlying completion
 * (success/failure/cancel) releases resources but never resets or double-counts failure stats.
 */
class AiFrameFailureLedger(
    private val policy: AiFailurePolicy,
    private val currentGeneration: () -> Long,
) {
    fun onWatchdogExpired(frameGeneration: Long): Boolean {
        if (currentGeneration() != frameGeneration) return false
        return policy.onWatchdogExpired()
    }

    fun onFrameSuccess(frameGeneration: Long, expired: Boolean) {
        if (expired || currentGeneration() != frameGeneration) return
        policy.onSuccess()
    }

    fun onFrameFailure(
        frameGeneration: Long,
        expired: Boolean,
        kind: AiFrameFailureKind,
    ): Boolean {
        if (expired || currentGeneration() != frameGeneration) return false
        return when (kind) {
            AiFrameFailureKind.MODEL_INIT -> policy.onModelInitFailed()
            AiFrameFailureKind.FRAME_INPUT -> policy.onFrameInputFailed()
            AiFrameFailureKind.FRAME_INFERENCE,
            AiFrameFailureKind.TASK_CANCELED,
            AiFrameFailureKind.UNKNOWN,
            -> policy.onFrameInferenceFailed()
        }
    }
}
