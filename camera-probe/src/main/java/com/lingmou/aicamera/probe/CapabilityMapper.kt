package com.lingmou.aicamera.probe

/**
 * Pure Kotlin mapping and policy helpers. No Android framework class is referenced here so that
 * enumeration mapping, range handling and manual-test selection are covered by JVM unit tests.
 */
object CapabilityMapper {
    const val NOT_REPORTED = "not_reported"

    // Canonical Camera2 metadata key names (the values returned by Key.getName()).
    const val REQUEST_KEY_SENSOR_SENSITIVITY = "android.sensor.sensitivity"
    const val REQUEST_KEY_SENSOR_EXPOSURE_TIME = "android.sensor.exposureTime"
    const val REQUEST_KEY_CONTROL_AE_MODE = "android.control.aeMode"
    const val REQUEST_KEY_CONTROL_AF_MODE = "android.control.afMode"
    const val REQUEST_KEY_CONTROL_AF_TRIGGER = "android.control.afTrigger"
    const val REQUEST_KEY_CONTROL_MODE = "android.control.mode"
    const val REQUEST_KEY_FLASH_MODE = "android.flash.mode"

    const val JPEG_TEST_MAX_PIXELS: Long = 12_000_000L
    const val PREVIEW_TEST_MAX_PIXELS: Long = 2_500_000L
    const val RAW_TEST_MAX_PIXELS: Long = 32_000_000L

    const val TARGET_MANUAL_ISO: Int = 200
    const val TARGET_MANUAL_EXPOSURE_NS: Long = 10_000_000L

    fun lensFacing(value: Int?): String? = when (value) {
        null -> null
        0 -> "FRONT"
        1 -> "BACK"
        2 -> "EXTERNAL"
        else -> "UNKNOWN($value)"
    }

    fun hardwareLevel(value: Int?): String? = when (value) {
        null -> null
        0 -> "LIMITED"
        1 -> "FULL"
        2 -> "LEGACY"
        3 -> "LEVEL_3"
        4 -> "EXTERNAL"
        else -> "UNKNOWN($value)"
    }

    fun capability(value: Int): String = when (value) {
        0 -> "BACKWARD_COMPATIBLE"
        1 -> "MANUAL_SENSOR"
        2 -> "MANUAL_POST_PROCESSING"
        3 -> "RAW"
        4 -> "PRIVATE_REPROCESSING"
        5 -> "READ_SENSOR_SETTINGS"
        6 -> "BURST_CAPTURE"
        7 -> "YUV_REPROCESSING"
        8 -> "DEPTH_OUTPUT"
        9 -> "CONSTRAINED_HIGH_SPEED_VIDEO"
        10 -> "MOTION_TRACKING"
        11 -> "LOGICAL_MULTI_CAMERA"
        12 -> "MONOCHROME"
        13 -> "SECURE_IMAGE_DATA"
        14 -> "SYSTEM_CAMERA"
        15 -> "OFFLINE_PROCESSING"
        16 -> "ULTRA_HIGH_RESOLUTION_SENSOR"
        17 -> "REMOSAIC_REPROCESSING"
        18 -> "DYNAMIC_RANGE_TEN_BIT"
        19 -> "STREAM_USE_CASE"
        20 -> "COLOR_SPACE_PROFILES"
        else -> "UNKNOWN($value)"
    }

    fun capabilities(values: IntArray?): List<String>? = values?.map { capability(it) }

    fun afMode(value: Int): String = when (value) {
        0 -> "OFF"
        1 -> "AUTO"
        2 -> "MACRO"
        3 -> "CONTINUOUS_VIDEO"
        4 -> "CONTINUOUS_PICTURE"
        else -> "UNKNOWN($value)"
    }

    fun afModes(values: IntArray?): List<String>? = values?.map { afMode(it) }

    fun aeMode(value: Int): String = when (value) {
        0 -> "OFF"
        1 -> "ON"
        2 -> "ON_AUTO_FLASH"
        3 -> "ON_ALWAYS_FLASH"
        4 -> "ON_AUTO_FLASH_REDEYE"
        else -> "UNKNOWN($value)"
    }

    fun aeModes(values: IntArray?): List<String>? = values?.map { aeMode(it) }

