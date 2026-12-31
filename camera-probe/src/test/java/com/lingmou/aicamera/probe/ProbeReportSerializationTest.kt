package com.lingmou.aicamera.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeReportSerializationTest {
    @Test
    fun jsonTopLevelKeysMatchContractInOrder() {
        val parsed = MiniJson.parse(testReport().toJson()) as Map<*, *>
        assertEquals(
            listOf(
                "schemaVersion",
                "generatedAtUtc",
                "device",
                "cameraInventory",
                "logicalPhysicalMapping",
                "capabilityTests",
                "runtimeTests",
                "errors",
                "limitations",
            ),
            parsed.keys.toList(),
        )
        assertEquals("1.0", parsed["schemaVersion"])
        assertEquals("2026-12-31T00:00:00Z", parsed["generatedAtUtc"])
        assertEquals("test-model", (parsed["device"] as Map<*, *>)["model"])
        assertEquals("35", ((parsed["device"] as Map<*, *>)["apiLevel"] as Number).toInt().toString())
        assertEquals(1, (parsed["cameraInventory"] as List<*>).size)
    }

    @Test
    fun cameraInventoryContainsRequiredFieldsAndExplicitNulls() {
        val entry = testCameraEntry().copy(
            focalLengthsMm = null,
            flashAvailable = null,
            zoomRatioRange = null,
            maxAnalogSensitivity = null,
            availableRequestKeys = null,
            outputFormats = null,
        )
        val report = testReport().copy(cameraInventory = listOf(entry))
        val parsed = MiniJson.parse(report.toJson()) as Map<*, *>
        val camera = (parsed["cameraInventory"] as List<*>)[0] as Map<*, *>

        for (key in listOf(
            "cameraId", "lensFacing", "hardwareLevel", "capabilities", "focalLengthsMm", "sensorPhysicalSizeMm",
            "pixelArraySize", "activeArraySize", "zoomRatioRange", "physicalCameraIds", "flashAvailable",
            "exposureTimeRangeNs", "sensitivityRangeIso", "maxAnalogSensitivity", "afModes", "aeModes",
            "awbModes", "oisModes", "videoStabilizationModes", "exposureCompensation", "sceneModes",
            "availableRequestKeys", "availableResultKeys", "outputFormats", "rawSensorFormatAvailable", "hdr",
        )) {
            assertTrue("missing key $key", camera.containsKey(key))
        }
        assertTrue(camera.containsKey("focalLengthsMm"))
        assertNull(camera["focalLengthsMm"])
        assertTrue(camera.containsKey("zoomRatioRange"))
        assertNull(camera["zoomRatioRange"])
        assertTrue(camera.containsKey("maxAnalogSensitivity"))
        assertNull(camera["maxAnalogSensitivity"])
        assertNull(camera["availableRequestKeys"])
        assertNull(camera["outputFormats"])
        assertEquals("0", camera["cameraId"])
    }

    @Test
    fun logicalPhysicalMappingSerializesOpenableFalseForNonListedPhysicalIds() {
        val parsed = MiniJson.parse(testReport().toJson()) as Map<*, *>
        val mapping = (parsed["logicalPhysicalMapping"] as List<*>)[0] as Map<*, *>
        assertEquals("0", mapping["logicalCameraId"])
        assertEquals(true, mapping["logicalMultiCameraCapability"])
        val physical = (mapping["physicalCameras"] as List<*>)[0] as Map<*, *>
        assertEquals("2", physical["physicalCameraId"])
        assertEquals(false, physical["openable"])
        assertTrue(physical.containsKey("characteristicsError"))
        assertNull(physical["characteristicsError"])
    }

    @Test
    fun runtimeRequestAndCaptureResultValuesAreDistinctAndSerialized() {
        val report = testReport(
            runtimeTests = listOf(
                testRuntimeResult().copy(
                    requestValues = linkedMapOf("SENSOR_SENSITIVITY" to 200, "SENSOR_EXPOSURE_TIME" to 10_000_000L),
                    captureResult = linkedMapOf(
                        "source" to "CaptureResult via CameraCaptureSession.CaptureCallback.onCaptureCompleted",
                        "SENSOR_SENSITIVITY" to 400,
                        "SENSOR_EXPOSURE_TIME" to 5_000_000L,
                    ),
                )
            )
        )
        val parsed = MiniJson.parse(report.toJson()) as Map<*, *>
        val runtime = (parsed["runtimeTests"] as List<*>)[0] as Map<*, *>
        val request = runtime["requestValues"] as Map<*, *>
        val capture = runtime["captureResult"] as Map<*, *>
        assertEquals(200L, request["SENSOR_SENSITIVITY"])
        assertEquals(400L, capture["SENSOR_SENSITIVITY"])
        assertTrue((capture["source"] as String).contains("CaptureResult"))
        val output = runtime["output"] as Map<*, *>
        assertEquals(4000L, output["width"])
        assertEquals(3000L, output["height"])
        assertEquals(12345L, output["byteCount"])
        assertEquals("abc123", output["sha256"])
        assertEquals(true, output["savedInAppPrivateDir"])
    }

    @Test
    fun emptyRuntimeTestsSerializeAsEmptyArrayNotNull() {
        val parsed = MiniJson.parse(testReport(runtimeTests = emptyList()).toJson()) as Map<*, *>
        assertTrue(parsed.containsKey("runtimeTests"))
        assertTrue(parsed["runtimeTests"] is List<*>)
        assertTrue((parsed["runtimeTests"] as List<*>).isEmpty())
    }

    @Test
    fun errorsAndLimitationsAreSerialized() {
        val parsed = MiniJson.parse(testReport().toJson()) as Map<*, *>
        val error = (parsed["errors"] as List<*>)[0] as Map<*, *>
        assertEquals("scan", error["stage"])
        assertEquals("TestError", error["type"])
        val limitations = parsed["limitations"] as List<*>
        assertTrue(limitations.isNotEmpty())
        val joined = limitations.joinToString(" ")
        assertTrue(joined.contains("未申请互联网权限"))
        assertFalse(joined.contains("ghp_"))
    }
}
