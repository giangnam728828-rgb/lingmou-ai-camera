package com.lingmou.aicamera.probe

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Size

data class ScanResult(
    val inventory: List<CameraEntry>,
    val mapping: List<LogicalMappingEntry>,
    val assessments: List<CapabilityAssessment>,
    val errors: List<ProbeError>,
)

/**
 * Reads public Camera2 characteristics only. No hidden API, reflection or vendor private API is used.
 * Camera IDs and lens roles are never inferred from numeric IDs.
 */
class Camera2Inspector(private val context: Context) {
    private val manager: CameraManager? = context.getSystemService(CameraManager::class.java)

    fun readDeviceInfo(): DeviceInfo = DeviceInfo(
        manufacturer = Build.MANUFACTURER,
        brand = Build.BRAND,
        model = Build.MODEL,
        device = Build.DEVICE,
        product = Build.PRODUCT,
        androidRelease = Build.VERSION.RELEASE,
        apiLevel = Build.VERSION.SDK_INT,
        buildDisplay = Build.DISPLAY,
    )

    fun scan(): ScanResult {
        val errors = mutableListOf<ProbeError>()
        val mgr = manager
        if (mgr == null) {
            errors += ProbeError("scan", null, "CameraManagerUnavailable", "CameraManager is null")
            return ScanResult(emptyList(), emptyList(), emptyList(), errors)
        }
        val cameraIds: List<String> = try {
            mgr.cameraIdList.toList()
        } catch (t: Throwable) {
            errors += ProbeError("scan", null, t.javaClass.simpleName, t.message)
            emptyList()
        }

        val inventory = mutableListOf<CameraEntry>()
        for (cameraId in cameraIds) {
            try {
                inventory += readCameraEntry(mgr, cameraId, errors)
            } catch (t: Throwable) {
                errors += ProbeError("scan", cameraId, t.javaClass.simpleName, t.message)
            }
        }

        val mapping = cameraIds.map { cameraId ->
            val entry = inventory.firstOrNull { it.cameraId == cameraId }
            if (entry == null) {
                LogicalMappingEntry(
                    logicalCameraId = cameraId,
                    logicalMultiCameraCapability = false,
                    physicalCameraIds = emptyList(),
                    physicalCameras = emptyList(),
                )
            } else {
                val physicalIds = entry.physicalCameraIds
                val physicalEntries = physicalIds.map { physicalId ->
                    readPhysicalCamera(mgr, physicalId, cameraIds, errors)
                }
                LogicalMappingEntry(
                    logicalCameraId = cameraId,
                    logicalMultiCameraCapability = CapabilityMapper.isLogicalMultiCamera(entry.capabilities),
                    physicalCameraIds = physicalIds,
                    physicalCameras = physicalEntries,
                )
            }
        }

        val assessments = inventory.map { CapabilityMapper.assess(it) }
        return ScanResult(inventory, mapping, assessments, errors)
    }

