package com.lingmou.aicamera.camera

import kotlin.math.cos
import kotlin.math.sin

data class Point2D(val x: Float, val y: Float)

/**
 * Pure affine matrix in Android Matrix layout:
 * x' = scaleX * x + skewX * y + translateX
 * y' = skewY * x + scaleY * y + translateY
 */
data class AffineMatrix(
    val scaleX: Float,
    val skewX: Float,
    val translateX: Float,
    val skewY: Float,
    val scaleY: Float,
    val translateY: Float,
) {
    fun map(point: Point2D): Point2D = Point2D(
        scaleX * point.x + skewX * point.y + translateX,
        skewY * point.x + scaleY * point.y + translateY,
    )

    /** Returns the transform that applies this matrix first, then [after]. */
    fun compose(after: AffineMatrix): AffineMatrix = AffineMatrix(
        scaleX = after.scaleX * scaleX + after.skewX * skewY,
        skewX = after.scaleX * skewX + after.skewX * scaleY,
        translateX = after.scaleX * translateX + after.skewX * translateY + after.translateX,
        skewY = after.skewY * scaleX + after.scaleY * skewY,
        scaleY = after.skewY * skewX + after.scaleY * scaleY,
        translateY = after.skewY * translateX + after.scaleY * translateY + after.translateY,
    )

    fun inverse(): AffineMatrix? {
        val det = scaleX * scaleY - skewX * skewY
        if (!det.isFinite() || det == 0f) return null
        val invDet = 1f / det
        val a = scaleY * invDet
        val b = -skewX * invDet
        val c = -skewY * invDet
        val d = scaleX * invDet
        val tx = -(a * translateX + b * translateY)
        val ty = -(c * translateX + d * translateY)
        return AffineMatrix(a, b, tx, c, d, ty)
    }

    fun toAndroidMatrixValues(): FloatArray = floatArrayOf(
        scaleX, skewX, translateX,
        skewY, scaleY, translateY,
        0f, 0f, 1f,
    )
}

/**
 * Unified preview transform for Camera2 + TextureView, shared by display rendering and touch
 * focus mapping.
 *
 * Important platform behavior (Android Camera2 on TextureView):
 * - The platform already rotates preview output buffers by SENSOR_ORIENTATION to match the device's
 *   natural orientation. That platform-aligned image is called "source" here with dimensions
 *   sourceWidth x sourceHeight (swapped vs raw buffer when sensorOrientation is 90/270).
 * - TextureView does NOT compensate for Display Rotation. The app must rotate the source by
 *   -displayRotation degrees (counter-clockwise by displayRotation) around the view center.
 * - Default TextureView stretches the source to fill the view; [textureViewMatrix] corrects that
 *   with a uniform center-crop scale before display-rotation compensation.
 * - Front camera preview is mirrored horizontally in display space after rotation.
 *
 * Coordinate spaces:
 * - buffer: raw camera buffer pixels (bufferWidth x bufferHeight, sensor orientation).
 * - source: platform sensor-aligned pixels (sourceWidth x sourceHeight, natural orientation).
 * - view: TextureView pixels after scale/rotation/mirror.
 */
