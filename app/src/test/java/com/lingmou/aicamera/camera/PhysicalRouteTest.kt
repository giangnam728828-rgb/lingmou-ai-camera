package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicalRouteTest {
    @Test
    fun routeResultIsUnsupportedWhenPhysicalSessionConfigurationFails() {
        val status = PhysicalRouteDecider.decide(
            sessionConfigured = false,
            previewFrameObserved = false,
            jpegCaptured = false,
            jpegSaved = false,
            physicalResultPresent = false,
            configureFailed = true,
            error = "onConfigureFailed",
        )
        assertEquals(PhysicalRouteStatus.UNSUPPORTED, status)
    }

    @Test
    fun routeResultIsNotTestedWhenNoConfigurationAttemptHappened() {
        val status = PhysicalRouteDecider.decide(
            sessionConfigured = false,
            previewFrameObserved = false,
            jpegCaptured = false,
            jpegSaved = false,
            physicalResultPresent = false,
            configureFailed = false,
            error = null,
        )
        assertEquals(PhysicalRouteStatus.NOT_TESTED, status)
    }

    @Test
    fun routeResultIsFailedWhenAnyEvidenceIsMissing() {
        val base = PhysicalRouteDecider.decide(
            sessionConfigured = true,
            previewFrameObserved = true,
            jpegCaptured = true,
            jpegSaved = true,
            physicalResultPresent = false,
            configureFailed = false,
            error = null,
        )
        assertEquals(PhysicalRouteStatus.FAILED, base)
        val noPreview = PhysicalRouteDecider.decide(
            true, previewFrameObserved = false, jpegCaptured = true, jpegSaved = true,
            physicalResultPresent = true, configureFailed = false, error = null,
        )
        assertEquals(PhysicalRouteStatus.FAILED, noPreview)
        val saveError = PhysicalRouteDecider.decide(
            true, true, true, true, true, configureFailed = false, error = "save failed",
        )
        assertEquals(PhysicalRouteStatus.FAILED, saveError)
    }

    @Test
    fun routeResultIsSuccessOnlyWithSessionPreviewJpegSavedAndPhysicalResult() {
        val status = PhysicalRouteDecider.decide(
            sessionConfigured = true,
            previewFrameObserved = true,
            jpegCaptured = true,
            jpegSaved = true,
            physicalResultPresent = true,
            configureFailed = false,
            error = null,
        )
        assertEquals(PhysicalRouteStatus.SUCCESS, status)
    }

    @Test
    fun initialResultsAreNotTestedAndSummaryIsReadable() {
        val initial = PhysicalRouteDecider.initialResults(listOf("2", "3", "4"))
        assertEquals(3, initial.size)
        assertTrue(initial.all { it.status == PhysicalRouteStatus.NOT_TESTED })
        assertFalse(initial[0].sessionConfigured)

        val success = PhysicalRouteResult(
            physicalCameraId = "2",
            status = PhysicalRouteStatus.SUCCESS,
            sessionConfigured = true,
            previewFrameObserved = true,
            jpegCaptured = true,
            jpegSaved = true,
            jpegWidth = 4096,
            jpegHeight = 3072,
            physicalResultPresent = true,
        )
        val summary = success.summary()
        assertTrue(summary.contains("ID 2"))
        assertTrue(summary.contains("success"))
        assertTrue(summary.contains("4096x3072"))
        assertTrue(summary.contains("physicalResult=true"))
    }

    @Test
    fun reportJsonContainsAllRouteFieldsAndEscapesError() {
        val results = listOf(
            PhysicalRouteResult(
                physicalCameraId = "2",
                status = PhysicalRouteStatus.SUCCESS,
                sessionConfigured = true,
                previewFrameObserved = true,
                jpegCaptured = true,
                jpegSaved = true,
                jpegWidth = 4096,
                jpegHeight = 3072,
                jpegBytes = 1234L,
                savedPath = "/data/user/0/file \"quoted\".jpg",
                physicalResultPresent = true,
                physicalResultIds = listOf("2", "active:2"),
            ),
            PhysicalRouteResult(
                physicalCameraId = "3",
                status = PhysicalRouteStatus.UNSUPPORTED,
                error = "line1\nline2",
            ),
            PhysicalRouteResult(physicalCameraId = "4"),
        )
        val json = PhysicalRouteReport.toJson(results, "2026-12-31T06:00:00Z")
        assertTrue(json.contains("\"schemaVersion\": \"1.0\""))
        assertTrue(json.contains("\"generatedAtUtc\": \"2026-12-31T06:00:00Z\""))
        assertTrue(json.contains("\"physicalCameraId\": \"2\""))
        assertTrue(json.contains("\"status\": \"success\""))
        assertTrue(json.contains("\"jpegWidth\": 4096"))
        assertTrue(json.contains("\"physicalResultIds\": [\"2\", \"active:2\"]"))
        assertTrue(json.contains("\\\"quoted\\\""))
        assertTrue(json.contains("\"status\": \"unsupported\""))
        assertTrue(json.contains("line1\\nline2"))
        assertTrue(json.contains("\"status\": \"not_tested\""))
        assertEquals("physical-route-report.json", PhysicalRouteReport.fileName())
    }
}
