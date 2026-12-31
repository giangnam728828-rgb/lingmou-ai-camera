package com.lingmou.aicamera.probe

import com.lingmou.aicamera.probe.AfFrameBoundaryTracker.Outcome
import com.lingmou.aicamera.probe.AfFrameBoundaryTracker.ResultOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfFrameBoundaryTrackerTest {
    @Test
    fun previewResultCannotDeclareCompletionBeforeTriggerFrameIsKnown() {
        val tracker = AfFrameBoundaryTracker()
        // No onCaptureStarted for the trigger request has been seen yet.
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 10L, "FOCUSED_LOCKED"))
        assertNull(tracker.terminalAfState())
        assertNull(tracker.triggerFrameBoundary())
        assertEquals(Outcome.TRIGGER_NOT_OBSERVED, tracker.classify("AUTO"))
        assertEquals(1, tracker.ignoredBeforeBoundaryEstablishedCount())
        // Preview observations are still recorded for diagnostics, but never as a verdict.
        assertEquals(listOf("FOCUSED_LOCKED"), tracker.observedStates())
        assertTrue(tracker.postTriggerStates().isEmpty())
    }

    @Test
    fun terminalStateBeforeTriggerFrameBoundaryIsRejected() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(100L))
        // Late-delivered preview result produced before the trigger frame.
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 99L, "FOCUSED_LOCKED"))
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 0L, "NOT_FOCUSED_LOCKED"))
        assertNull(tracker.terminalAfState())
        assertEquals(Outcome.TIMEOUT, tracker.classify("AUTO"))
        assertEquals(2, tracker.ignoredBeforeBoundaryCount())
        assertEquals(listOf("FOCUSED_LOCKED", "NOT_FOCUSED_LOCKED"), tracker.observedStates())
        assertTrue(tracker.postTriggerStates().isEmpty())
    }

    @Test
    fun terminalStateOnTriggerFrameItselfIsAccepted() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(100L))
        assertTrue(tracker.onCaptureResult(ResultOrigin.TRIGGER, 100L, "FOCUSED_LOCKED"))
        assertEquals("FOCUSED_LOCKED", tracker.terminalAfState())
        assertEquals(100L, tracker.terminalFrameNumber())
        assertEquals(ResultOrigin.TRIGGER, tracker.terminalOrigin())
        assertEquals(Outcome.SUCCESS, tracker.classify("AUTO"))
        assertEquals(listOf("FOCUSED_LOCKED"), tracker.postTriggerStates())
    }

    @Test
    fun terminalStateAfterTriggerFrameIsAccepted() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(100L))
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 101L, "ACTIVE_SCAN"))
        assertTrue(tracker.onCaptureResult(ResultOrigin.PREVIEW, 102L, "FOCUSED_LOCKED"))
        assertEquals("FOCUSED_LOCKED", tracker.terminalAfState())
        assertEquals(102L, tracker.terminalFrameNumber())
        assertEquals(ResultOrigin.PREVIEW, tracker.terminalOrigin())
        assertEquals(Outcome.SUCCESS, tracker.classify("CONTINUOUS_PICTURE"))
        assertEquals(listOf("ACTIVE_SCAN", "FOCUSED_LOCKED"), tracker.postTriggerStates())
    }

    @Test
    fun notFocusedLockedAfterTriggerFrameIsFailure() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(50L))
        assertTrue(tracker.onCaptureResult(ResultOrigin.PREVIEW, 53L, "NOT_FOCUSED_LOCKED"))
        assertEquals("NOT_FOCUSED_LOCKED", tracker.terminalAfState())
        assertEquals(53L, tracker.terminalFrameNumber())
        assertEquals(Outcome.FAILED, tracker.classify("AUTO"))
        assertEquals(listOf("NOT_FOCUSED_LOCKED"), tracker.postTriggerStates())
    }

    @Test
    fun scanningStatesOnlyNeverYieldSuccess() {
        val continuous = AfFrameBoundaryTracker()
        assertTrue(continuous.onTriggerCaptureStarted(10L))
        assertFalse(continuous.onCaptureResult(ResultOrigin.PREVIEW, 11L, "ACTIVE_SCAN"))
        assertFalse(continuous.onCaptureResult(ResultOrigin.PREVIEW, 12L, "PASSIVE_SCAN"))
        assertFalse(continuous.onCaptureResult(ResultOrigin.PREVIEW, 13L, "PASSIVE_UNFOCUSED"))
        assertNull(continuous.terminalAfState())
        assertEquals(Outcome.CONTINUOUS_SCANNING, continuous.classify("CONTINUOUS_PICTURE"))
        assertEquals(Outcome.CONTINUOUS_SCANNING, continuous.classify("CONTINUOUS_VIDEO"))
        assertEquals(Outcome.TIMEOUT, continuous.classify("AUTO"))

        // Scanning states observed only before the trigger boundary must not produce continuous_scanning.
        val preTriggerScan = AfFrameBoundaryTracker()
        assertTrue(preTriggerScan.onTriggerCaptureStarted(100L))
        assertFalse(preTriggerScan.onCaptureResult(ResultOrigin.PREVIEW, 90L, "ACTIVE_SCAN"))
        assertEquals(Outcome.TIMEOUT, preTriggerScan.classify("CONTINUOUS_PICTURE"))

        // No boundary at all: not success and not continuous_scanning.
        val noBoundary = AfFrameBoundaryTracker()
        assertFalse(noBoundary.onCaptureResult(ResultOrigin.PREVIEW, 5L, "ACTIVE_SCAN"))
        assertEquals(Outcome.TRIGGER_NOT_OBSERVED, noBoundary.classify("CONTINUOUS_PICTURE"))
    }

    @Test
    fun missingOrOutOfOrderFrameNumbersAreNeverAttributedToTrigger() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(100L))
        // Missing frame number after boundary: cannot prove it belongs to the trigger.
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, null, "FOCUSED_LOCKED"))
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, -1L, "FOCUSED_LOCKED"))
        assertNull(tracker.terminalAfState())
        assertEquals(2, tracker.ignoredMissingFrameNumberCount())
        assertEquals(Outcome.TIMEOUT, tracker.classify("AUTO"))

        // Preview frame 100 arriving before the boundary is known is discarded permanently; a late
        // boundary announcement must not retroactively promote it to a post-trigger result.
        val lateBoundary = AfFrameBoundaryTracker()
        assertFalse(lateBoundary.onCaptureResult(ResultOrigin.PREVIEW, 100L, "FOCUSED_LOCKED"))
        assertTrue(lateBoundary.onTriggerCaptureStarted(100L))
        assertNull(lateBoundary.terminalAfState())
        assertEquals(Outcome.TIMEOUT, lateBoundary.classify("AUTO"))

        // Out-of-order: an old result arriving after the boundary is ignored even if it is a lock.
        val outOfOrder = AfFrameBoundaryTracker()
        assertTrue(outOfOrder.onTriggerCaptureStarted(200L))
        assertFalse(outOfOrder.onCaptureResult(ResultOrigin.PREVIEW, 199L, "FOCUSED_LOCKED"))
        assertTrue(outOfOrder.onCaptureResult(ResultOrigin.PREVIEW, 205L, "FOCUSED_LOCKED"))
        // Duplicate/late terminal results cannot overwrite the first accepted verdict.
        assertFalse(outOfOrder.onCaptureResult(ResultOrigin.PREVIEW, 206L, "NOT_FOCUSED_LOCKED"))
        assertEquals("FOCUSED_LOCKED", outOfOrder.terminalAfState())
        assertEquals(205L, outOfOrder.terminalFrameNumber())
        assertEquals(Outcome.SUCCESS, outOfOrder.classify("AUTO"))
    }

    @Test
    fun triggerCaptureResultCanEstablishBoundaryWhenStartCallbackIsMissing() {
        val tracker = AfFrameBoundaryTracker()
        assertFalse("non-terminal trigger result must not declare completion", tracker.onCaptureResult(ResultOrigin.TRIGGER, 300L, "ACTIVE_SCAN"))
        assertEquals(300L, tracker.triggerFrameBoundary())
        assertEquals("onCaptureCompleted(trigger)", tracker.boundarySource())
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 299L, "FOCUSED_LOCKED"))
        assertNull(tracker.terminalAfState())
        assertTrue(tracker.onCaptureResult(ResultOrigin.PREVIEW, 301L, "FOCUSED_LOCKED"))
        assertEquals(Outcome.SUCCESS, tracker.classify("AUTO"))
    }

    @Test
    fun triggerFrameMismatchAndRepeatedStartAreRecorded() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(100L))
        assertFalse("second START frame must not replace the first boundary", tracker.onTriggerCaptureStarted(130L))
        assertEquals(100L, tracker.triggerStartFrameNumber())
        assertFalse("invalid start frame is ignored", tracker.onTriggerCaptureStarted(-1L))
        assertFalse(tracker.onCaptureResult(ResultOrigin.TRIGGER, 101L, "ACTIVE_SCAN"))
        assertTrue(tracker.triggerResultFrameMismatch())
        assertEquals(100L, tracker.triggerFrameBoundary())
    }

    @Test
    fun noTriggerStartOrResultStaysUnverified() {
        val tracker = AfFrameBoundaryTracker()
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 1L, "ACTIVE_SCAN"))
        assertEquals(Outcome.TRIGGER_NOT_OBSERVED, tracker.classify("AUTO"))
        assertEquals("not_observed", tracker.boundarySource())
        assertNull(tracker.terminalAfState())
        assertNull(tracker.triggerFrameBoundary())
    }

    @Test
    fun failureCallbackBlocksLaterFocusedLockedPreviewResult() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(100L))
        assertTrue(tracker.onTriggerCaptureFailed())
        // Any later preview result, including a lock, must not override the failed trigger.
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 101L, "ACTIVE_SCAN"))
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 102L, "FOCUSED_LOCKED"))
        assertNull(tracker.terminalAfState())
        assertNull(tracker.terminalFrameNumber())
        assertEquals(2, tracker.ignoredAfterTriggerFailureCount())
        assertEquals(listOf("ACTIVE_SCAN", "FOCUSED_LOCKED"), tracker.postTriggerStates())
        assertEquals(Outcome.FAILED, tracker.classify("CONTINUOUS_PICTURE"))
        assertEquals(Outcome.FAILED, tracker.classify("AUTO"))
        assertTrue(tracker.isTriggerCaptureFailed())
        // Failure notification is idempotent.
        assertFalse(tracker.onTriggerCaptureFailed())
    }

    @Test
    fun failureCallbackBlocksContinuousScanningOutcome() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(200L))
        assertTrue(tracker.onTriggerCaptureFailed())
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 201L, "ACTIVE_SCAN"))
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 202L, "PASSIVE_SCAN"))
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 203L, "PASSIVE_UNFOCUSED"))
        assertNull(tracker.terminalAfState())
        assertEquals(Outcome.FAILED, tracker.classify("CONTINUOUS_PICTURE"))
        assertEquals(Outcome.FAILED, tracker.classify("CONTINUOUS_VIDEO"))
        assertEquals(Outcome.FAILED, tracker.classify("AUTO"))
        // Post-failure states are still recorded for diagnostics but never decide the outcome.
        assertEquals(listOf("ACTIVE_SCAN", "PASSIVE_SCAN", "PASSIVE_UNFOCUSED"), tracker.postTriggerStates())
    }

    @Test
    fun failureCallbackAfterAcceptedTerminalIsAuthoritative() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(300L))
        assertTrue(tracker.onCaptureResult(ResultOrigin.PREVIEW, 301L, "FOCUSED_LOCKED"))
        assertEquals(Outcome.SUCCESS, tracker.classify("AUTO"))
        assertTrue(tracker.onTriggerCaptureFailed())
        assertEquals(Outcome.FAILED, tracker.classify("AUTO"))
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 302L, "FOCUSED_LOCKED"))
    }

    @Test
    fun failureBeforeBoundaryStillYieldsFailureInsteadOfNotObservedOrScanning() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureFailed())
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 1L, "ACTIVE_SCAN"))
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 2L, "FOCUSED_LOCKED"))
        assertNull(tracker.triggerFrameBoundary())
        assertNull(tracker.terminalAfState())
        assertEquals(Outcome.FAILED, tracker.classify("CONTINUOUS_PICTURE"))
    }

    @Test
    fun normalTriggerSuccessPathStillYieldsSuccess() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(400L))
        assertFalse(tracker.isTriggerCaptureFailed())
        assertFalse(tracker.onCaptureResult(ResultOrigin.PREVIEW, 401L, "ACTIVE_SCAN"))
        assertTrue(tracker.onCaptureResult(ResultOrigin.PREVIEW, 402L, "FOCUSED_LOCKED"))
        assertFalse(tracker.isTriggerCaptureFailed())
        assertEquals(0, tracker.ignoredAfterTriggerFailureCount())
        assertEquals("FOCUSED_LOCKED", tracker.terminalAfState())
        assertEquals(402L, tracker.terminalFrameNumber())
        assertEquals(Outcome.SUCCESS, tracker.classify("CONTINUOUS_PICTURE"))
        assertEquals(Outcome.SUCCESS, tracker.classify("AUTO"))
    }
}
