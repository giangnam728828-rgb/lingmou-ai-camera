package com.lingmou.aicamera.probe

/**
 * Pure-Kotlin AF frame boundary tracker for the one-shot CONTROL_AF_TRIGGER=START probe.
 *
 * The trigger request is identified by its own CaptureCallback and its real frame number is read
 * from onCaptureStarted(). That frame number is the AF trigger frame boundary. CaptureResult frames
 * are only allowed to influence the final AF verdict when they carry a known frameNumber that is
 * greater than or equal to the boundary (the trigger frame itself is included).
 *
 * Consequences, all intentional:
 * - Preview results received before the boundary is established can never declare completion.
 * - Preview results whose frameNumber is below the boundary are recorded but ignored for the
 *   verdict (late-delivered pre-trigger results).
 * - Results with a missing/invalid frameNumber are recorded but never attributed to the trigger.
 * - Out-of-order results can never be re-attributed: a result is decided once, at delivery time.
 * - Continuous AF can at best yield CONTINUOUS_SCANNING, never SUCCESS, unless a frame at or
 *   after the boundary actually reports FOCUSED_LOCKED.
 */
class AfFrameBoundaryTracker {
    enum class ResultOrigin { PREVIEW, TRIGGER }

    enum class Outcome { SUCCESS, FAILED, CONTINUOUS_SCANNING, TIMEOUT, TRIGGER_NOT_OBSERVED }

    private val lock = Any()
    private var triggerStartFrame: Long? = null
    private var triggerResultFrame: Long? = null
    private val allObservedStates = mutableListOf<String>()
    private val postTriggerStates = mutableListOf<String>()
    private var terminalState: String? = null
    private var terminalFrame: Long? = null
    private var terminalOrigin: ResultOrigin? = null
    private var ignoredBeforeBoundary = 0
    private var ignoredMissingFrameNumber = 0
    private var ignoredBeforeBoundaryEstablished = 0
    private var triggerResultFrameMismatch = false
    private var triggerFailed = false
    private var ignoredAfterTriggerFailure = 0

    /**
     * Records the frameNumber reported by onCaptureStarted() for the single trigger request.
     * Returns true when this call established the boundary. A repeated start for the same one-shot
     * trigger is ignored so the first real boundary stays authoritative.
     */
    fun onTriggerCaptureStarted(frameNumber: Long?): Boolean = synchronized(lock) {
        if (frameNumber == null || frameNumber < 0L) return@synchronized false
        if (triggerStartFrame == null) {
            triggerStartFrame = frameNumber
            true
        } else {
            false
        }
    }

    /**
     * Records a CaptureFailure for the single trigger request. Failure is authoritative: once it
     * is recorded, no later CaptureResult (FOCUSED_LOCKED or scanning states) may override it, and
     * the final verdict is FAILED rather than SUCCESS or CONTINUOUS_SCANNING.
     * Returns true only for the first failure notification.
     */
    fun onTriggerCaptureFailed(): Boolean = synchronized(lock) {
        if (triggerFailed) return@synchronized false
        triggerFailed = true
        true
    }

