package com.lingmou.aicamera.camera

data class SizeI(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height.toLong()
    val isValid: Boolean get() = width > 0 && height > 0
    val aspectRatio: Float get() = if (height > 0) width.toFloat() / height.toFloat() else 0f

    override fun toString(): String = "${width}x$height"
}

data class SensorRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isValid: Boolean get() = right > left && bottom > top

    override fun toString(): String = "[$left,$top,$right,$bottom]"
}

/** Exposure compensation range in units of the device step. */
data class EvCapability(
    val minIndex: Int,
    val maxIndex: Int,
    val step: Float,
) {
    val supportsCompensation: Boolean get() = step > 0f && maxIndex > minIndex
    val minEv: Float get() = minIndex * step
    val maxEv: Float get() = maxIndex * step

    fun clampIndex(index: Int): Int = index.coerceIn(minIndex, maxIndex)
    fun evFor(index: Int): Float = clampIndex(index) * step
}

data class ZoomCapability(
    val minRatio: Float,
    val maxRatio: Float,
    val useZoomRatioKey: Boolean,
    val maxDigitalZoom: Float?,
    val activeArray: SensorRect?,
) {
    val supportsZoom: Boolean get() = maxRatio > minRatio
}

data class CameraCapabilities(
    val cameraId: String,
    val lensFacing: LensFacing,
    val hardwareLevel: String,
    val logicalMultiCamera: Boolean,
    val physicalCameraIds: List<String>,
    val focalLengthsMm: List<Float>,
    val sensorOrientation: Int,
    val activeArray: SensorRect?,
    val previewSizes: List<SizeI>,
    val jpegSizes: List<SizeI>,
    val analysisSizes: List<SizeI> = emptyList(),
    val afModes: List<String>,
    val aeModes: List<String>,
    val awbModes: List<String>,
    val evCapability: EvCapability?,
    val zoomCapability: ZoomCapability?,
    val maxAfRegions: Int,
    val maxAeRegions: Int,
    val availableRequestKeys: Set<String>,
) {
    val supportsCameraSwitchTarget: Boolean get() = lensFacing != LensFacing.UNKNOWN

    /** Best continuous AF mode for normal preview, or null if the device reports no usable AF. */
    val preferredAfMode: String?
        get() = when {
            afModes.contains("CONTINUOUS_PICTURE") -> "CONTINUOUS_PICTURE"
            afModes.contains("CONTINUOUS_VIDEO") -> "CONTINUOUS_VIDEO"
            afModes.contains("AUTO") -> "AUTO"
            else -> null
        }

    val supportsAfTrigger: Boolean get() = preferredAfMode != null

    val supportsTouchFocusRegions: Boolean get() = maxAfRegions > 0 || maxAeRegions > 0
}