    private fun readCameraEntry(
        mgr: CameraManager,
        cameraId: String,
        errors: MutableList<ProbeError>,
    ): CameraEntry {
        val chars = mgr.getCameraCharacteristics(cameraId)
        val enumErrors = mutableListOf<String>()
        fun <T> getKey(key: CameraCharacteristics.Key<T>, label: String): T? = try {
            chars.get(key)
        } catch (t: Throwable) {
            enumErrors += "$label: ${t.javaClass.simpleName}: ${t.message}"
            null
        }

        val lensFacing = CapabilityMapper.lensFacing(getKey(CameraCharacteristics.LENS_FACING, "LENS_FACING"))
        val hardwareLevel = CapabilityMapper.hardwareLevel(
            getKey(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL, "INFO_SUPPORTED_HARDWARE_LEVEL")
        )
        val capabilities = CapabilityMapper.capabilities(
            getKey(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES, "REQUEST_AVAILABLE_CAPABILITIES")
        )
        val focalLengths = getKey(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS, "LENS_INFO_AVAILABLE_FOCAL_LENGTHS")?.toList()
        val apertures = getKey(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES, "LENS_INFO_AVAILABLE_APERTURES")?.toList()
        val sensorPhysicalSize = getKey(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE, "SENSOR_INFO_PHYSICAL_SIZE")
            ?.let { SizeFPayload(it.width, it.height) }
        val pixelArray = getKey(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE, "SENSOR_INFO_PIXEL_ARRAY_SIZE")
            ?.let { SizePayload(it.width, it.height) }
        val activeArray = getKey(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE, "SENSOR_INFO_ACTIVE_ARRAY_SIZE")
            ?.let { RectPayload(it.left, it.top, it.right, it.bottom) }
        val zoomRange = getKey(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE, "CONTROL_ZOOM_RATIO_RANGE")
            ?.let { FloatRangePayload(it.lower, it.upper) }
        val physicalIds: List<String> = try {
            chars.physicalCameraIds.toList()
        } catch (t: Throwable) {
            enumErrors += "physicalCameraIds: ${t.javaClass.simpleName}: ${t.message}"
            emptyList()
        }
        val flash = getKey(CameraCharacteristics.FLASH_INFO_AVAILABLE, "FLASH_INFO_AVAILABLE")
        val exposureRange = getKey(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE, "SENSOR_INFO_EXPOSURE_TIME_RANGE")
            ?.let { LongRangePayload(it.lower, it.upper) }
        val sensitivityRange = getKey(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE, "SENSOR_INFO_SENSITIVITY_RANGE")
            ?.let { IntRangePayload(it.lower, it.upper) }
        val maxAnalog = getKey(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY, "SENSOR_MAX_ANALOG_SENSITIVITY")
        val afModes = CapabilityMapper.afModes(getKey(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES, "CONTROL_AF_AVAILABLE_MODES"))
        val aeModes = CapabilityMapper.aeModes(getKey(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES, "CONTROL_AE_AVAILABLE_MODES"))
        val awbModes = CapabilityMapper.awbModes(getKey(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES, "CONTROL_AWB_AVAILABLE_MODES"))
        val oisModes = CapabilityMapper.oisModes(
            getKey(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION, "LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION")
        )
        val videoStabilization = CapabilityMapper.videoStabilizationModes(
            getKey(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES, "CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES")
        )
        val sceneModes = CapabilityMapper.sceneModes(
            getKey(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES, "CONTROL_AVAILABLE_SCENE_MODES")
        )
        val compensationRange = getKey(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE, "CONTROL_AE_COMPENSATION_RANGE")
        val compensationStep = getKey(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP, "CONTROL_AE_COMPENSATION_STEP")
        val exposureCompensation = if (compensationRange == null && compensationStep == null) {
            null
        } else {
            CompensationPayload(
                range = compensationRange?.let { IntRangePayload(it.lower, it.upper) },
                step = compensationStep?.toDouble(),
            )
        }

        val requestKeys: List<String>? = try {
            chars.availableCaptureRequestKeys.map { it.name }.sorted()
        } catch (t: Throwable) {
            enumErrors += "availableCaptureRequestKeys: ${t.javaClass.simpleName}: ${t.message}"
            null
        }
        val resultKeys: List<String>? = try {
            chars.availableCaptureResultKeys.map { it.name }.sorted()
        } catch (t: Throwable) {
            enumErrors += "availableCaptureResultKeys: ${t.javaClass.simpleName}: ${t.message}"
            null
        }

        val outputFormats = readOutputFormats(chars, enumErrors)
        val rawSensorFormatAvailable = outputFormats?.any { it.format == "RAW_SENSOR" }

        val hdr = readHdr(mgr, cameraId, sceneModes)

        for (message in enumErrors) {
            errors += ProbeError("characteristics", cameraId, "FieldReadError", message)
        }

        return CameraEntry(
            cameraId = cameraId,
            lensFacing = lensFacing,
            hardwareLevel = hardwareLevel,
            capabilities = capabilities,
            focalLengthsMm = focalLengths,
            aperturesF = apertures,
            sensorPhysicalSizeMm = sensorPhysicalSize,
            pixelArraySize = pixelArray,
            activeArraySize = activeArray,
            zoomRatioRange = zoomRange,
            physicalCameraIds = physicalIds,
            flashAvailable = flash,
            exposureTimeRangeNs = exposureRange,
            sensitivityRangeIso = sensitivityRange,
            maxAnalogSensitivity = maxAnalog,
            afModes = afModes,
            aeModes = aeModes,
            awbModes = awbModes,
            oisModes = oisModes,
            videoStabilizationModes = videoStabilization,
            exposureCompensation = exposureCompensation,
            sceneModes = sceneModes,
            availableRequestKeys = requestKeys,
            availableResultKeys = resultKeys,
            outputFormats = outputFormats,
            rawSensorFormatAvailable = rawSensorFormatAvailable,
            hdr = hdr,
            openable = true,
            enumerationErrors = enumErrors,
        )
    }