    fun awbMode(value: Int): String = when (value) {
        0 -> "OFF"
        1 -> "AUTO"
        2 -> "INCANDESCENT"
        3 -> "FLUORESCENT"
        4 -> "WARM_FLUORESCENT"
        5 -> "DAYLIGHT"
        6 -> "CLOUDY_DAYLIGHT"
        7 -> "TWILIGHT"
        8 -> "SHADE"
        else -> "UNKNOWN($value)"
    }

    fun awbModes(values: IntArray?): List<String>? = values?.map { awbMode(it) }

    fun oisMode(value: Int): String = when (value) {
        0 -> "OFF"
        1 -> "ON"
        else -> "UNKNOWN($value)"
    }

    fun oisModes(values: IntArray?): List<String>? = values?.map { oisMode(it) }

    fun videoStabilizationMode(value: Int): String = when (value) {
        0 -> "OFF"
        1 -> "ON"
        2 -> "PREVIEW_STABILIZATION"
        else -> "UNKNOWN($value)"
    }

    fun videoStabilizationModes(values: IntArray?): List<String>? = values?.map { videoStabilizationMode(it) }

    fun sceneMode(value: Int): String = when (value) {
        0 -> "DISABLED"
        1 -> "FACE_PRIORITY"
        2 -> "ACTION"
        3 -> "PORTRAIT"
        4 -> "LANDSCAPE"
        5 -> "NIGHT"
        6 -> "NIGHT_PORTRAIT"
        7 -> "THEATRE"
        8 -> "BEACH"
        9 -> "SNOW"
        10 -> "SUNSET"
        11 -> "STEADYPHOTO"
        12 -> "FIREWORKS"
        13 -> "SPORTS"
        14 -> "PARTY"
        15 -> "CANDLELIGHT"
        16 -> "BARCODE"
        17 -> "HIGH_SPEED_VIDEO"
        18 -> "HDR"
        else -> "UNKNOWN($value)"
    }

    fun sceneModes(values: IntArray?): List<String>? = values?.map { sceneMode(it) }

    fun controlMode(value: Int): String = when (value) {
        0 -> "OFF"
        1 -> "AUTO"
        2 -> "USE_SCENE_MODE"
        3 -> "OFF_KEEP_STATE"
        4 -> "USE_EXTENDED_SCENE_MODE"
        else -> "UNKNOWN($value)"
    }

    fun aeState(value: Int): String = when (value) {
        0 -> "INACTIVE"
        1 -> "SEARCHING"
        2 -> "CONVERGED"
        3 -> "LOCKED"
        4 -> "FLASH_REQUIRED"
        5 -> "PRECAPTURE"
        else -> "UNKNOWN($value)"
    }

    fun afState(value: Int): String = when (value) {
        0 -> "INACTIVE"
        1 -> "PASSIVE_SCAN"
        2 -> "PASSIVE_FOCUSED"
        3 -> "ACTIVE_SCAN"
        4 -> "FOCUSED_LOCKED"
        5 -> "NOT_FOCUSED_LOCKED"
        6 -> "PASSIVE_UNFOCUSED"
        else -> "UNKNOWN($value)"
    }

    fun lensState(value: Int): String = when (value) {
        0 -> "STATIONARY"
        1 -> "MOVING"
        else -> "UNKNOWN($value)"
    }

    fun extensionName(value: Int): String = when (value) {
        0 -> "AUTOMATIC"
        1 -> "BEAUTY"
        2 -> "BOKEH"
        3 -> "HDR"
        4 -> "NIGHT"
        else -> "UNKNOWN($value)"
    }

    fun outputFormatName(format: Int): String = when (format) {
        32 -> "RAW_SENSOR"
        34 -> "PRIVATE"
        35 -> "YUV_420_888"
        36 -> "RAW_PRIVATE"
        37 -> "RAW10"
        38 -> "RAW12"
        39 -> "YUV_422_888"
        40 -> "YUV_444_888"
        41 -> "FLEX_RGB_888"
        42 -> "FLEX_RGBA_8888"
        256 -> "JPEG"
        257 -> "DEPTH_POINT_CLOUD"
        4101 -> "JPEG_R"
        1212500294 -> "HEIC"
        1768253795 -> "DEPTH_JPEG"
        else -> "UNKNOWN($format)"
    }

