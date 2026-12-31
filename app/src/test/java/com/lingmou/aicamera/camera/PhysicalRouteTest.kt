package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicalRouteTest {
    private fun evidence(
        attempted: Boolean = true,
        sessionConfigured: Boolean = false,
        previewFrameObserved: Boolean = false,
        jpegCaptured: Boolean = false,
        jpegSaved: Boolean = false,
        physicalResultPresent: Boolean = false,
        explicitUnsupported: Boolean = false,
        error: String? = null,
    ) = PhysicalRouteEvidence(
        attempted = attempted,
        sessionConfigured = sessionConfigured,
        previewFrameObserved = previewFrameObserved,
        jpegCaptured = jpegCaptured,
        jpegSaved = jpegSaved,
        physicalResultPresent = physicalResultPresent,
        explicitUnsupported = explicitUnsupported,
        error = error,
    )

    @Test
    fun explicitUnsupportedExceptionYieldsUnsupported() {
        val status = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = false,
                explicitUnsupported = true,
                error = "IllegalArgumentException: physical camera id not accepted",
            ),
        )
        assertEquals(PhysicalRouteStatus.UNSUPPORTED, status)
    }

    @Test
    fun ordinarySessionConfigureFailureYieldsFailedNotUnsupported() {
        val status = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = false,
                explicitUnsupported = false,
                error = "session configure failed (onConfigureFailed) for physical camera 2",
            ),
        )
        assertEquals(PhysicalRouteStatus.FAILED, status)
    }

    @Test
    fun cameraDeviceOpenFailureYieldsFailed() {
        val status = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = false,
                explicitUnsupported = false,
                error = "camera error=4",
            ),
        )
        assertEquals(PhysicalRouteStatus.FAILED, status)
    }

    @Test
    fun timeoutYieldsFailedNotUnsupported() {
        val status = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = false,
                explicitUnsupported = false,
                error = "session configure timeout",
            ),
        )
        assertEquals(PhysicalRouteStatus.FAILED, status)
        val previewTimeout = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = true,
                previewFrameObserved = false,
                error = "no preview CaptureResult from physical output within timeout",
            ),
        )
        assertEquals(PhysicalRouteStatus.FAILED, previewTimeout)
    }

    @Test
    fun successRequiresAllOutputAndPhysicalResultEvidence() {
        val success = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = true,
                previewFrameObserved = true,
                jpegCaptured = true,
                jpegSaved = true,
                physicalResultPresent = true,
                explicitUnsupported = false,
                error = null,
            ),
        )
        assertEquals(PhysicalRouteStatus.SUCCESS, success)

        // Missing any piece of evidence is FAILED, never SUCCESS/UNSUPPORTED.
        val missingResult = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = true,
                previewFrameObserved = true,
                jpegCaptured = true,
                jpegSaved = true,
                physicalResultPresent = false,
            ),
        )
        assertEquals(PhysicalRouteStatus.FAILED, missingResult)
        val missingPreview = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = true,
                previewFrameObserved = false,
                jpegCaptured = true,
                jpegSaved = true,
                physicalResultPresent = true,
            ),
        )
        assertEquals(PhysicalRouteStatus.FAILED, missingPreview)
        val missingSave = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = true,
                previewFrameObserved = true,
                jpegCaptured = true,
                jpegSaved = false,
                physicalResultPresent = true,
            ),
        )
        assertEquals(PhysicalRouteStatus.FAILED, missingSave)
        val withError = PhysicalRouteDecider.decide(
            evidence(
                sessionConfigured = true,
                previewFrameObserved = true,
                jpegCaptured = true,
                jpegSaved = true,
                physicalResultPresent = true,
                error = "still capture failed",
            ),
        )
        assertEquals(PhysicalRouteStatus.FAILED, withError)
    }

    @Test
    fun unexecutedTestStaysNotTested() {
        val status = PhysicalRouteDecider.decide(evidence(attempted = false))
        assertEquals(PhysicalRouteStatus.NOT_TESTED, status)
        // Even unsupported flag cannot turn a never-attempted route into UNSUPPORTED/SUCCESS.
        assertEquals(
            PhysicalRouteStatus.NOT_TESTED,
            PhysicalRouteDecider.decide(evidence(attempted = false, explicitUnsupported = true, error = "x")),
        )
        val initial = PhysicalRouteDecider.initialResults(listOf("2", "3", "4"))
        assertEquals(3, initial.size)
        assertTrue(initial.all { it.status == PhysicalRouteStatus.NOT_TESTED && !it.attempted })
    }

    @Test
    fun resultSummaryAndJsonPreserveFailureStageTypeAndOriginalMessage() {
        val failure = PhysicalRouteResult(
            physicalCameraId = "3",
            status = PhysicalRouteStatus.FAILED,
            attempted = true,
            failureStage = "session_configure",
            failureType = "SessionConfigureFailed",
            explicitUnsupported = false,
            error = "session configure failed (onConfigureFailed) for physical camera 3",
        )
        val summary = failure.summary()
        assertTrue(summary.contains("失败") || summary.contains("failed"))
        assertTrue(summary.contains("stage=session_configure"))
        assertTrue(summary.contains("type=SessionConfigureFailed"))

        val results = listOf(
            PhysicalRouteResult(
                physicalCameraId = "2",
                status = PhysicalRouteStatus.SUCCESS,
                attempted = true,
                sessionConfigured = true,
                previewFrameObserved = true,
                jpegCaptured = true,
                jpegSaved = true,
                jpegWidth = 4096,
                jpegHeight = 3072,
                jpegBytes = 1234L,
                savedPath = "/tmp/a \"q\".jpg",
                physicalResultPresent = true,
                physicalResultIds = listOf("2", "active:2"),
            ),
            failure,
            PhysicalRouteResult(physicalCameraId = "4"),
        )
        val json = PhysicalRouteReport.toJson(results, "2026-12-31T06:00:00Z")
        assertTrue(json.contains("\"schemaVersion\": \"1.0\""))
        assertTrue(json.contains("\"generatedAtUtc\": \"2026-12-31T06:00:00Z\""))
        assertTrue(json.contains("\"physicalCameraId\": \"2\""))
        assertTrue(json.contains("\"status\": \"success\""))
        assertTrue(json.contains("\"attempted\": true"))
        assertTrue(json.contains("\"jpegWidth\": 4096"))
        assertTrue(json.contains("\"failureStage\": \"session_configure\""))
        assertTrue(json.contains("\"failureType\": \"SessionConfigureFailed\""))
        assertTrue(json.contains("\"explicitUnsupported\": false"))
        assertTrue(json.contains("onConfigureFailed"))
        assertTrue(json.contains("\\\"q\\\""))
        assertTrue(json.contains("\"status\": \"not_tested\""))
        assertFalse(json.contains("\"status\": \"unsupported\""))
        assertEquals("physical-route-report.json", PhysicalRouteReport.fileName())
    }
}
