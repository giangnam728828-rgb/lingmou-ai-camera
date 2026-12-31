package com.lingmou.aicamera.camera

import kotlin.math.abs

/**
 * The platform texture transform applied by SurfaceTexture/TextureView to a Camera2 preview buffer.
 *
 * The camera API writes a buffer transform flag (rotation + optional mirror) on the preview stream.
 * SurfaceTexture exposes it through [android.graphics.SurfaceTexture.getTransformMatrix] and
 * TextureView samples the buffer with it automatically; the app must not apply the same rotation or
 * mirror a second time. This class expresses that platform step as an affine mapping from raw
 * buffer pixels to the "platform source" image presented by the SurfaceTexture, together with the
 * platform source dimensions.
 */
data class PlatformTextureTransform(
    val bufferWidth: Int,
    val bufferHeight: Int,
    val sourceWidth: Int,
    val sourceHeight: Int,
    /** Raw buffer pixel -> platform-presented source pixel. */
    val bufferToSource: AffineMatrix,
    /** True when the platform transform contains a reflection (e.g. front preview mirror). */
    val mirrored: Boolean,
    /** True when derived from an actual SurfaceTexture transform matrix, false for the fallback. */
    val fromSurfaceTexture: Boolean,
) {
    fun isCompatibleWith(bufferWidth: Int, bufferHeight: Int): Boolean =
        this.bufferWidth == bufferWidth && this.bufferHeight == bufferHeight
}

/**
 * Parses [android.graphics.SurfaceTexture.getTransformMatrix] and provides the documented expected
 * platform transform used until the real matrix is observed.
 *
 * SurfaceTexture/GLConsumer matrix layout (AOSP frameworks/native GLConsumerUtils.cpp): the 16
 * floats are a column-major GL 4x4 matrix mapping GL texture coordinates (s,t) to buffer sampling
 * coordinates (u,v):
 *
 *     u = m[0] * s + m[4] * t + m[12]
 *     v = m[1] * s + m[5] * t + m[13]
 *
 * GL texture coordinates have (0,0) at bottom-left, while buffer pixels and the platform source
 * pixels are top-left based, so t = 1 - ySource/sourceHeight and v maps to y = v * bufferHeight.
 */
object PlatformTextureTransformParser {
    private const val MIN_DET = 1e-4f

    /**
     * Converts a SurfaceTexture 4x4 transform matrix (column-major) into a raw-buffer ->
     * platform-source pixel affine mapping. Returns null for malformed/degenerate matrices.
     */
    fun fromSurfaceTextureMatrix(
        matrix: FloatArray,
        bufferWidth: Int,
        bufferHeight: Int,
    ): PlatformTextureTransform? {
        if (matrix.size < 16 || bufferWidth <= 0 || bufferHeight <= 0) return null
        val a = matrix[0]
        val b = matrix[4]
        val tx = matrix[12]
        val c = matrix[1]
        val d = matrix[5]
        val ty = matrix[13]
        if (!a.isFinite() || !b.isFinite() || !tx.isFinite() ||
            !c.isFinite() || !d.isFinite() || !ty.isFinite()
        ) {
            return null
        }
        val det = a * d - b * c
        if (!det.isFinite() || abs(det) < MIN_DET) return null

        // A 90/270 degree presentation swaps the buffer axes; a 0/180 degree one does not.
        val swapsAxes = (abs(b) + abs(c)) > (abs(a) + abs(d))
        val sourceW = if (swapsAxes) bufferHeight else bufferWidth
        val sourceH = if (swapsAxes) bufferWidth else bufferHeight

        // source px -> normalized GL texture coords (s, t).
        val sourceToGl = AffineMatrix(
            scaleX = 1f / sourceW,
            skewX = 0f,
            translateX = 0f,
            skewY = 0f,
            scaleY = -1f / sourceH,
            translateY = 1f,
        )
        // GL texture coords -> normalized buffer sampling coords (u, v).
        val sampling = AffineMatrix(a, b, tx, c, d, ty)
        // Normalized sampling coords -> raw buffer pixels.
        val samplingToBuffer = AffineMatrix(
            bufferWidth.toFloat(), 0f, 0f,
            0f, bufferHeight.toFloat(), 0f,
        )
        val sourceToBuffer = sourceToGl.compose(sampling).compose(samplingToBuffer)
        val bufferToSource = sourceToBuffer.inverse() ?: return null
        return PlatformTextureTransform(
            bufferWidth = bufferWidth,
            bufferHeight = bufferHeight,
            sourceWidth = sourceW,
            sourceHeight = sourceH,
            bufferToSource = bufferToSource,
            mirrored = determinant(bufferToSource) < 0f,
            fromSurfaceTexture = true,
        )
    }