    fun cameraErrorName(error: Int): String = when (error) {
        1 -> "CAMERA_IN_USE"
        2 -> "MAX_CAMERAS_IN_USE"
        3 -> "CAMERA_DISABLED"
        4 -> "CAMERA_DEVICE"
        5 -> "CAMERA_SERVICE"
        else -> "ERROR_UNKNOWN($error)"
    }

    fun isLogicalMultiCamera(capabilities: List<String>?): Boolean =
        capabilities?.contains("LOGICAL_MULTI_CAMERA") == true

    /** A physical camera id is openable independently only when the device also lists it in cameraIdList. */
    fun isPhysicalCameraOpenable(physicalCameraId: String, cameraIdList: List<String>): Boolean =
        cameraIdList.contains(physicalCameraId)

    fun isAfTriggerSupported(afModes: List<String>?): Boolean =
        afModes?.any { it == "AUTO" || it == "MACRO" || it == "CONTINUOUS_VIDEO" || it == "CONTINUOUS_PICTURE" } == true

    fun supportsManualSensor(capabilities: List<String>?): Boolean =
        capabilities?.contains("MANUAL_SENSOR") == true

    fun supportsAeOff(aeModes: List<String>?): Boolean = aeModes?.contains("OFF") == true

    fun supportsRawCapability(capabilities: List<String>?): Boolean =
        capabilities?.contains("RAW") == true

    /**
     * Camera2 Key.getName() returns canonical names such as "android.sensor.sensitivity", never Java
     * constant names such as "SENSOR_SENSITIVITY". Available keys that are unknown (null) are treated
     * as unavailable; uppercase lookalikes must never match.
     */
    fun isRequestKeyAvailable(availableKeys: Set<String>?, keyName: String): Boolean =
        availableKeys != null && availableKeys.contains(keyName)

    fun hasManualExposureRequestKeys(requestKeys: List<String>?): Boolean {
        if (requestKeys == null) return false
        return requestKeys.contains(REQUEST_KEY_SENSOR_SENSITIVITY) &&
            requestKeys.contains(REQUEST_KEY_SENSOR_EXPOSURE_TIME) &&
            requestKeys.contains(REQUEST_KEY_CONTROL_AE_MODE)
    }

    fun hasAfTriggerRequestKeys(requestKeys: List<String>?): Boolean {
        if (requestKeys == null) return false
        return requestKeys.contains(REQUEST_KEY_CONTROL_AF_MODE) &&
            requestKeys.contains(REQUEST_KEY_CONTROL_AF_TRIGGER)
    }

    fun isContinuousOnlyAf(afModes: List<String>?): Boolean {
        if (afModes.isNullOrEmpty()) return false
        val active = afModes.filter { it != "OFF" && !it.startsWith("UNKNOWN") }
        return active.isNotEmpty() && active.all { it == "CONTINUOUS_VIDEO" || it == "CONTINUOUS_PICTURE" }
    }

    fun selectManualTestSettings(
        sensitivityRange: IntRangePayload?,
        exposureRange: LongRangePayload?,
    ): ManualTestSettings? {
        val isoLower = sensitivityRange?.lower ?: return null
        val isoUpper = sensitivityRange.upper ?: return null
        val expLower = exposureRange?.lower ?: return null
        val expUpper = exposureRange.upper ?: return null
        if (isoLower <= 0 || isoLower > isoUpper) return null
        if (expLower <= 0 || expLower > expUpper) return null
        val iso = TARGET_MANUAL_ISO.coerceIn(isoLower, isoUpper)
        val exposure = TARGET_MANUAL_EXPOSURE_NS.coerceIn(expLower, expUpper)
        return ManualTestSettings(iso, exposure)
    }

    private fun area(size: SizePayload): Long = size.width.toLong() * size.height.toLong()

    /**
     * Selects the largest reported size within the safety cap. When every reported size exceeds the
     * cap the result is null; callers must treat this as not_executed/unsupported and must NOT fall
     * back to an oversized size.
     */
    fun selectJpegTestSize(
        sizes: List<SizePayload>,
        maxPixels: Long = JPEG_TEST_MAX_PIXELS,
    ): SizePayload? {
        val valid = sizes.filter { it.width > 0 && it.height > 0 }
        return valid.filter { area(it) <= maxPixels }.maxByOrNull { area(it) }
    }

