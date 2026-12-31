package com.lingmou.aicamera.ai

/**
 * AI failure taxonomy:
 *  - [AiModelInitException]      : initialization failure -> AI unavailable, fallback preview+JPEG.
 *  - [AiFrameInputException]     : this frame cannot be used -> drop the frame only.
 *  - [AiFrameInferenceException] : one model inference failed for this frame -> keep model/session,
 *                                  degrade only after a configured repeated-failure threshold.
 *  - [AiTaskCanceledException]   : underlying ML Kit task was canceled -> treated as frame failure.
 */
open class AiModelUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

class AiModelInitException(message: String, cause: Throwable? = null) :
    AiModelUnavailableException(message, cause)

class AiFrameInputException(message: String, cause: Throwable? = null) : Exception(message, cause)

class AiFrameInferenceException(
    val stage: String,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

class AiTaskCanceledException(message: String = "AI task canceled") : Exception(message)

data class AiFailurePolicyConfig(
    val frameInferenceFailureThreshold: Int = 3,
    val frameInputFailureThreshold: Int = 3,
    val watchdogExpiredThreshold: Int = 3,
) {
    companion object {
        val DEFAULT = AiFailurePolicyConfig()
    }
}

/**
 * Pure, deterministic decision maker for when an AI failure is allowed to degrade the whole AI
 * subsystem. One bad frame never permanently disables AI; initialization failure or a confirmed
 * repeated failure/watchdog pattern does. Success resets consecutive counters.
 */
class AiFailurePolicy(
    private val config: AiFailurePolicyConfig = AiFailurePolicyConfig.DEFAULT,
) {
    private var consecutiveInferenceFailures = 0
    private var consecutiveInputFailures = 0
    private var consecutiveWatchdogExpirations = 0

    @Synchronized
    fun onSuccess() {
        consecutiveInferenceFailures = 0
        consecutiveInputFailures = 0
        consecutiveWatchdogExpirations = 0
    }

    /** Initialization failure always degrades AI immediately. */
    @Synchronized
    fun onModelInitFailed(): Boolean = true

    @Synchronized
    fun onFrameInputFailed(): Boolean {
        consecutiveInputFailures++
        return consecutiveInputFailures >= config.frameInputFailureThreshold.coerceAtLeast(1)
    }

    @Synchronized
    fun onFrameInferenceFailed(): Boolean {
        consecutiveInferenceFailures++
        return consecutiveInferenceFailures >= config.frameInferenceFailureThreshold.coerceAtLeast(1)
    }

    @Synchronized
    fun onWatchdogExpired(): Boolean {
        consecutiveWatchdogExpirations++
        return consecutiveWatchdogExpirations >= config.watchdogExpiredThreshold.coerceAtLeast(1)
    }

    @Synchronized
    fun consecutiveInferenceFailureCount(): Int = consecutiveInferenceFailures

    @Synchronized
    fun consecutiveInputFailureCount(): Int = consecutiveInputFailures

    @Synchronized
    fun consecutiveWatchdogExpirationCount(): Int = consecutiveWatchdogExpirations

    @Synchronized
    fun reset() {
        consecutiveInferenceFailures = 0
        consecutiveInputFailures = 0
        consecutiveWatchdogExpirations = 0
    }
}
