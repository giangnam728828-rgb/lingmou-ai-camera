package com.lingmou.aicamera.ai

import com.lingmou.aicamera.camera.PlatformTextureTransformParser
import com.lingmou.aicamera.camera.Point2D
import com.lingmou.aicamera.camera.PreviewTransformCalculator

/**
 * Maps face rectangles from the upright camera source image (unmirrored, sensor rotation applied by
 * ML Kit's InputImage rotation) into preview view coordinates. This intentionally reuses the
 * P3-verified PreviewTransformCalculator chain for mirroring, display rotation and center crop
 * instead of re-deriving front-camera geometry.
 */
object FaceOverlayMapper {
    fun mapSourceToView(
        sourceRect: NormalizedRect,
        sourceWidth: Int,
        sourceHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
    ): NormalizedRect? {
        if (!sourceRect.isValid || sourceWidth <= 0 || sourceHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) {
            return null
        }
        val transform = PreviewTransformCalculator.compute(
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            bufferWidth = sourceWidth,
            bufferHeight = sourceHeight,
            sensorOrientation = 0,
            displayRotationDegrees = displayRotationDegrees,
            frontFacing = frontFacing,
            platformTransform = null,
            assumePlatformFrontMirror = true,
        ) ?: return null
        val corners = listOf(
            Point2D(sourceRect.left * sourceWidth, sourceRect.top * sourceHeight),
            Point2D(sourceRect.right * sourceWidth, sourceRect.top * sourceHeight),
            Point2D(sourceRect.left * sourceWidth, sourceRect.bottom * sourceHeight),
            Point2D(sourceRect.right * sourceWidth, sourceRect.bottom * sourceHeight),
        ).map { transform.bufferToView(it) }
        val left = corners.minOf { it.x } / viewWidth
        val right = corners.maxOf { it.x } / viewWidth
        val top = corners.minOf { it.y } / viewHeight
        val bottom = corners.maxOf { it.y } / viewHeight
        return NormalizedRect(left, top, right, bottom).clamped()
    }

    fun mapSourceFacesToView(
        faces: List<NormalizedRect>,
        sourceWidth: Int,
        sourceHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
        displayRotationDegrees: Int,
        frontFacing: Boolean,
    ): List<NormalizedRect> = faces.mapNotNull {
        mapSourceToView(it, sourceWidth, sourceHeight, viewWidth, viewHeight, displayRotationDegrees, frontFacing)
    }

    /**
     * Maps a source-normalized rectangle back to raw analysis buffer normalized coordinates for
     * luma/face region checks (analysis YUV keeps raw sensor orientation, not mirrored).
     */
    fun mapSourceRectToBufferNormalized(
        sourceRect: NormalizedRect,
        bufferWidth: Int,
        bufferHeight: Int,
        sensorOrientation: Int,
    ): NormalizedRect? {
        if (!sourceRect.isValid || bufferWidth <= 0 || bufferHeight <= 0) return null
        val expected = PlatformTextureTransformParser.expected(
            bufferWidth = bufferWidth,
            bufferHeight = bufferHeight,
            sensorOrientation = sensorOrientation,
            frontFacing = false,
            includeFrontMirror = false,
        )
        val sourceToBuffer = expected.bufferToSource.inverse() ?: return null
        val sourceW = expected.sourceWidth.toFloat()
        val sourceH = expected.sourceHeight.toFloat()
        val points = listOf(
            Point2D(sourceRect.left * sourceW, sourceRect.top * sourceH),
            Point2D(sourceRect.right * sourceW, sourceRect.top * sourceH),
            Point2D(sourceRect.left * sourceW, sourceRect.bottom * sourceH),
            Point2D(sourceRect.right * sourceW, sourceRect.bottom * sourceH),
        ).map { sourceToBuffer.map(it) }
        val left = points.minOf { it.x } / bufferWidth
        val right = points.maxOf { it.x } / bufferWidth
        val top = points.minOf { it.y } / bufferHeight
        val bottom = points.maxOf { it.y } / bufferHeight
        return NormalizedRect(left, top, right, bottom).clamped()
    }
}