data class PreviewTransform(
    val sensorOrientationDegrees: Int,
    val displayRotationDegrees: Int,
    val displayCompensationDegrees: Int,
    val relativeRotationDegrees: Int,
    val viewWidth: Int,
    val viewHeight: Int,
    val bufferWidth: Int,
    val bufferHeight: Int,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val frontFacing: Boolean,
    val scale: Float,
    val bufferToSource: AffineMatrix,
    val sourceToBuffer: AffineMatrix,
    val sourceToView: AffineMatrix,
    val viewToSource: AffineMatrix,
    val bufferToView: AffineMatrix,
    val viewToBuffer: AffineMatrix,
    val textureViewMatrix: AffineMatrix,
) {
    fun bufferToView(point: Point2D): Point2D = bufferToView.map(point)

    fun viewToBuffer(point: Point2D): Point2D = viewToBuffer.map(point)

    /** Maps a view pixel to sensor active-array pixels through the same inverse display path. */
    fun viewToSensor(viewPoint: Point2D, activeArray: SensorRect): SensorPoint? {
        if (!activeArray.isValid || viewWidth <= 0 || viewHeight <= 0) return null
        val clampedView = Point2D(
            viewPoint.x.coerceIn(0f, viewWidth.toFloat()),
            viewPoint.y.coerceIn(0f, viewHeight.toFloat()),
        )
        val bufferPoint = viewToBuffer(clampedView)
        return TouchFocusMapper.bufferPointToSensor(
            point = bufferPoint,
            bufferWidth = bufferWidth,
            bufferHeight = bufferHeight,
            activeArray = activeArray,
        )
    }

    /** Forward sensor active-array point -> view point; inverse of viewToSensor within rounding. */
    fun sensorToView(sensorPoint: SensorPoint, activeArray: SensorRect): Point2D? {
        if (!activeArray.isValid) return null
        val dx = (activeArray.width - 1).coerceAtLeast(1)
        val dy = (activeArray.height - 1).coerceAtLeast(1)
        val nx = (sensorPoint.x - activeArray.left).toFloat() / dx
        val ny = (sensorPoint.y - activeArray.top).toFloat() / dy
        if (!nx.isFinite() || !ny.isFinite()) return null
        return bufferToView(Point2D(nx * bufferWidth, ny * bufferHeight))
    }
}

object PreviewTransformCalculator {
    fun normalizeDegrees(degrees: Int): Int {
        val mod = degrees % 360
        return if (mod < 0) mod + 360 else mod
    }

    /** Platform sensor-aligned source dimensions in natural device orientation. */
    fun sourceSize(bufferWidth: Int, bufferHeight: Int, sensorOrientationDegrees: Int): Pair<Int, Int> {
        val sensor = normalizeDegrees(sensorOrientationDegrees)
        return if (sensor % 180 != 0) bufferHeight to bufferWidth else bufferWidth to bufferHeight
    }

    /** Display compensation rotation applied on top of the platform sensor-aligned source. */
    fun displayCompensationDegrees(displayRotationDegrees: Int): Int =
        normalizeDegrees(-normalizeDegrees(displayRotationDegrees))

    /** Overall raw-buffer-to-display rotation (excluding front mirror): sensor - display. */
    fun relativeRotationDegrees(
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
    ): Int {
        val sensor = normalizeDegrees(sensorOrientation)
        val display = normalizeDegrees(displayRotationDegrees)
        // Front preview uses the same platform sensor rotation before display compensation; the
        // front difference is a horizontal mirror in display space, not an extra rotation.
        return normalizeDegrees(sensor - display)
    }

    private fun cosSin(degrees: Int): Pair<Float, Float> {
        val normalized = normalizeDegrees(degrees)
        return when (normalized) {
            0 -> 1f to 0f
            90 -> 0f to 1f
            180 -> -1f to 0f
            270 -> 0f to -1f
            else -> {
                val rad = Math.toRadians(normalized.toDouble())
                cos(rad).toFloat() to sin(rad).toFloat()
            }
        }
    }

    /**
     * Platform rotation that maps raw buffer pixels to natural-orientation source pixels
     * (clockwise rotation by sensorOrientation).
     */
    fun bufferToSourceMatrix(bufferWidth: Int, bufferHeight: Int, sensorOrientationDegrees: Int): AffineMatrix {
        return when (normalizeDegrees(sensorOrientationDegrees)) {
            90 -> AffineMatrix(
                scaleX = 0f,
                skewX = -1f,
                translateX = bufferHeight.toFloat(),
                skewY = 1f,
                scaleY = 0f,
                translateY = 0f,
            )
            180 -> AffineMatrix(
                scaleX = -1f,
                skewX = 0f,
                translateX = bufferWidth.toFloat(),
                skewY = 0f,
                scaleY = -1f,
                translateY = bufferHeight.toFloat(),
            )
            270 -> AffineMatrix(
                scaleX = 0f,
                skewX = 1f,
                translateX = 0f,
                skewY = -1f,
                scaleY = 0f,
                translateY = bufferWidth.toFloat(),
            )
            else -> AffineMatrix(1f, 0f, 0f, 0f, 1f, 0f)
        }
    }

