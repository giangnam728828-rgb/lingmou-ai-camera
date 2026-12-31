package com.lingmou.aicamera.camera

import kotlin.math.abs
import kotlin.math.roundToInt

object CameraSizeSelector {
    const val PREVIEW_MAX_PIXELS: Long = 2_500_000L
    const val JPEG_MAX_PIXELS: Long = 12_000_000L
    private const val TARGET_PREVIEW_ASPECT = 16f / 9f

    /**
     * Selects the supported preview size closest to 16:9 among sizes within the pixel cap.
     * Sizes with non-positive dimensions are ignored. If every reported size exceeds the cap,
     * falls back to the smallest valid reported size (degraded but still usable) instead of failing.
     */
    fun selectPreviewSize(
        sizes: List<SizeI>,
        maxPixels: Long = PREVIEW_MAX_PIXELS,
        targetAspect: Float = TARGET_PREVIEW_ASPECT,
    ): SizeI? {
        val valid = sizes.filter { it.isValid }
        if (valid.isEmpty()) return null
        val within = valid.filter { it.pixels <= maxPixels }
        if (within.isEmpty()) {
            return valid.minByOrNull { it.pixels }
        }
        return within.sortedWith(
            compareBy<SizeI> { abs(it.aspectRatio - targetAspect) }
                .thenByDescending { it.pixels }
                .thenBy { it.width },
        ).firstOrNull()
    }

    /**
     * Selects the largest supported JPEG size within the pixel cap. Non-positive sizes are ignored.
     * If every reported size exceeds the cap, falls back to the smallest valid size.
     */
    fun selectJpegSize(
        sizes: List<SizeI>,
        maxPixels: Long = JPEG_MAX_PIXELS,
    ): SizeI? {
        val valid = sizes.filter { it.isValid }
        if (valid.isEmpty()) return null
        val within = valid.filter { it.pixels <= maxPixels }
        if (within.isEmpty()) {
            return valid.minByOrNull { it.pixels }
        }
        return within.sortedWith(compareByDescending<SizeI> { it.pixels }.thenBy { it.width }).firstOrNull()
    }
}

object ExposureMath {
    fun clampIndex(index: Int, cap: EvCapability): Int = cap.clampIndex(index)

    fun evFor(index: Int, cap: EvCapability): Float = cap.evFor(index)

    fun nearestIndex(ev: Float, cap: EvCapability): Int {
        if (cap.step <= 0f) return cap.clampIndex(0)
        val raw = (ev / cap.step).roundToInt()
        return cap.clampIndex(raw)
    }

    fun formatEv(ev: Float): String {
        val rounded = (ev * 10f).roundToInt() / 10f
        return if (rounded > 0f) "+%.1f".format(rounded) else "%.1f".format(rounded)
    }
}

object ZoomMath {
    fun clampRatio(ratio: Float, minRatio: Float, maxRatio: Float): Float {
        if (!ratio.isFinite()) return minRatio.coerceAtLeast(1f)
        val lo = if (minRatio.isFinite() && minRatio > 0f) minRatio else 1f
        val hi = if (maxRatio.isFinite() && maxRatio >= 1f) maxRatio else lo
        if (hi < lo) return 1f
        return ratio.coerceIn(lo, hi)
    }

    /** Computes a centered crop region for [ratio] constrained inside [active]. Ratio below 1 clamps to 1. */
    fun cropRectForZoom(active: SensorRect, ratio: Float, maxDigitalZoom: Float?): SensorRect {
        if (!active.isValid) return active
        val maxZoom = (maxDigitalZoom ?: 1f).let { if (it.isFinite() && it >= 1f) it else 1f }
        val effective = if (ratio.isFinite()) ratio.coerceIn(1f, maxZoom) else 1f
        val cropWidth = (active.width / effective).roundToInt().coerceIn(1, active.width)
        val cropHeight = (active.height / effective).roundToInt().coerceIn(1, active.height)
        val left = active.left + (active.width - cropWidth) / 2
        val top = active.top + (active.height - cropHeight) / 2
        return SensorRect(left, top, left + cropWidth, top + cropHeight)
    }

