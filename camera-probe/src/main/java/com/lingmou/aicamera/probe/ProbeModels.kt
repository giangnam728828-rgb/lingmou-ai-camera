package com.lingmou.aicamera.probe

const val PROBE_SCHEMA_VERSION: String = "1.0"

fun defaultLimitations(): List<String> = listOf(
    "所有数据仅在本机通过 Android 公开 Camera2 API 采集；未使用隐藏 API、反射绕过、厂商私有接口或逆向工程。",
    "未申请互联网权限，不上传任何照片或报告；测试图片仅保存在应用私有目录，不写入公共相册，报告不嵌入照片内容。",
    "报告不包含 IMEI、序列号、Android ID、账户、定位等设备唯一标识。",
    "未硬编码 Camera ID 与镜头角色（主摄/超广角/长焦等）；镜头信息仅来自设备返回的 LENS_FACING、焦距、传感器等公开字段。",
    "runtimeTests 中未出现成功记录的项目均属未验证；设备不支持的测试记录为 unsupported，不伪造成功结果。",
    "手动曝光/ISO 仅在设备声明 MANUAL_SENSOR 且满足请求键与范围条件时执行，并以 CaptureResult 实际返回值判定生效；请求值不等于实际生效值。",
    "HDR、夜景、人像等信息仅来自 Android 公共 API 可确认的 Scene Modes 与 CameraExtensionCharacteristics 声明，不代表 vivo 系统相机或厂商私有影像算法可被第三方 APP 调用。",
    "RAW/DNG 记录公共 API 能力与单次捕获结果；格式声明或元数据支持不等于 DNG 实际拍摄成功。",
    "本工具未在 CI 中执行 connectedDebugAndroidTest；vivo X300 Pro 真机能力结论须以真机运行本工具后导出的报告为准。"
)

data class DeviceInfo(
    val manufacturer: String?,
    val brand: String?,
    val model: String?,
    val device: String?,
    val product: String?,
    val androidRelease: String?,
    val apiLevel: Int,
    val buildDisplay: String?,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "manufacturer" to manufacturer,
        "brand" to brand,
        "model" to model,
        "device" to device,
        "product" to product,
        "androidRelease" to androidRelease,
        "apiLevel" to apiLevel,
        "buildDisplay" to buildDisplay,
    )
}

data class SizePayload(val width: Int, val height: Int) {
    fun toMap(): Map<String, Any?> = linkedMapOf("width" to width, "height" to height)
}

data class SizeFPayload(val widthMm: Float, val heightMm: Float) {
    fun toMap(): Map<String, Any?> = linkedMapOf("widthMm" to widthMm, "heightMm" to heightMm)
}

data class RectPayload(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "left" to left,
        "top" to top,
        "right" to right,
        "bottom" to bottom,
        "width" to (right - left),
        "height" to (bottom - top),
    )
}

data class LongRangePayload(val lower: Long?, val upper: Long?) {
    fun toMap(): Map<String, Any?> = linkedMapOf("lower" to lower, "upper" to upper)
}

data class IntRangePayload(val lower: Int?, val upper: Int?) {
    fun toMap(): Map<String, Any?> = linkedMapOf("lower" to lower, "upper" to upper)
}

data class FloatRangePayload(val lower: Float?, val upper: Float?) {
    fun toMap(): Map<String, Any?> = linkedMapOf("lower" to lower, "upper" to upper)
}

data class CompensationPayload(val range: IntRangePayload?, val step: Double?) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "range" to range?.toMap(),
        "step" to step,
    )
}

data class OutputFormatPayload(
    val format: String,
    val sizes: List<SizePayload>,
    val minFrameDurationNs: Long?,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "format" to format,
        "sizes" to sizes.map { it.toMap() },
        "minFrameDurationNs" to minFrameDurationNs,
    )
}

data class HdrPayload(
    val sceneModes: List<String>?,
    val supportedExtensions: List<String>?,
    val extensionsQueryError: String?,
    val notes: List<String>,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "sceneModes" to sceneModes,
        "supportedExtensions" to supportedExtensions,
        "extensionsQueryError" to extensionsQueryError,
        "notes" to notes,
    )
}