    /**
     * Builds the center-crop preview transform. Returns null for non-positive view or buffer sizes.
     */
    fun compute(
        viewWidth: Int,
        viewHeight: Int,
        bufferWidth: Int,
        bufferHeight: Int,
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
    ): PreviewTransform? {
        if (viewWidth <= 0 || viewHeight <= 0 || bufferWidth <= 0 || bufferHeight <= 0) return null
        val sensor = normalizeDegrees(sensorOrientation)
        val display = normalizeDegrees(displayRotationDegrees)
        val sensorSwap = sensor % 180 != 0
        val sourceW = if (sensorSwap) bufferHeight else bufferWidth
        val sourceH = if (sensorSwap) bufferWidth else bufferHeight
        val displayComp = displayCompensationDegrees(display)

        val displaySwap = displayComp % 180 != 0
        val orientedW = if (displaySwap) sourceH else sourceW
        val orientedH = if (displaySwap) sourceW else sourceH
        val scale = maxOf(
            viewWidth.toFloat() / orientedW.toFloat(),
            viewHeight.toFloat() / orientedH.toFloat(),
        )

        val (cosC, sinC) = cosSin(displayComp)
        val mirror = if (frontFacing) -1f else 1f
        val toOrigin = AffineMatrix(1f, 0f, -sourceW / 2f, 0f, 1f, -sourceH / 2f)
        val rotateScaleMirror = AffineMatrix(
            scaleX = mirror * scale * cosC,
            skewX = -mirror * scale * sinC,
            translateX = 0f,
            skewY = scale * sinC,
            scaleY = scale * cosC,
            translateY = 0f,
        )
        val toCenter = AffineMatrix(1f, 0f, viewWidth / 2f, 0f, 1f, viewHeight / 2f)
        val sourceToView = toOrigin.compose(rotateScaleMirror).compose(toCenter)
        val viewToSource = sourceToView.inverse() ?: return null

        val bufferToSource = bufferToSourceMatrix(bufferWidth, bufferHeight, sensor)
        val sourceToBuffer = bufferToSource.inverse() ?: return null
        val bufferToView = bufferToSource.compose(sourceToView)
        val viewToBuffer = bufferToView.inverse() ?: return null

        // TextureView default content is the platform-aligned source stretched to fill the view.
        // default view point p = (sourceX / sourceW * viewW, sourceY / sourceH * viewH).
        val defaultStretch = AffineMatrix(
            scaleX = sourceW.toFloat() / viewWidth.toFloat(),
            skewX = 0f,
            translateX = 0f,
            skewY = 0f,
            scaleY = sourceH.toFloat() / viewHeight.toFloat(),
            translateY = 0f,
        )
        val textureViewMatrix = defaultStretch.compose(sourceToView)

        return PreviewTransform(
            sensorOrientationDegrees = sensor,
            displayRotationDegrees = display,
            displayCompensationDegrees = displayComp,
            relativeRotationDegrees = relativeRotationDegrees(sensor, display, frontFacing),
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            bufferWidth = bufferWidth,
            bufferHeight = bufferHeight,
            sourceWidth = sourceW,
            sourceHeight = sourceH,
            frontFacing = frontFacing,
            scale = scale,
            bufferToSource = bufferToSource,
            sourceToBuffer = sourceToBuffer,
            sourceToView = sourceToView,
            viewToSource = viewToSource,
            bufferToView = bufferToView,
            viewToBuffer = viewToBuffer,
            textureViewMatrix = textureViewMatrix,
        )
    }
}
