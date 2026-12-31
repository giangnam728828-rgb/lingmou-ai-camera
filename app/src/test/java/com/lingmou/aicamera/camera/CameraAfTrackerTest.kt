package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraAfTrackerTest {
    @Test
    fun previewResultBeforeTriggerBoundaryCannotDeclareCompletion() {
        val tracker = CameraAfTracker()
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 10L, "FOCUSED_LOCKED"))
        assertNull(tracker.terminalState())
        assertEquals(AfVerdict.TRIGGER_NOT_OBSERVED, tracker.verdict("AUTO"))
    }

    @Test
    fun resultsBeforeTriggerFrameAreRejectedEvenIfLate() {
        val tracker = CameraAfTracker()
        assertTrue(tracker.onResult(CameraAfTracker.Origin.TRIGGER, 100L, "ACTIVE_SCAN") == false)
        // Trigger request established boundary 100 via its own result.
        assertEquals(100L, tracker.boundaryFrame())
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 99L, "FOCUSED_LOCKED"))
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 100L, "ACTIVE_SCAN"))
        assertNull(tracker.terminalState())
        assertTrue(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 101L, "FOCUSED_LOCKED"))
        assertEquals(AfVerdict.SUCCESS, tracker.verdict("CONTINUOUS_PICTURE"))
    }

    @Test
    fun triggerStartedFrameNumberIsAuthoritativeBoundary() {
        val tracker = CameraAfTracker()
        assertTrue(tracker.onTriggerStarted(16L))
        assertFalse(tracker.onTriggerStarted(30L))
        assertEquals(16L, tracker.boundaryFrame())
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 15L, "FOCUSED_LOCKED"))
        assertTrue(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 16L, "FOCUSED_LOCKED"))
        assertEquals("FOCUSED_LOCKED", tracker.terminalState())
        assertEquals(16L, tracker.terminalFrame())
        assertEquals(AfVerdict.SUCCESS, tracker.verdict("AUTO"))
    }

    @Test
    fun notFocusedLockedAfterTriggerIsFailure() {
        val tracker = CameraAfTracker()
        tracker.onTriggerStarted(50L)
        assertTrue(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 53L, "NOT_FOCUSED_LOCKED"))
        assertEquals(AfVerdict.FAILED, tracker.verdict("AUTO"))
        assertEquals(53L, tracker.terminalFrame())
    }

    @Test
    fun scanningOnlyYieldsContinuousScanningOrTimeoutNeverSuccess() {
        val tracker = CameraAfTracker()
        tracker.onTriggerStarted(10L)
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 11L, "ACTIVE_SCAN"))
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 12L, "PASSIVE_SCAN"))
        assertNull(tracker.terminalState())
        assertEquals(AfVerdict.CONTINUOUS_SCANNING, tracker.verdict("CONTINUOUS_PICTURE"))
        assertEquals(AfVerdict.CONTINUOUS_SCANNING, tracker.verdict("CONTINUOUS_VIDEO"))
        assertEquals(AfVerdict.TIMEOUT, tracker.verdict("AUTO"))
    }

    @Test
    fun captureFailureIsAuthoritativeOverLaterFocusedLockedAndScanning() {
        val tracker = CameraAfTracker()
        tracker.onTriggerStarted(100L)
        val info = AfFailureMapper.fromRaw(1, 101L, 7, false)
        assertTrue(tracker.onCaptureFailed(info))
        assertFalse(tracker.onCaptureFailed(info))
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 101L, "FOCUSED_LOCKED"))
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 102L, "ACTIVE_SCAN"))
        assertNull(tracker.terminalState())
        assertEquals(AfVerdict.FAILED, tracker.verdict("AUTO"))
        assertEquals(AfVerdict.FAILED, tracker.verdict("CONTINUOUS_PICTURE"))
        assertEquals("REASON_FLUSHED", tracker.failure()?.reason)
        assertEquals(101L, tracker.failure()?.frameNumber)
        assertEquals(7, tracker.failure()?.sequenceId)
        assertEquals(2, tracker.ignoredAfterFailure())
    }

    @Test
    fun missingAndNegativeFrameNumbersAreNeverAttributedToTrigger() {
        val tracker = CameraAfTracker()
        tracker.onTriggerStarted(200L)
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, null, "FOCUSED_LOCKED"))
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, -1L, "FOCUSED_LOCKED"))
        assertNull(tracker.terminalState())
        assertEquals(2, tracker.ignoredMissingFrame())
        assertEquals(AfVerdict.TIMEOUT, tracker.verdict("AUTO"))
    }

    @Test
    fun normalSuccessPathStillSucceeds() {
        val tracker = CameraAfTracker()
        tracker.onTriggerStarted(16L)
        assertFalse(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 40L, "ACTIVE_SCAN"))
        assertTrue(tracker.onResult(CameraAfTracker.Origin.PREVIEW, 109L, "FOCUSED_LOCKED"))
        assertFalse(tracker.isFailed())
        assertEquals(AfVerdict.SUCCESS, tracker.verdict("CONTINUOUS_PICTURE"))
        assertEquals(109L, tracker.terminalFrame())
    }

    @Test
    fun failureReasonMappingKeepsUnknownRawCode() {
        assertEquals("REASON_ERROR", AfFailureMapper.reasonName(0))
        assertEquals("REASON_FLUSHED", AfFailureMapper.reasonName(1))
        assertEquals("UNKNOWN(9)", AfFailureMapper.reasonName(9))
        val info = AfFailureMapper.fromRaw(0, 123L, 45, true)
        assertEquals(0, info.reasonCode)
        assertEquals(123L, info.frameNumber)
        assertEquals(45, info.sequenceId)
        assertTrue(info.imageCaptured)
    }

    @Test
    fun afStateNameMapsKnownValues() {
        assertEquals("INACTIVE", CameraMetadataMaps.afStateName(0))
        assertEquals("ACTIVE_SCAN", CameraMetadataMaps.afStateName(3))
        assertEquals("FOCUSED_LOCKED", CameraMetadataMaps.afStateName(4))
        assertEquals("NOT_FOCUSED_LOCKED", CameraMetadataMaps.afStateName(5))
        assertNull(CameraMetadataMaps.afStateName(null))
        assertEquals("UNKNOWN(99)", CameraMetadataMaps.afStateName(99))
    }
}
