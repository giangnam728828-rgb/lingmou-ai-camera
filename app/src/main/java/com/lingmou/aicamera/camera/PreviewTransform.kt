package com.lingmou.aicamera.camera

import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class Point2D(val x: Float, val y: Float)

/** Pure affine matrix using Android/graphics Matrix layout [[scaleX, skewX, translateX], [skewY, scaleY, translateY]]. */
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
 * One shared preview transform used by both TextureView rendering and touch-to-sensor mapping.
 *
 * Coordinates:
 * - buffer space: raw camera preview buffer pixels (0..bufferWidth, 0..bufferHeight), sensor landscape orientation.
 * - view space: TextureView pixels after rotation, optional front mirror, uniform scale and center crop.
 */
data class PreviewTransform(
    val relativeRotationDegrees: Int,
    val viewWidth: Int,
    val viewHeight: Int,
    val bufferWidth: Int,
    val bufferHeight: Int,
    val frontFacing: Boolean,
    val scale: Float,
    val bufferToView: AffineMatrix,
    val viewToBuffer: AffineMatrix,
    val textureViewMatrix: AffineMatrix,
) {
    fun bufferToView(point: Point2D): Point2D = bufferToView.map(point)

    fun viewToBuffer(point: Point2D): Point2D = viewToBuffer.map(point)

    /** Maps a view pixel to sensor active-array pixel coordinates by inverting the display transform. */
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

    /** Forward mapping sensor active-array pixel -> view pixel; inverse of viewToSensor (within rounding). */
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

    /**
     * Rotation applied to the raw sensor buffer to appear upright in the current display orientation.
     * Back camera subtracts display rotation; front camera adds it (mirrored sensor).
     */
    fun relativeRotationDegrees(
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
    ): Int {
        val sensor = normalizeDegrees(sensorOrientation)
        val display = normalizeDegrees(displayRotationDegrees)
        return normalizeDegrees(if (frontFacing) sensor + display else sensor - display)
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
        val rotation = relativeRotationDegrees(sensorOrientation, displayRotationDegrees, frontFacing)
        val cosR: Float
        val sinR: Float
        when (rotation) {
            0 -> {
                cosR = 1f
                sinR = 0f
            }
            90 -> {
                cosR = 0f
                sinR = 1f
            }
            180 -> {
                cosR = -1f
                sinR = 0f
            }
            270 -> {
                cosR = 0f
                sinR = -1f
            }
            else -> {
                val rad = Math.toRadians(rotation.toDouble())
                cosR = cos(rad).toFloat()
                sinR = sin(rad).toFloat()
            }
        }
        val swapped = rotation % 180 != 0
        val orientedW = if (swapped) bufferHeight.toFloat() else bufferWidth.toFloat()
        val orientedH = if (swapped) bufferWidth.toFloat() else bufferHeight.toFloat()
        val scale = maxOf(viewWidth.toFloat() / orientedW, viewHeight.toFloat() / orientedH)
        val mirror = if (frontFacing) -1f else 1f

        // buffer pixel -> view pixel: center, rotate, mirror (front), scale, translate to view center.
        val a = scale * mirror * cosR
        val b = -scale * mirror * sinR
        val c = scale * sinR
        val d = scale * cosR
        val tx = viewWidth / 2f + scale * mirror * (-cosR * bufferWidth / 2f + sinR * bufferHeight / 2f)
        val ty = viewHeight / 2f + scale * (-sinR * bufferWidth / 2f - cosR * bufferHeight / 2f)
        val bufferToView = AffineMatrix(a, b, tx, c, d, ty)
        val viewToBuffer = bufferToView.inverse() ?: return null

        // TextureView.setTransform operates on the view-space content that was initially stretched to
        // fill the view. Compose bufferToView with the inverse of that default stretch:
        // p_default = (x / bufferW * viewW, y / bufferH * viewH).
        val rx = bufferWidth.toFloat() / viewWidth.toFloat()
        val ry = bufferHeight.toFloat() / viewHeight.toFloat()
        val textureViewMatrix = AffineMatrix(
            scaleX = a * rx,
            skewX = b * ry,
            translateX = tx,
            skewY = c * rx,
            scaleY = d * ry,
            translateY = ty,
        )
        return PreviewTransform(
            relativeRotationDegrees = rotation,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            bufferWidth = bufferWidth,
            bufferHeight = bufferHeight,
            frontFacing = frontFacing,
            scale = scale,
            bufferToView = bufferToView,
            viewToBuffer = viewToBuffer,
            textureViewMatrix = textureViewMatrix,
        )
    }
}