    /**
     * Feeds one CaptureResult delivered by the preview or trigger callback.
     * Returns true only when this result establishes a terminal AF verdict that is attributable to
     * a frame at or after the trigger boundary.
     */
    fun onCaptureResult(origin: ResultOrigin, frameNumber: Long?, afState: String?): Boolean = synchronized(lock) {
        val validFrame = frameNumber != null && frameNumber >= 0L
        if (origin == ResultOrigin.TRIGGER && validFrame) {
            // The trigger request's own completed frame is also valid boundary evidence when
            // onCaptureStarted was not delivered; it already belongs to the trigger request.
            if (triggerResultFrame == null) {
                triggerResultFrame = frameNumber
                val startFrame = triggerStartFrame
                if (startFrame != null && startFrame != frameNumber) {
                    triggerResultFrameMismatch = true
                }
            }
        }
        if (afState != null) {
            if (allObservedStates.isEmpty() || allObservedStates.last() != afState) {
                allObservedStates.add(afState)
            }
        }
        if (afState == null) return@synchronized false

        val boundary = triggerStartFrame ?: triggerResultFrame
        if (boundary == null) {
            // Boundary not known yet: this result cannot be attributed to the trigger.
            ignoredBeforeBoundaryEstablished++
            return@synchronized false
        }
        if (!validFrame) {
            ignoredMissingFrameNumber++
            return@synchronized false
        }
        if (frameNumber!! < boundary) {
            ignoredBeforeBoundary++
            return@synchronized false
        }
        if (postTriggerStates.isEmpty() || postTriggerStates.last() != afState) {
            postTriggerStates.add(afState)
        }
        if (triggerFailed) {
            // A failed trigger capture cannot be rehabilitated by later preview frames.
            ignoredAfterTriggerFailure++
            return@synchronized false
        }
        if (terminalState == null && (afState == "FOCUSED_LOCKED" || afState == "NOT_FOCUSED_LOCKED")) {
            terminalState = afState
            terminalFrame = frameNumber
            terminalOrigin = origin
            return@synchronized true
        }
        false
    }

    /** Final verdict for the selected AF mode. */
    fun classify(chosenAfMode: String): Outcome = synchronized(lock) {
        if (triggerFailed) return Outcome.FAILED
        when (terminalState) {
            "FOCUSED_LOCKED" -> Outcome.SUCCESS
            "NOT_FOCUSED_LOCKED" -> Outcome.FAILED
            else -> {
                if (triggerFrameBoundaryLocked() == null) {
                    Outcome.TRIGGER_NOT_OBSERVED
                } else {
                    val continuous = chosenAfMode == "CONTINUOUS_PICTURE" || chosenAfMode == "CONTINUOUS_VIDEO"
                    if (continuous && postTriggerStates.any { it in SCANNING_STATES }) {
                        Outcome.CONTINUOUS_SCANNING
                    } else {
                        Outcome.TIMEOUT
                    }
                }
            }
        }
    }

    private fun triggerFrameBoundaryLocked(): Long? = triggerStartFrame ?: triggerResultFrame

    fun triggerFrameBoundary(): Long? = synchronized(lock) { triggerFrameBoundaryLocked() }

    fun triggerStartFrameNumber(): Long? = synchronized(lock) { triggerStartFrame }

    fun triggerResultFrameNumber(): Long? = synchronized(lock) { triggerResultFrame }

    fun boundarySource(): String = synchronized(lock) {
        when {
            triggerStartFrame != null -> "onCaptureStarted(trigger)"
            triggerResultFrame != null -> "onCaptureCompleted(trigger)"
            else -> "not_observed"
        }
    }

    fun terminalAfState(): String? = synchronized(lock) { terminalState }

    fun terminalFrameNumber(): Long? = synchronized(lock) { terminalFrame }

    fun terminalOrigin(): ResultOrigin? = synchronized(lock) { terminalOrigin }

    fun observedStates(): List<String> = synchronized(lock) { allObservedStates.toList() }

    fun postTriggerStates(): List<String> = synchronized(lock) { postTriggerStates.toList() }

    fun ignoredBeforeBoundaryCount(): Int = synchronized(lock) { ignoredBeforeBoundary }

    fun ignoredMissingFrameNumberCount(): Int = synchronized(lock) { ignoredMissingFrameNumber }

    fun ignoredBeforeBoundaryEstablishedCount(): Int = synchronized(lock) { ignoredBeforeBoundaryEstablished }

    fun triggerResultFrameMismatch(): Boolean = synchronized(lock) { triggerResultFrameMismatch }

    fun isTriggerCaptureFailed(): Boolean = synchronized(lock) { triggerFailed }

    fun ignoredAfterTriggerFailureCount(): Int = synchronized(lock) { ignoredAfterTriggerFailure }

    companion object {
        val SCANNING_STATES = setOf("ACTIVE_SCAN", "PASSIVE_SCAN", "PASSIVE_FOCUSED", "PASSIVE_UNFOCUSED")
    }
}
