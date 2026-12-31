package com.lingmou.aicamera.camera

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest

/** Reads only public Camera2 characteristics from the device and maps them into pure models. */
object CameraHardwareReader {
    fun readCatalog(manager: CameraManager): CameraCatalog {
        val ids = try {
            manager.cameraIdList.toList()
        } catch (_: Throwable) {
            emptyList()
        }
        val candidates = ids.mapNotNull { id ->
            try {
                val chars = manager.getCameraCharacteristics(id)
                val capabilities = CameraMetadataMaps.capabilityNames(
                    chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES),
                )
                CameraCandidate(
                    cameraId = id,
                    facing = CameraMetadataMaps.lensFacing(chars.get(CameraCharacteristics.LENS_FACING)),
                    logicalMultiCamera = capabilities.contains("LOGICAL_MULTI_CAMERA"),
                    hardwareLevel = CameraMetadataMaps.hardwareLevelName(
                        chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL),
                    ),
                )
            } catch (_: Throwable) {
                null
            }
        }
        return CameraCatalog.select(candidates)
    }

    fun readCapabilities(manager: CameraManager, cameraId: String): CameraCapabilities {
        val chars = manager.getCameraCharacteristics(cameraId)
        val capabilities = CameraMetadataMaps.capabilityNames(
            chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES),
        )
        val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val previewSizes = streamMap?.getOutputSizes(SurfaceTexture::class.java)
            ?.map { SizeI(it.width, it.height) } ?: emptyList()
        val jpegSizes = streamMap?.getOutputSizes(ImageFormat.JPEG)
            ?.map { SizeI(it.width, it.height) } ?: emptyList()
        val analysisSizes = streamMap?.getOutputSizes(ImageFormat.YUV_420_888)
            ?.map { SizeI(it.width, it.height) } ?: emptyList()

        val requestKeys: Set<String> = try {
            chars.availableCaptureRequestKeys?.map { it.name }?.toSet() ?: emptySet()
        } catch (_: Throwable) {
            emptySet()
        }

        val activeRect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val activeArray = activeRect?.let { SensorRect(it.left, it.top, it.right, it.bottom) }

        val evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val evStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
        val evCapability = if (evRange != null && evStep > 0f && evRange.upper >= evRange.lower) {
            EvCapability(minIndex = evRange.lower, maxIndex = evRange.upper, step = evStep)
        } else {
            null
        }

        val supportsZoomRatioKey = requestKeys.contains(CaptureRequest.CONTROL_ZOOM_RATIO.name)
        val zoomRange = try {
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        } catch (_: Throwable) {
            null
        }
        val zoomCapability = ZoomMath.zoomCapabilityFrom(
            zoomRatioMin = if (supportsZoomRatioKey) zoomRange?.lower else null,
            zoomRatioMax = if (supportsZoomRatioKey) zoomRange?.upper else null,
            supportsZoomRatioKey = supportsZoomRatioKey && zoomRange != null,
            maxDigitalZoom = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM),
            activeArray = activeArray,
        )

        return CameraCapabilities(
            cameraId = cameraId,
            lensFacing = CameraMetadataMaps.lensFacing(chars.get(CameraCharacteristics.LENS_FACING)),
            hardwareLevel = CameraMetadataMaps.hardwareLevelName(
                chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL),
            ),
            logicalMultiCamera = capabilities.contains("LOGICAL_MULTI_CAMERA"),
            physicalCameraIds = try {
                chars.physicalCameraIds.toList().sorted()
            } catch (_: Throwable) {
                emptyList()
            },
            focalLengthsMm = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList() ?: emptyList(),
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0,
            activeArray = activeArray,
            previewSizes = previewSizes,
            jpegSizes = jpegSizes,
            analysisSizes = analysisSizes,
            afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                ?.map { CameraMetadataMaps.afModeName(it) }?.sorted() ?: emptyList(),
            aeModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
                ?.map { CameraMetadataMaps.aeModeName(it) }?.sorted() ?: emptyList(),
            awbModes = emptyList(),
            evCapability = evCapability,
            zoomCapability = zoomCapability,
            maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0,
            maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0,
            availableRequestKeys = requestKeys,
        )
    }
}