    private fun readOutputFormats(
        chars: CameraCharacteristics,
        enumErrors: MutableList<String>,
    ): List<OutputFormatPayload>? {
        val map = try {
            chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        } catch (t: Throwable) {
            enumErrors += "SCALER_STREAM_CONFIGURATION_MAP: ${t.javaClass.simpleName}: ${t.message}"
            null
        } ?: return null

        val formats = try {
            map.outputFormats.toList()
        } catch (t: Throwable) {
            enumErrors += "outputFormats: ${t.javaClass.simpleName}: ${t.message}"
            emptyList()
        }
        val entries = mutableListOf<OutputFormatPayload>()
        for (format in formats) {
            val sizes: List<Size> = try {
                map.getOutputSizes(format)?.toList() ?: emptyList()
            } catch (t: Throwable) {
                enumErrors += "outputSizes(${CapabilityMapper.outputFormatName(format)}): ${t.javaClass.simpleName}: ${t.message}"
                emptyList()
            }
            if (sizes.isEmpty()) continue
            val sorted = sizes.sortedWith(
                compareByDescending<Size> { it.width.toLong() * it.height }.thenByDescending { it.width }
            )
            val largest = sorted.first()
            val minFrameDuration = try {
                map.getOutputMinFrameDuration(format, largest)
            } catch (t: Throwable) {
                enumErrors += "minFrameDuration(${CapabilityMapper.outputFormatName(format)}): ${t.javaClass.simpleName}: ${t.message}"
                null
            }
            entries += OutputFormatPayload(
                format = CapabilityMapper.outputFormatName(format),
                sizes = sorted.map { SizePayload(it.width, it.height) },
                minFrameDurationNs = minFrameDuration,
            )
        }
        return entries.sortedBy { it.format }
    }

    private fun readHdr(mgr: CameraManager, cameraId: String, sceneModes: List<String>?): HdrPayload {
        val notes = mutableListOf(
            "HDR/夜景等信息仅来自 Android 公共 API 的 Scene Modes 与 CameraExtensionCharacteristics；不代表 vivo 系统相机的私有 HDR、夜景或人像算法可被第三方 APP 调用。",
            "扩展列表仅表示系统声明支持对应 Extension，尚未在本工具中执行 Extension 拍摄验证。",
        )
        var extensions: List<String>? = null
        var queryError: String? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val chars = mgr.getCameraExtensionCharacteristics(cameraId)
                extensions = chars.supportedExtensions.map { CapabilityMapper.extensionName(it) }
            } catch (t: Throwable) {
                queryError = "${t.javaClass.simpleName}: ${t.message}"
            }
        } else {
            queryError = "CameraExtensionCharacteristics requires API 31+"
        }
        return HdrPayload(
            sceneModes = sceneModes,
            supportedExtensions = extensions,
            extensionsQueryError = queryError,
            notes = notes,
        )
    }

    private fun readPhysicalCamera(
        mgr: CameraManager,
        physicalId: String,
        cameraIdList: List<String>,
        errors: MutableList<ProbeError>,
    ): PhysicalCameraEntry {
        val openable = CapabilityMapper.isPhysicalCameraOpenable(physicalId, cameraIdList)
        return try {
            val chars = mgr.getCameraCharacteristics(physicalId)
            fun <T> getKey(key: CameraCharacteristics.Key<T>): T? = try {
                chars.get(key)
            } catch (_: Throwable) {
                null
            }
            PhysicalCameraEntry(
                physicalCameraId = physicalId,
                openable = openable,
                lensFacing = CapabilityMapper.lensFacing(getKey(CameraCharacteristics.LENS_FACING)),
                hardwareLevel = CapabilityMapper.hardwareLevel(getKey(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)),
                capabilities = CapabilityMapper.capabilities(getKey(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)),
                focalLengthsMm = getKey(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList(),
                sensorPhysicalSizeMm = getKey(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.let { SizeFPayload(it.width, it.height) },
                pixelArraySize = getKey(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let { SizePayload(it.width, it.height) },
                characteristicsError = null,
            )
        } catch (t: Throwable) {
            errors += ProbeError("physical_characteristics", physicalId, t.javaClass.simpleName, t.message)
            PhysicalCameraEntry(
                physicalCameraId = physicalId,
                openable = openable,
                lensFacing = null,
                hardwareLevel = null,
                capabilities = null,
                focalLengthsMm = null,
                sensorPhysicalSizeMm = null,
                pixelArraySize = null,
                characteristicsError = "${t.javaClass.simpleName}: ${t.message}",
            )
        }
    }
}
