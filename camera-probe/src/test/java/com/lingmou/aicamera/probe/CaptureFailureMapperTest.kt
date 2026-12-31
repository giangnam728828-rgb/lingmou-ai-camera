package com.lingmou.aicamera.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureFailureMapperTest {
    @Test
    fun reasonErrorIsMappedAndRecorded() {
        assertEquals("REASON_ERROR", CaptureFailureMapper.reasonName(CaptureFailureMapper.REASON_ERROR))
        val info = CaptureFailureMapper.fromRaw(
            reasonCode = 0,
            frameNumber = 321L,
            sequenceId = 7,
            imageCaptured = false,
        )
        assertEquals("REASON_ERROR", info.reason)
        assertEquals(0, info.reasonCode)
        assertEquals(321L, info.frameNumber)
        assertEquals(7, info.sequenceId)
        assertEquals(false, info.imageCaptured)
        assertEquals(
            "reason=REASON_ERROR; reasonCode=0; frameNumber=321; sequenceId=7; imageCaptured=false",
            info.toNoteText(),
        )
    }

    @Test
    fun reasonFlushedIsMappedAndRecorded() {
        assertEquals("REASON_FLUSHED", CaptureFailureMapper.reasonName(CaptureFailureMapper.REASON_FLUSHED))
        val info = CaptureFailureMapper.fromRaw(
            reasonCode = 1,
            frameNumber = 654L,
            sequenceId = 12,
            imageCaptured = true,
        )
        assertEquals("REASON_FLUSHED", info.reason)
        assertEquals(1, info.reasonCode)
        assertEquals(654L, info.frameNumber)
        assertEquals(12, info.sequenceId)
        assertTrue(info.imageCaptured)
        assertEquals(
            "reason=REASON_FLUSHED; reasonCode=1; frameNumber=654; sequenceId=12; imageCaptured=true",
            info.toNoteText(),
        )
    }

    @Test
    fun unknownReasonKeepsRawValueAndIsMarkedUnknown() {
        assertEquals("UNKNOWN(9)", CaptureFailureMapper.reasonName(9))
        assertEquals("UNKNOWN(-1)", CaptureFailureMapper.reasonName(-1))
        val info = CaptureFailureMapper.fromRaw(
            reasonCode = 9,
            frameNumber = 100L,
            sequenceId = 3,
            imageCaptured = false,
        )
        assertEquals("UNKNOWN(9)", info.reason)
        assertEquals(9, info.reasonCode)
        assertTrue(info.toNoteText().contains("reason=UNKNOWN(9)"))
        assertTrue(info.toNoteText().contains("reasonCode=9"))
        assertTrue(info.toErrorMessageText().contains("captureFailureReason=UNKNOWN(9)"))
        assertTrue(info.toErrorMessageText().contains("captureFailureReasonCode=9"))
    }

    @Test
    fun frameNumberSequenceIdAndImageCapturedArePreservedInDiagnostics() {
        val info = CaptureFailureMapper.fromRaw(
            reasonCode = 0,
            frameNumber = 987654L,
            sequenceId = 42,
            imageCaptured = true,
        )
        assertEquals(987654L, info.frameNumber)
        assertEquals(42, info.sequenceId)
        assertTrue(info.imageCaptured)
        val message = info.toErrorMessageText()
        for (part in listOf(
            "captureFailureReason=REASON_ERROR",
            "captureFailureReasonCode=0",
            "captureFailureFrameNumber=987654",
            "captureFailureSequenceId=42",
            "captureFailureImageCaptured=true",
        )) {
            assertTrue("errorMessage missing $part: $message", message.contains(part))
        }
    }

    @Test
    fun failedAfStaysFailedEvenWhenFailureFrameNumberMatchesLaterFocusedLockedPreview() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(100L))
        // CaptureFailure frame 101 is diagnostic only and must not be treated as a focus result.
        val failureInfo = CaptureFailureMapper.fromRaw(
            reasonCode = 1,
            frameNumber = 101L,
            sequenceId = 5,
            imageCaptured = false,
        )
        assertEquals("REASON_FLUSHED", failureInfo.reason)
        assertTrue(tracker.onTriggerCaptureFailed())
        assertFalse(tracker.onCaptureResult(AfFrameBoundaryTracker.ResultOrigin.PREVIEW, 101L, "FOCUSED_LOCKED"))
        assertFalse(tracker.onCaptureResult(AfFrameBoundaryTracker.ResultOrigin.PREVIEW, 102L, "ACTIVE_SCAN"))
        assertNull(tracker.terminalAfState())
        assertEquals(AfFrameBoundaryTracker.Outcome.FAILED, tracker.classify("AUTO"))
        assertEquals(AfFrameBoundaryTracker.Outcome.FAILED, tracker.classify("CONTINUOUS_PICTURE"))
    }

    @Test
    fun normalFocusedLockedSuccessPathRemainsUnaffected() {
        val tracker = AfFrameBoundaryTracker()
        assertTrue(tracker.onTriggerCaptureStarted(200L))
        assertFalse(tracker.isTriggerCaptureFailed())
        assertTrue(tracker.onCaptureResult(AfFrameBoundaryTracker.ResultOrigin.PREVIEW, 202L, "FOCUSED_LOCKED"))
        assertEquals("FOCUSED_LOCKED", tracker.terminalAfState())
        assertEquals(202L, tracker.terminalFrameNumber())
        assertEquals(AfFrameBoundaryTracker.Outcome.SUCCESS, tracker.classify("CONTINUOUS_PICTURE"))
    }
}
