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
 * Complete preview transform chain shared by TextureView rendering and touch focus:
 *
 *   raw Camera2 buffer
 *     -> platformTextureTransform (SurfaceTexture.getTransformMatrix: sensor rotation + mirror)
 *     -> displayTransform (app display rotation compensation, correction, center crop)
 *     -> view (TextureView pixels)
 *
 * TextureView's default draw stretches the platform source image to the view. The app only sets
 * [textureViewMatrix] via TextureView.setTransform(); that matrix is defined in the default view
 * coordinate space and must satisfy:
 *
 *   textureViewMatrix(defaultStretch(platformTextureTransform(buffer))) = bufferToView(buffer)
 *
 * where defaultStretch maps platform source pixels to the view by filling it. The chain therefore
 * does not assume TextureView pre-rotated the buffer: the real platform transform is read from the
 * SurfaceTexture, and if it is missing (e.g. identity or unmirrored on API 30-32), displayTransform
 * carries the missing rotation/mirror so the total result is always the desired official mapping:
 * back and front sensor clockwise by SENSOR_ORIENTATION, front horizontally mirrored exactly once
 * in natural orientation (AOSP platform flip-before-rotate), display rotation compensated, uniform
 * center crop.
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
    /** Dimensions of the image actually presented by the SurfaceTexture platform transform. */
    val platformSourceWidth: Int,
    val platformSourceHeight: Int,
    /** Dimensions of the official natural-orientation source (sensor rotation applied). */
    val desiredSourceWidth: Int,
    val desiredSourceHeight: Int,
    val frontFacing: Boolean,
    val platformMirrored: Boolean,
    val platformFromSurfaceTexture: Boolean,
    val scale: Float,
    /** Official buffer -> natural source transform (desired rotation + single front mirror). */
    val desiredBufferToSource: AffineMatrix,
    /** Actual platform transform from SurfaceTexture (or fallback before observation). */
    val platformBufferToSource: AffineMatrix,
    val platformSourceToBuffer: AffineMatrix,
    /** App display transform: platform source pixels -> view pixels. */
    val displayTransform: AffineMatrix,
    /** Inverse of displayTransform: view pixels -> platform source pixels. */
    val viewToDisplaySource: AffineMatrix,
    /** Final total mapping: raw buffer pixels -> view pixels. Always the desired official mapping. */
    val bufferToView: AffineMatrix,
    /** Inverse of bufferToView: view pixels -> raw buffer pixels (touch focus). */
    val viewToBuffer: AffineMatrix,
    /** Matrix to pass to TextureView.setTransform (default view coordinates -> final view). */
    val textureViewMatrix: AffineMatrix,
) {
    fun bufferToView(point: Point2D): Point2D = bufferToView.map(point)

    fun viewToBuffer(point: Point2D): Point2D = viewToBuffer.map(point)

    /** Maps a view pixel to sensor active-array pixel coordinates through the shared inverse chain. */
    fun viewToSensor(
        viewPoint: Point2D,
        activeArray: SensorRect,
        cropRegion: SensorRect? = null,
    ): SensorPoint? {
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
            cropRegion = cropRegion,
        )
    }

    /** Forward sensor -> view mapping; inverse of [viewToSensor] within rounding. */
    fun sensorToView(
        sensorPoint: SensorPoint,
        activeArray: SensorRect,
        cropRegion: SensorRect? = null,
    ): Point2D? {
        if (!activeArray.isValid) return null
        val region = TouchFocusMapper.clampCropRegion(cropRegion, activeArray)
        val dx = (region.width - 1).coerceAtLeast(1)
        val dy = (region.height - 1).coerceAtLeast(1)
        val nx = ((sensorPoint.x - region.left).toFloat() / dx).coerceIn(0f, 1f)
        val ny = ((sensorPoint.y - region.top).toFloat() / dy).coerceIn(0f, 1f)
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

    /** Display compensation rotation applied on top of the platform source. */
    fun displayCompensationDegrees(displayRotationDegrees: Int): Int =
        normalizeDegrees(-normalizeDegrees(displayRotationDegrees))

    /**
     * Net raw-buffer-to-display clockwise rotation excluding reflections: platform sensor rotation
     * (+sensor clockwise for both back and front, per AOSP CameraUtils; front adds a horizontal
     * mirror in natural orientation) then display compensation.
     */
    @Suppress("UNUSED_PARAMETER")
    fun relativeRotationDegrees(
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
    ): Int {
        val sensor = normalizeDegrees(sensorOrientation)
        val display = normalizeDegrees(displayRotationDegrees)
        return normalizeDegrees(sensor - display)
    }

    /** Clockwise rotation matrix by 0/90/180/270 degrees within a [width] x [height] buffer. */
    fun clockwiseRotationMatrix(width: Int, height: Int, degrees: Int): AffineMatrix {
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
     * Legacy helper kept for callers/tests that only need the official buffer -> natural source
     * transform: clockwise by sensor for both facings; front additionally mirrored once in natural
     * orientation after the rotation (AOSP flip-before-rotate semantics).
     */
    fun bufferToSourceMatrix(
        bufferWidth: Int,
        bufferHeight: Int,
        sensorOrientationDegrees: Int,
        frontFacing: Boolean,
    ): AffineMatrix = PlatformTextureTransformParser.expected(
        bufferWidth = bufferWidth,
        bufferHeight = bufferHeight,
        sensorOrientation = sensorOrientationDegrees,
        frontFacing = frontFacing,
        includeFrontMirror = frontFacing,
    ).bufferToSource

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
     * Builds the full preview transform chain.
     *
     * @param platformTransform actual transform parsed from SurfaceTexture.getTransformMatrix();
     *   null falls back to [PlatformTextureTransformParser.expected].
     * @param assumePlatformFrontMirror fallback only (before the actual matrix is observed): whether
     *   the platform is expected to already contain the front mirror. API 33+ (explicit
     *   MIRROR_MODE_AUTO) passes true; API 30-32 passes false so the app applies the mirror until
     *   the real platform transform is measured (see [PreviewMirrorPolicy]).
     */
    fun compute(
        viewWidth: Int,
        viewHeight: Int,
        bufferWidth: Int,
        bufferHeight: Int,
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
        platformTransform: PlatformTextureTransform? = null,
        assumePlatformFrontMirror: Boolean = false,
    ): PreviewTransform? {
        if (viewWidth <= 0 || viewHeight <= 0 || bufferWidth <= 0 || bufferHeight <= 0) return null
        val sensor = normalizeDegrees(sensorOrientation)
        val display = normalizeDegrees(displayRotationDegrees)

        // Desired official total: sensor rotation per facing + exactly one front mirror.
        val desired = PlatformTextureTransformParser.expected(
            bufferWidth = bufferWidth,
            bufferHeight = bufferHeight,
            sensorOrientation = sensor,
            frontFacing = frontFacing,
            includeFrontMirror = frontFacing,
        )
        // Actual platform transform: measured matrix when available, otherwise documented fallback.
        val platform = platformTransform
            ?.takeIf { it.isCompatibleWith(bufferWidth, bufferHeight) }
            ?: PlatformTextureTransformParser.expected(
                bufferWidth = bufferWidth,
                bufferHeight = bufferHeight,
                sensorOrientation = sensor,
                frontFacing = frontFacing,
                includeFrontMirror = frontFacing && assumePlatformFrontMirror,
            )

        // App display transform from desired natural source to view: -display rotation + center crop.
        val displayComp = displayCompensationDegrees(display)
        val displaySwap = displayComp % 180 != 0
        val desiredW = desired.sourceWidth
        val desiredH = desired.sourceHeight
        val orientedW = if (displaySwap) desiredH else desiredW
        val orientedH = if (displaySwap) desiredW else desiredH
        val scale = maxOf(
            viewWidth.toFloat() / orientedW.toFloat(),
            viewHeight.toFloat() / orientedH.toFloat(),
        )
        val (cosC, sinC) = cosSin(displayComp)
        val toOrigin = AffineMatrix(1f, 0f, -desiredW / 2f, 0f, 1f, -desiredH / 2f)
        val rotateScale = AffineMatrix(
            scaleX = scale * cosC,
            skewX = -scale * sinC,
            translateX = 0f,
            skewY = scale * sinC,
            scaleY = scale * cosC,
            translateY = 0f,
        )
        val toCenter = AffineMatrix(1f, 0f, viewWidth / 2f, 0f, 1f, viewHeight / 2f)
        val desiredSourceToView = toOrigin.compose(rotateScale).compose(toCenter)
        val desiredBufferToView = desired.bufferToSource.compose(desiredSourceToView)

        // Correction/display transform in platform source space: platform source -> buffer -> view.
        val platformSourceToBuffer = platform.bufferToSource.inverse() ?: return null
        val displayTransform = platformSourceToBuffer.compose(desiredBufferToView)
        val viewToDisplaySource = displayTransform.inverse() ?: return null

        // TextureView default draw stretches platform source to fill the view; V maps default view
        // coordinates to final view coordinates so that V(defaultStretch(platform(buffer))) is
        // always desiredBufferToView(buffer).
        val defaultViewToPlatformSource = AffineMatrix(
            scaleX = platform.sourceWidth.toFloat() / viewWidth.toFloat(),
            skewX = 0f,
            translateX = 0f,
            skewY = 0f,
            scaleY = platform.sourceHeight.toFloat() / viewHeight.toFloat(),
            translateY = 0f,
        )
        val textureViewMatrix = defaultViewToPlatformSource.compose(displayTransform)
        val viewToBuffer = desiredBufferToView.inverse() ?: return null

        return PreviewTransform(
            sensorOrientationDegrees = sensor,
            displayRotationDegrees = display,
            displayCompensationDegrees = displayComp,
            relativeRotationDegrees = relativeRotationDegrees(sensor, display, frontFacing),
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            bufferWidth = bufferWidth,
            bufferHeight = bufferHeight,
            platformSourceWidth = platform.sourceWidth,
            platformSourceHeight = platform.sourceHeight,
            desiredSourceWidth = desiredW,
            desiredSourceHeight = desiredH,
            frontFacing = frontFacing,
            platformMirrored = platform.mirrored,
            platformFromSurfaceTexture = platform.fromSurfaceTexture,
            scale = scale,
            desiredBufferToSource = desired.bufferToSource,
            platformBufferToSource = platform.bufferToSource,
            platformSourceToBuffer = platformSourceToBuffer,
            displayTransform = displayTransform,
            viewToDisplaySource = viewToDisplaySource,
            bufferToView = desiredBufferToView,
            viewToBuffer = viewToBuffer,
            textureViewMatrix = textureViewMatrix,
        )
    }
}
