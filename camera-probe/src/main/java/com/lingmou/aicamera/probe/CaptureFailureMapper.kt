package com.lingmou.aicamera.probe

/**
 * Pure-Kotlin diagnostics for an Android Camera2 CaptureFailure of the one-shot AF trigger
 * request. Kept separate from Camera2 runtime types so the mapping and formatting can be unit
 * tested on the JVM without a device.
 *
 * The failure frame number is diagnostic only: it is never used as a focus result and can never
 * turn a failed trigger into SUCCESS.
 */
data class CaptureFailureInfo(
    val reason: String,
    val reasonCode: Int,
    val frameNumber: Long,
    val sequenceId: Int,
    val imageCaptured: Boolean,
) {
    fun toNoteText(): String =
        "reason=$reason; reasonCode=$reasonCode; frameNumber=$frameNumber; " +
            "sequenceId=$sequenceId; imageCaptured=$imageCaptured"

    fun toErrorMessageText(): String =
        "captureFailureReason=$reason; captureFailureReasonCode=$reasonCode; " +
            "captureFailureFrameNumber=$frameNumber; captureFailureSequenceId=$sequenceId; " +
            "captureFailureImageCaptured=$imageCaptured"
}

object CaptureFailureMapper {
    // Values match android.hardware.camera2.CaptureFailure public constants.
    const val REASON_ERROR = 0
    const val REASON_FLUSHED = 1

    /** Maps the raw reason code; unknown codes keep the raw value and are explicitly marked UNKNOWN. */
    fun reasonName(reasonCode: Int): String = when (reasonCode) {
        REASON_ERROR -> "REASON_ERROR"
        REASON_FLUSHED -> "REASON_FLUSHED"
        else -> "UNKNOWN($reasonCode)"
    }

    fun fromRaw(
        reasonCode: Int,
        frameNumber: Long,
        sequenceId: Int,
        imageCaptured: Boolean,
    ): CaptureFailureInfo = CaptureFailureInfo(
        reason = reasonName(reasonCode),
        reasonCode = reasonCode,
        frameNumber = frameNumber,
        sequenceId = sequenceId,
        imageCaptured = imageCaptured,
    )
}