    fun selectPreviewTestSize(
        sizes: List<SizePayload>,
        maxPixels: Long = PREVIEW_TEST_MAX_PIXELS,
    ): SizePayload? {
        val valid = sizes.filter { it.width > 0 && it.height > 0 }
        return valid.filter { area(it) <= maxPixels }.maxByOrNull { area(it) }
    }

    fun selectRawTestSize(
        sizes: List<SizePayload>,
        maxPixels: Long = RAW_TEST_MAX_PIXELS,
    ): SizePayload? {
        val valid = sizes.filter { it.width > 0 && it.height > 0 }
        if (valid.isEmpty()) return null
        return valid.filter { area(it) <= maxPixels }.minByOrNull { area(it) }
    }

    fun smallestSize(sizes: List<SizePayload>): SizePayload? {
        val valid = sizes.filter { it.width > 0 && it.height > 0 }
        return valid.minByOrNull { area(it) }
    }

    fun assess(entry: CameraEntry): CapabilityAssessment {
        val manualSensor = supportsManualSensor(entry.capabilities)
        val aeOff = supportsAeOff(entry.aeModes)
        val requestKeys = hasManualExposureRequestKeys(entry.availableRequestKeys)
        val exposureOk = entry.exposureTimeRangeNs?.lower != null && entry.exposureTimeRangeNs.upper != null
        val isoOk = entry.sensitivityRangeIso?.lower != null && entry.sensitivityRangeIso.upper != null
        val manualCandidate = manualSensor && aeOff && requestKeys && exposureOk && isoOk
        val afModeSupported = isAfTriggerSupported(entry.afModes)
        val afRequestKeysAvailable = hasAfTriggerRequestKeys(entry.availableRequestKeys)
        val afCandidate = afModeSupported && afRequestKeysAvailable
        val rawCap = supportsRawCapability(entry.capabilities)
        val rawFormat = entry.rawSensorFormatAvailable == true
        val logical = isLogicalMultiCamera(entry.capabilities)

        val notes = mutableListOf<String>()
        notes += if (manualCandidate) {
            "公开 API 判断为手动曝光/ISO 候选（Request Keys 含 android.sensor.sensitivity、android.sensor.exposureTime、android.control.aeMode）；实际生效结果以 runtimeTests 中 manual_exposure 的 CaptureResult 为准。"
        } else {
            "不满足手动曝光/ISO 测试前提（需要 MANUAL_SENSOR、AE OFF、规范 Request Keys 与合法范围）；不会执行手动测试。"
        }
        notes += when {
            afCandidate -> "公布支持可触发的 AF 模式且 Request Keys 含 android.control.afMode、android.control.afTrigger；实际结果以 runtimeTests 中 af_trigger 为准。"
            afModeSupported -> "公布可触发 AF 模式，但可用 Request Keys 不明确或缺少 android.control.afMode/android.control.afTrigger，不执行 AF 触发测试。"
            else -> "未公布可触发的 AF 模式（仅 OFF 或缺失）。"
        }
        notes += if (rawCap && rawFormat) {
            "声明 RAW 能力且公布 RAW_SENSOR 输出格式；是否可实际产出 DNG 以 runtimeTests 中 raw_dng 为准。"
        } else {
            "RAW 能力或 RAW_SENSOR 输出格式未同时声明；不保证可执行 DNG 测试。"
        }
        notes += "HDR/夜景等仅依据公开 Scene Modes 与 CameraExtensionCharacteristics 声明，不代表系统相机私有算法可用。"

        return CapabilityAssessment(
            cameraId = entry.cameraId,
            manualSensorCapability = manualSensor,
            aeOffModeAvailable = aeOff,
            manualExposureRequestKeysAvailable = requestKeys,
            manualExposureCandidate = manualCandidate,
            afTriggerCandidate = afCandidate,
            rawCapability = rawCap,
            rawSensorFormatAvailable = rawFormat,
            logicalMultiCameraCapability = logical,
            exposureTimeRangeNs = entry.exposureTimeRangeNs,
            sensitivityRangeIso = entry.sensitivityRangeIso,
            hdr = entry.hdr,
            notes = notes,
        )
    }
}

data class ManualTestSettings(
    val iso: Int,
    val exposureTimeNs: Long,
)