data class CameraEntry(
    val cameraId: String,
    val lensFacing: String?,
    val hardwareLevel: String?,
    val capabilities: List<String>?,
    val focalLengthsMm: List<Float>?,
    val aperturesF: List<Float>?,
    val sensorPhysicalSizeMm: SizeFPayload?,
    val pixelArraySize: SizePayload?,
    val activeArraySize: RectPayload?,
    val zoomRatioRange: FloatRangePayload?,
    val physicalCameraIds: List<String>,
    val flashAvailable: Boolean?,
    val exposureTimeRangeNs: LongRangePayload?,
    val sensitivityRangeIso: IntRangePayload?,
    val maxAnalogSensitivity: Int?,
    val afModes: List<String>?,
    val aeModes: List<String>?,
    val awbModes: List<String>?,
    val oisModes: List<String>?,
    val videoStabilizationModes: List<String>?,
    val exposureCompensation: CompensationPayload?,
    val sceneModes: List<String>?,
    val availableRequestKeys: List<String>?,
    val availableResultKeys: List<String>?,
    val outputFormats: List<OutputFormatPayload>?,
    val rawSensorFormatAvailable: Boolean?,
    val hdr: HdrPayload,
    val openable: Boolean = true,
    val enumerationErrors: List<String> = emptyList(),
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "cameraId" to cameraId,
        "openable" to openable,
        "lensFacing" to lensFacing,
        "hardwareLevel" to hardwareLevel,
        "capabilities" to capabilities,
        "focalLengthsMm" to focalLengthsMm,
        "aperturesF" to aperturesF,
        "sensorPhysicalSizeMm" to sensorPhysicalSizeMm?.toMap(),
        "pixelArraySize" to pixelArraySize?.toMap(),
        "activeArraySize" to activeArraySize?.toMap(),
        "zoomRatioRange" to zoomRatioRange?.toMap(),
        "physicalCameraIds" to physicalCameraIds,
        "flashAvailable" to flashAvailable,
        "exposureTimeRangeNs" to exposureTimeRangeNs?.toMap(),
        "sensitivityRangeIso" to sensitivityRangeIso?.toMap(),
        "maxAnalogSensitivity" to maxAnalogSensitivity,
        "afModes" to afModes,
        "aeModes" to aeModes,
        "awbModes" to awbModes,
        "oisModes" to oisModes,
        "videoStabilizationModes" to videoStabilizationModes,
        "exposureCompensation" to exposureCompensation?.toMap(),
        "sceneModes" to sceneModes,
        "availableRequestKeys" to availableRequestKeys,
        "availableResultKeys" to availableResultKeys,
        "outputFormats" to outputFormats?.map { it.toMap() },
        "rawSensorFormatAvailable" to rawSensorFormatAvailable,
        "hdr" to hdr.toMap(),
        "enumerationErrors" to enumerationErrors,
    )
}

data class PhysicalCameraEntry(
    val physicalCameraId: String,
    val openable: Boolean,
    val lensFacing: String?,
    val hardwareLevel: String?,
    val capabilities: List<String>?,
    val focalLengthsMm: List<Float>?,
    val sensorPhysicalSizeMm: SizeFPayload?,
    val pixelArraySize: SizePayload?,
    val characteristicsError: String?,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "physicalCameraId" to physicalCameraId,
        "openable" to openable,
        "lensFacing" to lensFacing,
        "hardwareLevel" to hardwareLevel,
        "capabilities" to capabilities,
        "focalLengthsMm" to focalLengthsMm,
        "sensorPhysicalSizeMm" to sensorPhysicalSizeMm?.toMap(),
        "pixelArraySize" to pixelArraySize?.toMap(),
        "characteristicsError" to characteristicsError,
    )
}

data class LogicalMappingEntry(
    val logicalCameraId: String,
    val logicalMultiCameraCapability: Boolean,
    val physicalCameraIds: List<String>,
    val physicalCameras: List<PhysicalCameraEntry>,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "logicalCameraId" to logicalCameraId,
        "logicalMultiCameraCapability" to logicalMultiCameraCapability,
        "physicalCameraIds" to physicalCameraIds,
        "physicalCameras" to physicalCameras.map { it.toMap() },
    )
}