    fun zoomCapabilityFrom(
        zoomRatioMin: Float?,
        zoomRatioMax: Float?,
        supportsZoomRatioKey: Boolean,
        maxDigitalZoom: Float?,
        activeArray: SensorRect?,
    ): ZoomCapability? {
        val max = when {
            zoomRatioMax != null && zoomRatioMax.isFinite() && zoomRatioMax > 0f -> zoomRatioMax
            maxDigitalZoom != null && maxDigitalZoom.isFinite() && maxDigitalZoom > 0f -> maxDigitalZoom
            else -> 1f
        }
        val min = when {
            supportsZoomRatioKey && zoomRatioMin != null && zoomRatioMin.isFinite() && zoomRatioMin > 0f ->
                minOf(zoomRatioMin, max)
            else -> 1f
        }
        if (max <= 1f && min >= 1f) return null
        return ZoomCapability(
            minRatio = min,
            maxRatio = max,
            useZoomRatioKey = supportsZoomRatioKey && zoomRatioMax != null,
            maxDigitalZoom = maxDigitalZoom,
            activeArray = activeArray,
        )
    }
}

data class NormalizedPoint(val x: Float, val y: Float)
data class SensorPoint(val x: Int, val y: Int)

object TouchFocusMapper {
    /**
     * Maps a normalized tap in the upright, aspect-correct preview view to sensor active-array
     * pixel coordinates. [displayRotationDegrees] is the display rotation (0/90/180/270), while
     * [sensorOrientation] is SENSOR_ORIENTATION. Front-facing preview is mirrored horizontally.
     */
    fun mapToSensor(
        point: NormalizedPoint,
        activeArray: SensorRect,
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
    ): SensorPoint {
        if (!activeArray.isValid) return SensorPoint(activeArray.left, activeArray.top)
        val nx = point.x.coerceIn(0f, 1f)
        val ny = point.y.coerceIn(0f, 1f)
        val rotation = normalizeDegrees(
            if (frontFacing) sensorOrientation + displayRotationDegrees
            else sensorOrientation - displayRotationDegrees,
        )
        // Inverse of the preview rotation from sensor space to upright display space.
        var sx: Float
        var sy: Float
        when (rotation) {
            90 -> {
                sx = ny
                sy = 1f - nx
            }
            180 -> {
                sx = 1f - nx
                sy = 1f - ny
            }
            270 -> {
                sx = 1f - ny
                sy = nx
            }
            else -> {
                sx = nx
                sy = ny
            }
        }
        if (frontFacing) sx = 1f - sx
        sx = sx.coerceIn(0f, 1f)
        sy = sy.coerceIn(0f, 1f)
        val x = activeArray.left + (sx * (activeArray.width - 1)).roundToInt()
        val y = activeArray.top + (sy * (activeArray.height - 1)).roundToInt()
        return SensorPoint(
            x = x.coerceIn(activeArray.left, activeArray.right - 1),
            y = y.coerceIn(activeArray.top, activeArray.bottom - 1),
        )
    }

    /** Creates a small focus box centered on [center], clamped inside [activeArray]. */
    fun focusRect(
        center: SensorPoint,
        activeArray: SensorRect,
        fraction: Float = 0.14f,
    ): SensorRect {
        if (!activeArray.isValid) return activeArray
        val clampedFraction = fraction.coerceIn(0.02f, 1f)
        val boxW = (activeArray.width * clampedFraction).roundToInt().coerceAtLeast(2)
        val boxH = (activeArray.height * clampedFraction).roundToInt().coerceAtLeast(2)
        val cx = center.x.coerceIn(activeArray.left, activeArray.right - 1)
        val cy = center.y.coerceIn(activeArray.top, activeArray.bottom - 1)
        val left = (cx - boxW / 2).coerceIn(activeArray.left, activeArray.right - boxW)
        val top = (cy - boxH / 2).coerceIn(activeArray.top, activeArray.bottom - boxH)
        return SensorRect(
            left = left.coerceAtLeast(activeArray.left),
            top = top.coerceAtLeast(activeArray.top),
            right = (left + boxW).coerceAtMost(activeArray.right),
            bottom = (top + boxH).coerceAtMost(activeArray.bottom),
        )
    }

    fun normalizeDegrees(degrees: Int): Int {
        val mod = degrees % 360
        return if (mod < 0) mod + 360 else mod
    }
}
