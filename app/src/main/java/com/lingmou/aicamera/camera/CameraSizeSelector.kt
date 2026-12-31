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


/**
 * Selects a low-resolution YUV_420_888 analysis size for on-device AI. Prefers roughly 640x480
 * (4:3) or 640x360 (16:9) matching the preview aspect ratio; never assumes a fixed size is
 * supported. Falls back to the closest aspect/least pixels reported by the device, or null when
 * the device reports no YUV analysis sizes.
 */
object AiAnalysisSizeSelector {
    private const val TARGET_LONG_EDGE = 640
    private const val PREFERRED_MAX_PIXELS = 1280L * 960L

    fun selectAnalysisSize(
        sizes: List<SizeI>,
        previewWidth: Int,
        previewHeight: Int,
    ): SizeI? {
        val valid = sizes.filter { it.isValid }
        if (valid.isEmpty()) return null
        val previewLong = maxOf(previewWidth, previewHeight).toFloat()
        val previewShort = minOf(previewWidth, previewHeight).toFloat()
        val targetAspect = if (previewShort > 0f) previewLong / previewShort else 16f / 9f
        val within = valid.filter { it.pixels <= PREFERRED_MAX_PIXELS }.ifEmpty { valid }
        return within.minByOrNull { size ->
            val longEdge = maxOf(size.width, size.height).toFloat()
            val shortEdge = minOf(size.width, size.height).toFloat()
            val aspect = longEdge / shortEdge
            val aspectError = kotlin.math.abs(aspect - targetAspect)
            val sizeError = kotlin.math.abs(longEdge - TARGET_LONG_EDGE) / TARGET_LONG_EDGE
            // Aspect mismatch is dominant; among same-aspect sizes prefer ~640 long edge.
            aspectError * 8f + sizeError + (shortEdge / longEdge - 1f / targetAspect) * 0.5f
        }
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

data class SensorPoint(val x: Int, val y: Int)

object TouchFocusMapper {
    /**
     * Clamps [cropRegion] (for example CaptureResult.SCALER_CROP_REGION under digital zoom) to the
     * active array. Falls back to [activeArray] when absent or invalid.
     */
    fun clampCropRegion(cropRegion: SensorRect?, activeArray: SensorRect): SensorRect {
        if (!activeArray.isValid) return activeArray
        if (cropRegion == null || !cropRegion.isValid) return activeArray
        val left = cropRegion.left.coerceIn(activeArray.left, activeArray.right - 1)
        val top = cropRegion.top.coerceIn(activeArray.top, activeArray.bottom - 1)
        val right = cropRegion.right.coerceIn(left + 1, activeArray.right)
        val bottom = cropRegion.bottom.coerceIn(top + 1, activeArray.bottom)
        val clamped = SensorRect(left, top, right, bottom)
        return if (clamped.isValid) clamped else activeArray
    }

    /**
     * Maps a raw buffer pixel (sensor orientation, already un-rotated/un-mirrored by the shared
     * PreviewTransform inverse) to sensor pixel coordinates. The buffer shows the current capture
     * crop: when [cropRegion] is provided (non full-array SCALER_CROP_REGION under zoom), normalized
     * buffer coordinates map into that crop instead of assuming the full active array.
     */
    fun bufferPointToSensor(
        point: Point2D,
        bufferWidth: Int,
        bufferHeight: Int,
        activeArray: SensorRect,
        cropRegion: SensorRect? = null,
    ): SensorPoint? {
        if (bufferWidth <= 0 || bufferHeight <= 0 || !activeArray.isValid) return null
        if (!point.x.isFinite() || !point.y.isFinite()) return null
        val region = clampCropRegion(cropRegion, activeArray)
        val nx = (point.x / bufferWidth.toFloat()).coerceIn(0f, 1f)
        val ny = (point.y / bufferHeight.toFloat()).coerceIn(0f, 1f)
        val x = region.left + (nx * (region.width - 1)).roundToInt()
        val y = region.top + (ny * (region.height - 1)).roundToInt()
        return SensorPoint(
            x = x.coerceIn(region.left, region.right - 1),
            y = y.coerceIn(region.top, region.bottom - 1),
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
}
