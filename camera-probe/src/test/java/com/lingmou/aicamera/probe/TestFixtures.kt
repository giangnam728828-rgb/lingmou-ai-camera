package com.lingmou.aicamera.probe

fun testDeviceInfo(): DeviceInfo = DeviceInfo(
    manufacturer = "test-manufacturer",
    brand = "test-brand",
    model = "test-model",
    device = "test-device",
    product = "test-product",
    androidRelease = "15",
    apiLevel = 35,
    buildDisplay = "test-build-display",
)

fun testHdrPayload(): HdrPayload = HdrPayload(
    sceneModes = listOf("DISABLED", "HDR", "NIGHT"),
    supportedExtensions = listOf("NIGHT"),
    extensionsQueryError = null,
    notes = listOf("public API only"),
)

/**
 * Canonical Camera2 request key names (Key.getName() format), NOT Java constant names.
 */
val TEST_CANONICAL_REQUEST_KEYS: List<String> = listOf(
    "android.sensor.sensitivity",
    "android.sensor.exposureTime",
    "android.control.aeMode",
    "android.control.afMode",
    "android.control.afTrigger",
    "android.control.mode",
    "android.flash.mode",
)

fun testCameraEntry(
    cameraId: String = "0",
    capabilities: List<String>? = listOf(
        "BACKWARD_COMPATIBLE",
        "MANUAL_SENSOR",
        "RAW",
        "LOGICAL_MULTI_CAMERA",
    ),
    aeModes: List<String>? = listOf("OFF", "ON", "ON_AUTO_FLASH"),
    availableRequestKeys: List<String>? = TEST_CANONICAL_REQUEST_KEYS,
    exposureRange: LongRangePayload? = LongRangePayload(1_000L, 1_000_000_000L),
    sensitivityRange: IntRangePayload? = IntRangePayload(50, 6400),
    rawSensorFormatAvailable: Boolean? = true,
): CameraEntry = CameraEntry(
    cameraId = cameraId,
    lensFacing = "BACK",
    hardwareLevel = "FULL",
    capabilities = capabilities,
    focalLengthsMm = listOf(4.7f, 14.0f),
    aperturesF = listOf(1.68f),
    sensorPhysicalSizeMm = SizeFPayload(9.8f, 7.3f),
    pixelArraySize = SizePayload(4000, 3000),
    activeArraySize = RectPayload(0, 0, 4000, 3000),
    zoomRatioRange = FloatRangePayload(0.6f, 10.0f),
    physicalCameraIds = listOf("2"),
    flashAvailable = true,
    exposureTimeRangeNs = exposureRange,
    sensitivityRangeIso = sensitivityRange,
    maxAnalogSensitivity = 1600,
    afModes = listOf("OFF", "AUTO", "CONTINUOUS_PICTURE"),
    aeModes = aeModes,
    awbModes = listOf("AUTO"),
    oisModes = listOf("OFF", "ON"),
    videoStabilizationModes = listOf("OFF", "ON"),
    exposureCompensation = CompensationPayload(IntRangePayload(-12, 12), 0.16666666666),
    sceneModes = listOf("DISABLED", "HDR", "NIGHT"),
    availableRequestKeys = availableRequestKeys,
    availableResultKeys = listOf(
        "android.sensor.exposureTime",
        "android.sensor.sensitivity",
        "android.control.aeState",
        "android.control.afState",
    ),
    outputFormats = listOf(
        OutputFormatPayload("JPEG", listOf(SizePayload(4000, 3000), SizePayload(1920, 1080)), 0L),
        OutputFormatPayload("RAW_SENSOR", listOf(SizePayload(4000, 3000)), 33_000_000L),
    ),
    rawSensorFormatAvailable = rawSensorFormatAvailable,
    hdr = testHdrPayload(),
)

fun testRuntimeResult(
    cameraId: String = "0",
    test: String = "manual_exposure",
    status: String = "success",
): RuntimeTestResult = RuntimeTestResult(
    cameraId = cameraId,
    test = test,
    status = status,
    startedAtUtc = "2026-12-31T00:00:00Z",
    durationMs = 1234L,
    message = "ok",
    requestValues = linkedMapOf(
        "android.sensor.sensitivity" to 200,
        "android.sensor.exposureTime" to 10_000_000L,
        "android.control.aeMode" to "OFF",
    ),
    requestStatus = linkedMapOf(
        "android.sensor.sensitivity" to "applied",
        "android.sensor.exposureTime" to "applied",
        "android.control.aeMode" to "applied",
    ),
    captureResult = linkedMapOf(
        "source" to "CaptureResult via CameraCaptureSession.CaptureCallback.onCaptureCompleted",
        "android.sensor.sensitivity" to 200,
        "android.sensor.exposureTime" to 10_000_000L,
        "android.control.aeMode" to "OFF",
        "android.control.aeState" to "INACTIVE",
        "android.control.afState" to "INACTIVE",
    ),
    output = RuntimeOutput(
        format = "JPEG",
        width = 4000,
        height = 3000,
        byteCount = 12345L,
        savedFileName = "test.jpg",
        sha256 = "abc123",
        savedInAppPrivateDir = true,
    ),
    errorType = null,
    errorMessage = null,
    timedOut = false,
    notes = listOf("test note"),
)

fun testReport(
    runtimeTests: List<RuntimeTestResult> = listOf(testRuntimeResult()),
): ProbeReport {
    val entry = testCameraEntry()
    return ProbeReport(
        generatedAtUtc = "2026-12-31T00:00:00Z",
        device = testDeviceInfo(),
        cameraInventory = listOf(entry),
        logicalPhysicalMapping = listOf(
            LogicalMappingEntry(
                logicalCameraId = "0",
                logicalMultiCameraCapability = true,
                physicalCameraIds = listOf("2"),
                physicalCameras = listOf(
                    PhysicalCameraEntry(
                        physicalCameraId = "2",
                        openable = false,
                        lensFacing = "BACK",
                        hardwareLevel = "FULL",
                        capabilities = listOf("BACKWARD_COMPATIBLE", "RAW"),
                        focalLengthsMm = listOf(14.0f),
                        sensorPhysicalSizeMm = SizeFPayload(4.0f, 3.0f),
                        pixelArraySize = SizePayload(4000, 3000),
                        characteristicsError = null,
                    )
                ),
            )
        ),
        capabilityTests = listOf(CapabilityMapper.assess(entry)),
        runtimeTests = runtimeTests,
        errors = listOf(ProbeError("scan", null, "TestError", "test message")),
        limitations = defaultLimitations(),
    )
}