data class CapabilityAssessment(
    val cameraId: String,
    val manualSensorCapability: Boolean,
    val aeOffModeAvailable: Boolean,
    val manualExposureRequestKeysAvailable: Boolean,
    val manualExposureCandidate: Boolean,
    val afTriggerCandidate: Boolean,
    val rawCapability: Boolean,
    val rawSensorFormatAvailable: Boolean,
    val logicalMultiCameraCapability: Boolean,
    val exposureTimeRangeNs: LongRangePayload?,
    val sensitivityRangeIso: IntRangePayload?,
    val hdr: HdrPayload,
    val notes: List<String>,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "cameraId" to cameraId,
        "manualSensorCapability" to manualSensorCapability,
        "aeOffModeAvailable" to aeOffModeAvailable,
        "manualExposureRequestKeysAvailable" to manualExposureRequestKeysAvailable,
        "manualExposureCandidate" to manualExposureCandidate,
        "afTriggerCandidate" to afTriggerCandidate,
        "rawCapability" to rawCapability,
        "rawSensorFormatAvailable" to rawSensorFormatAvailable,
        "logicalMultiCameraCapability" to logicalMultiCameraCapability,
        "exposureTimeRangeNs" to exposureTimeRangeNs?.toMap(),
        "sensitivityRangeIso" to sensitivityRangeIso?.toMap(),
        "hdr" to hdr.toMap(),
        "notes" to notes,
    )
}

data class RuntimeOutput(
    val format: String?,
    val width: Int?,
    val height: Int?,
    val byteCount: Long?,
    val savedFileName: String?,
    val sha256: String?,
    val savedInAppPrivateDir: Boolean,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "format" to format,
        "width" to width,
        "height" to height,
        "byteCount" to byteCount,
        "savedFileName" to savedFileName,
        "sha256" to sha256,
        "savedInAppPrivateDir" to savedInAppPrivateDir,
    )
}

data class RuntimeTestResult(
    val cameraId: String,
    val test: String,
    val status: String,
    val startedAtUtc: String?,
    val durationMs: Long?,
    val message: String?,
    val requestValues: Map<String, Any?>?,
    val requestStatus: Map<String, String>?,
    val captureResult: Map<String, Any?>?,
    val output: RuntimeOutput?,
    val errorType: String?,
    val errorMessage: String?,
    val timedOut: Boolean,
    val notes: List<String>,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "cameraId" to cameraId,
        "test" to test,
        "status" to status,
        "startedAtUtc" to startedAtUtc,
        "durationMs" to durationMs,
        "message" to message,
        "requestValues" to requestValues,
        "requestStatus" to requestStatus,
        "captureResult" to captureResult,
        "output" to output?.toMap(),
        "errorType" to errorType,
        "errorMessage" to errorMessage,
        "timedOut" to timedOut,
        "notes" to notes,
    )
}

data class ProbeError(
    val stage: String,
    val cameraId: String?,
    val type: String,
    val message: String?,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "stage" to stage,
        "cameraId" to cameraId,
        "type" to type,
        "message" to message,
    )
}

data class ProbeReport(
    val schemaVersion: String = PROBE_SCHEMA_VERSION,
    val generatedAtUtc: String,
    val device: DeviceInfo,
    val cameraInventory: List<CameraEntry> = emptyList(),
    val logicalPhysicalMapping: List<LogicalMappingEntry> = emptyList(),
    val capabilityTests: List<CapabilityAssessment> = emptyList(),
    val runtimeTests: List<RuntimeTestResult> = emptyList(),
    val errors: List<ProbeError> = emptyList(),
    val limitations: List<String> = defaultLimitations(),
) {
    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "schemaVersion" to schemaVersion,
        "generatedAtUtc" to generatedAtUtc,
        "device" to device.toMap(),
        "cameraInventory" to cameraInventory.map { it.toMap() },
        "logicalPhysicalMapping" to logicalPhysicalMapping.map { it.toMap() },
        "capabilityTests" to capabilityTests.map { it.toMap() },
        "runtimeTests" to runtimeTests.map { it.toMap() },
        "errors" to errors.map { it.toMap() },
        "limitations" to limitations,
    )

    fun toJson(): String = JsonWriter.pretty(toJsonMap())

    fun toMarkdown(): String = ProbeMarkdown.render(this)
}