    /**
     * Expected platform transform used only as a fallback before the actual SurfaceTexture matrix
     * is observed (or when no SurfaceTexture sample exists yet).
     *
     * Official Camera2/platform rule (AOSP CameraUtils::getRotationTransform +
     * GLConsumer::computeTransformMatrix): both back and front cameras rotate CLOCKWISE by
     * SENSOR_ORIENTATION. For a front camera the horizontal flip (NATIVE_WINDOW_TRANSFORM_FLIP_H) is
     * combined with the rotation flags and applied in buffer space before the rotation, which is
     * equivalent to rotating clockwise by SENSOR_ORIENTATION and then mirroring horizontally in the
     * natural-orientation source image. For 90/270 sensors this differs by 180 degrees from
     * "rotate counter-clockwise by SENSOR_ORIENTATION then mirror", which showed the front preview
     * upside down on vivo X300 Pro (P3-DEVICE-FIX-005).
     *
     * [includeFrontMirror] adds that natural-orientation horizontal mirror; it is true only when
     * the app explicitly requests MIRROR_MODE_AUTO (API 33+) or when the caller wants the desired
     * single selfie mirror for the total transform. On API 30-32 the fallback assumes the platform
     * does NOT mirror and the app applies it until the real matrix is measured.
     */
    fun expected(
        bufferWidth: Int,
        bufferHeight: Int,
        sensorOrientation: Int,
        frontFacing: Boolean,
        includeFrontMirror: Boolean,
    ): PlatformTextureTransform {
        val sensor = PreviewTransformCalculator.normalizeDegrees(sensorOrientation)
        val swaps = sensor % 180 != 0
        val sourceW = if (swaps) bufferHeight else bufferWidth
        val sourceH = if (swaps) bufferWidth else bufferHeight
        // Clockwise by SENSOR_ORIENTATION for both facings; the front flip is applied by the
        // platform before this rotation (AOSP CameraUtils), i.e. mirror after rotation here.
        val rotationDegrees = sensor
        val rotation = PreviewTransformCalculator.clockwiseRotationMatrix(
            bufferWidth, bufferHeight, rotationDegrees,
        )
        val bufferToSource = if (frontFacing && includeFrontMirror) {
            rotation.compose(AffineMatrix(-1f, 0f, sourceW.toFloat(), 0f, 1f, 0f))
        } else {
            rotation
        }
        return PlatformTextureTransform(
            bufferWidth = bufferWidth,
            bufferHeight = bufferHeight,
            sourceWidth = sourceW,
            sourceHeight = sourceH,
            bufferToSource = bufferToSource,
            mirrored = determinant(bufferToSource) < 0f,
            fromSurfaceTexture = false,
        )
    }

    /** Determinant of the 2x2 linear part of [m]; negative means a reflection is present. */
    fun determinant(m: AffineMatrix): Float = m.scaleX * m.scaleY - m.skewX * m.skewY
}

/**
 * Mirror policy for the preview chain (minSdk 30).
 *
 * - API 33+: [android.hardware.camera2.params.OutputConfiguration.setMirrorMode] exists; the engine
 *   requests MIRROR_MODE_AUTO, so the platform transform already contains the front mirror.
 * - API 30-32: no public mirror-mode API and no hidden API/reflection is used. Before the real
 *   SurfaceTexture transform is observed the app assumes the platform does not mirror and applies
 *   the mirror itself; once the actual matrix is parsed, its reflection flag decides and the
 *   correction disappears when the platform already mirrored. The total transform always contains
 *   exactly one mirror, and display/touch share it.
 */
object PreviewMirrorPolicy {
    const val MIRROR_MODE_API_LEVEL = 33

    fun assumePlatformMirrorBeforeObservation(apiLevel: Int, frontFacing: Boolean): Boolean =
        frontFacing && apiLevel >= MIRROR_MODE_API_LEVEL

    fun appMirrorRequired(frontFacing: Boolean, platformMirrored: Boolean): Boolean =
        frontFacing && !platformMirrored
}
