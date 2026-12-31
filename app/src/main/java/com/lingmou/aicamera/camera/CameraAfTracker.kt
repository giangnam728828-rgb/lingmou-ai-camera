package com.lingmou.aicamera.camera

enum class AfVerdict {
    SUCCESS,
    FAILED,
    CONTINUOUS_SCANNING,
    TIMEOUT,
    TRIGGER_NOT_OBSERVED,
}

data class AfFailureInfo(
    val reason: String,
    val reasonCode: Int,
    val frameNumber: Long,
    val sequenceId: Int,
    val imageCaptured: Boolean,
)

object AfFailureMapper {
    fun reasonName(code: Int): String = when (code) {
        0 -> "REASON_ERROR"
        1 -> "REASON_FLUSHED"
        else -> "UNKNOWN($code)"
    }

    fun fromRaw(reasonCode: Int, frameNumber: Long, sequenceId: Int, imageCaptured: Boolean): AfFailureInfo =
        AfFailureInfo(
            reason = reasonName(reasonCode),
            reasonCode = reasonCode,
            frameNumber = frameNumber,
            sequenceId = sequenceId,
            imageCaptured = imageCaptured,
        )
}

/**
 * Frame-accurate AF trigger tracker for P3 touch focus:
 * - The trigger request has its own callback; its onCaptureStarted frameNumber is the boundary.
 * - Only CaptureResult frames with frameNumber >= boundary may decide the result.
 * - A trigger CaptureFailure is authoritative and can never be overridden by later preview frames.
 */
class CameraAfTracker {
    enum class Origin { PREVIEW, TRIGGER }

    private val lock = Any()
    private var triggerStartFrame: Long? = null
    private var triggerResultFrame: Long? = null
    private val observed = mutableListOf<String>()
    private val postTrigger = mutableListOf<String>()
    private var terminalState: String? = null
    private var terminalFrame: Long? = null
    private var failed = false
    private var failureInfo: AfFailureInfo? = null
    private var ignoredBeforeBoundary = 0
    private var ignoredMissingFrame = 0
    private var ignoredAfterFailure = 0

    fun onTriggerStarted(frameNumber: Long?): Boolean = synchronized(lock) {
        if (frameNumber == null || frameNumber < 0L) return@synchronized false
        if (triggerStartFrame == null) {
            triggerStartFrame = frameNumber
            true
        } else {
            false
        }
    }

    fun onCaptureFailed(info: AfFailureInfo?): Boolean = synchronized(lock) {
        failureInfo = info ?: failureInfo
        if (failed) return@synchronized false
        failed = true
        true
    }

    fun onResult(origin: Origin, frameNumber: Long?, afState: String?): Boolean = synchronized(lock) {
        val validFrame = frameNumber != null && frameNumber >= 0L
        if (origin == Origin.TRIGGER && validFrame && triggerResultFrame == null) {
            triggerResultFrame = frameNumber
        }
        if (afState != null && (observed.isEmpty() || observed.last() != afState)) {
            observed.add(afState)
        }
        if (afState == null) return@synchronized false
        val boundary = triggerStartFrame ?: triggerResultFrame
        if (boundary == null) return@synchronized false
        if (!validFrame) {
            ignoredMissingFrame++
            return@synchronized false
        }
        if (frameNumber!! < boundary) {
            ignoredBeforeBoundary++
            return@synchronized false
        }
        if (postTrigger.isEmpty() || postTrigger.last() != afState) postTrigger.add(afState)
        if (failed) {
            ignoredAfterFailure++
            return@synchronized false
        }
        if (terminalState == null && (afState == "FOCUSED_LOCKED" || afState == "NOT_FOCUSED_LOCKED")) {
            terminalState = afState
            terminalFrame = frameNumber
            return@synchronized true
        }
        false
    }

    fun verdict(selectedAfMode: String): AfVerdict = synchronized(lock) {
        if (failed) return AfVerdict.FAILED
        when (terminalState) {
            "FOCUSED_LOCKED" -> AfVerdict.SUCCESS
            "NOT_FOCUSED_LOCKED" -> AfVerdict.FAILED
            else -> {
                if (triggerStartFrame == null && triggerResultFrame == null) {
                    AfVerdict.TRIGGER_NOT_OBSERVED
                } else {
                    val continuous = selectedAfMode == "CONTINUOUS_PICTURE" || selectedAfMode == "CONTINUOUS_VIDEO"
                    if (continuous && postTrigger.any { it in SCANNING_STATES }) AfVerdict.CONTINUOUS_SCANNING
                    else AfVerdict.TIMEOUT
                }
            }
        }
    }

    fun boundaryFrame(): Long? = synchronized(lock) { triggerStartFrame ?: triggerResultFrame }
    fun terminalState(): String? = synchronized(lock) { terminalState }
    fun terminalFrame(): Long? = synchronized(lock) { terminalFrame }
    fun isFailed(): Boolean = synchronized(lock) { failed }
    fun failure(): AfFailureInfo? = synchronized(lock) { failureInfo }
    fun observedStates(): List<String> = synchronized(lock) { observed.toList() }
    fun postTriggerStates(): List<String> = synchronized(lock) { postTrigger.toList() }
    fun ignoredBeforeBoundary(): Int = synchronized(lock) { ignoredBeforeBoundary }
    fun ignoredMissingFrame(): Int = synchronized(lock) { ignoredMissingFrame }
    fun ignoredAfterFailure(): Int = synchronized(lock) { ignoredAfterFailure }

    companion object {
        val SCANNING_STATES = setOf("ACTIVE_SCAN", "PASSIVE_SCAN", "PASSIVE_FOCUSED", "PASSIVE_UNFOCUSED")
    }
}
