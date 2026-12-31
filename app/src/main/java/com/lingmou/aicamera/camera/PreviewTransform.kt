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
 * Platform behavior (Android Camera2 + TextureView, official Camera preview documentation):
 * - Surface/TextureView apply the camera transform carried by the stream and align the raw buffer
 *   with the device's natural orientation ("source", dimensions sourceWidth x sourceHeight,
 *   swapped vs raw buffer when sensorOrientation is 90/270):
 *   - Back camera: rotate buffer CLOCKWISE by SENSOR_ORIENTATION.
 *   - Front camera: rotate buffer COUNTER-CLOCKWISE by SENSOR_ORIENTATION (equivalently clockwise
 *     by 360 - SENSOR_ORIENTATION; e.g. 270 -> 90 clockwise).
 *   The app must not apply the sensor rotation again.
 * - Camera2 OutputConfiguration defaults to MIRROR_MODE_AUTO: for a front-facing camera the camera
 *   transform additionally mirrors the source horizontally in natural orientation (after the sensor
 *   rotation). SurfaceView/TextureView apply this automatically via the SurfaceTexture transform.
 *   The platform mirror is counted exactly once; the app must not mirror front preview again.
 * - TextureView does NOT compensate for Display Rotation or aspect ratio. The app rotates the
 *   source by -displayRotation degrees (display compensation) around the view center and applies a
 *   uniform center-crop scale. Mirroring already lives in the source, so the app's display transform
 *   is identical for front and back.
 * - Default TextureView stretches the source to fill the view; [textureViewMatrix] corrects that
 *   with a uniform center-crop scale/rotation.
 *
 * Coordinate spaces:
 * - buffer: raw camera buffer pixels (bufferWidth x bufferHeight, sensor orientation).
 * - source: platform-aligned pixels in natural orientation (sourceWidth x sourceHeight); already
 *   horizontally mirrored for front cameras.
 * - view: TextureView pixels after app scale/rotation.
 *
 * Forward: view = sourceToView(source(buffer)).
 * Inverse (touch focus): view -> source (viewToSource) -> buffer (inverse of bufferToSource,
 * including the platform front mirror) -> sensor active array.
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

    /**
     * Net raw-buffer-to-display clockwise rotation excluding reflections: platform sensor rotation
     * (+sensor clockwise for back, -sensor i.e. counter-clockwise for front, per official Camera2
     * preview rules) followed by display compensation (-display). The front horizontal mirror is a
     * reflection handled separately in [bufferToSourceMatrix].
     */
    fun relativeRotationDegrees(
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
    ): Int {
        val sensor = normalizeDegrees(sensorOrientation)
        val display = normalizeDegrees(displayRotationDegrees)
        val platformRotation = if (frontFacing) normalizeDegrees(-sensor) else sensor
        return normalizeDegrees(platformRotation - display)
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

    /** Clockwise rotation matrix by 0/90/180/270 degrees within a [width] x [height] buffer. */
    private fun clockwiseRotationMatrix(width: Int, height: Int, degrees: Int): AffineMatrix {
        return when (normalizeDegrees(degrees)) {
            90 -> AffineMatrix(
                scaleX = 0f,
                skewX = -1f,
                translateX = height.toFloat(),
                skewY = 1f,
                scaleY = 0f,
                translateY = 0f,
            )
            180 -> AffineMatrix(
                scaleX = -1f,
                skewX = 0f,
                translateX = width.toFloat(),
                skewY = 0f,
                scaleY = -1f,
                translateY = height.toFloat(),
            )
            270 -> AffineMatrix(
                scaleX = 0f,
                skewX = 1f,
                translateX = 0f,
                skewY = -1f,
                scaleY = 0f,
                translateY = width.toFloat(),
            )
            else -> AffineMatrix(1f, 0f, 0f, 0f, 1f, 0f)
        }
    }

    /**
     * Platform transform that maps raw buffer pixels to natural-orientation source pixels:
     * - Back camera: clockwise rotation by sensorOrientation.
     * - Front camera: counter-clockwise rotation by sensorOrientation (clockwise by
     *   360 - sensorOrientation; 270 -> clockwise 90), then (MIRROR_MODE_AUTO) a horizontal mirror
     *   in natural orientation (x -> sourceWidth - x). The mirror is applied exactly once.
     */
    fun bufferToSourceMatrix(
        bufferWidth: Int,
        bufferHeight: Int,
        sensorOrientationDegrees: Int,
        frontFacing: Boolean,
    ): AffineMatrix {
        val sensor = normalizeDegrees(sensorOrientationDegrees)
        val sourceW = if (sensor % 180 != 0) bufferHeight else bufferWidth
        // Official rule: back = clockwise by sensor; front = counter-clockwise by sensor.
        val platformRotationDegrees = if (frontFacing) normalizeDegrees(-sensor) else sensor
        val rotation = clockwiseRotationMatrix(bufferWidth, bufferHeight, platformRotationDegrees)
        if (!frontFacing) return rotation
        // Mirror in natural-orientation source space, after the platform sensor rotation.
        val horizontalMirror = AffineMatrix(-1f, 0f, sourceW.toFloat(), 0f, 1f, 0f)
        return rotation.compose(horizontalMirror)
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
        // No app-side mirror: the platform camera transform already mirrors front preview.
        val toOrigin = AffineMatrix(1f, 0f, -sourceW / 2f, 0f, 1f, -sourceH / 2f)
        val rotateScale = AffineMatrix(
            scaleX = scale * cosC,
            skewX = -scale * sinC,
            translateX = 0f,
            skewY = scale * sinC,
            scaleY = scale * cosC,
            translateY = 0f,
        )
        val toCenter = AffineMatrix(1f, 0f, viewWidth / 2f, 0f, 1f, viewHeight / 2f)
        val sourceToView = toOrigin.compose(rotateScale).compose(toCenter)
        val viewToSource = sourceToView.inverse() ?: return null

        val bufferToSource = bufferToSourceMatrix(bufferWidth, bufferHeight, sensor, frontFacing)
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
