package com.lingmou.aicamera.ai

import com.lingmou.aicamera.camera.PreviewTransformCalculator
import java.nio.ByteBuffer

/** Small grayscale grid (0..255 stored as unsigned bytes), row-major, top-left origin. */
class LumaFrame(
    val width: Int,
    val height: Int,
    private val data: ByteArray,
) {
    init {
        require(width > 0 && height > 0)
        require(data.size == width * height)
    }

    fun at(x: Int, y: Int): Int = data[y * width + x].toInt() and 0xFF

    fun atNormalized(nx: Float, ny: Float): Int {
        val x = (nx.coerceIn(0f, 0.9999f) * width).toInt()
        val y = (ny.coerceIn(0f, 0.9999f) * height).toInt()
        return at(x, y)
    }

    companion object {
        fun fromInts(width: Int, height: Int, values: IntArray): LumaFrame {
            require(values.size == width * height)
            val bytes = ByteArray(values.size) { (values[it].coerceIn(0, 255)).toByte() }
            return LumaFrame(width, height, bytes)
        }
    }
}

/**
 * Extracts a small luma grid from a Camera2 YUV_420_888 Y plane, rotating it clockwise into the
 * sensor's natural (upright, unmirrored) source orientation. The full-size plane is never copied
 * into a Bitmap or retained; only the subsampled grid is kept for the current inference.
 */
object LumaExtractor {
    fun extractOriented(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        sensorOrientation: Int,
        maxLongEdge: Int = 320,
    ): LumaFrame {
        require(width > 0 && height > 0 && rowStride > 0 && pixelStride > 0)
        val s = PreviewTransformCalculator.normalizeDegrees(sensorOrientation)
        val swap = s % 180 != 0
        val sourceW = if (swap) height else width
        val sourceH = if (swap) width else height
        val step = maxOf(1, (maxOf(sourceW, sourceH) + maxLongEdge - 1) / maxLongEdge)
        val outW = (sourceW + step - 1) / step
        val outH = (sourceH + step - 1) / step
        val out = ByteArray(outW * outH)
        val dup = buffer.duplicate()
        val limit = dup.limit()
        for (oy in 0 until outH) {
            val sy = (oy * step + step / 2).coerceAtMost(sourceH - 1)
            for (ox in 0 until outW) {
                val sx = (ox * step + step / 2).coerceAtMost(sourceW - 1)
                val rawX: Int
                val rawY: Int
                when (s) {
                    90 -> {
                        rawX = sy
                        rawY = height - 1 - sx
                    }
                    180 -> {
                        rawX = width - 1 - sx
                        rawY = height - 1 - sy
                    }
                    270 -> {
                        rawX = width - 1 - sy
                        rawY = sx
                    }
                    else -> {
                        rawX = sx
                        rawY = sy
                    }
                }
                val index = rawY * rowStride + rawX * pixelStride
                val value = if (index in 0 until limit) dup.get(index).toInt() and 0xFF else 0
                out[oy * outW + ox] = value.toByte()
            }
        }
        return LumaFrame(outW, outH, out)
    }
}

/**
 * Warps the natural-orientation luma grid into the current preview view orientation (front mirror,
 * display rotation, center crop) so light quadrants, saliency and horizon angles are expressed in
 * screen coordinates. Reuses the P3-verified [PreviewTransformCalculator] chain.
 */
object LumaViewTransformer {
    fun toViewOrientation(
        source: LumaFrame,
        frontFacing: Boolean,
        displayRotationDegrees: Int,
        viewWidth: Int,
        viewHeight: Int,
        maxLongEdge: Int = 220,
    ): LumaFrame? {
        if (viewWidth <= 0 || viewHeight <= 0) return null
        val transform = PreviewTransformCalculator.compute(
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            bufferWidth = source.width,
            bufferHeight = source.height,
            sensorOrientation = 0,
            displayRotationDegrees = displayRotationDegrees,
            frontFacing = frontFacing,
            platformTransform = null,
            assumePlatformFrontMirror = true,
        ) ?: return null
        val longEdge = maxOf(viewWidth, viewHeight)
        val outW = maxOf(1, (viewWidth.toLong() * minOf(maxLongEdge, longEdge) / longEdge).toInt())
        val outH = maxOf(1, (viewHeight.toLong() * minOf(maxLongEdge, longEdge) / longEdge).toInt())
        val out = ByteArray(outW * outH)
        for (oy in 0 until outH) {
            val vy = (oy + 0.5f) * viewHeight / outH
            for (ox in 0 until outW) {
                val vx = (ox + 0.5f) * viewWidth / outW
                val sp = transform.viewToBuffer(com.lingmou.aicamera.camera.Point2D(vx, vy))
                val sx = sp.x.toInt().coerceIn(0, source.width - 1)
                val sy = sp.y.toInt().coerceIn(0, source.height - 1)
                out[oy * outW + ox] = source.at(sx, sy).toByte()
            }
        }
        return LumaFrame(outW, outH, out)
    }
}
