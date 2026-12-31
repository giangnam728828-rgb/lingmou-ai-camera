package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FaceOverlayMapperTest {
    private fun normalizeDeg(degrees: Int): Int {
        val mod = degrees % 360
        return if (mod < 0) mod + 360 else mod
    }

    private fun rotateCw(x: Float, y: Float, w: Int, h: Int, deg: Int): Pair<Float, Float> =
        when (normalizeDeg(deg)) {
            90 -> (h - y) to x
            180 -> (w - x) to (h - y)
            270 -> y to (w - x)
            else -> x to y
        }

    /** Independent reference: optional front mirror, display compensation, uniform center crop. */
    private fun referenceMap(
        rect: NormalizedRect,
        sourceW: Int,
        sourceH: Int,
        viewW: Int,
        viewH: Int,
        display: Int,
        front: Boolean,
    ): NormalizedRect {
        val corners = listOf(
            rect.left * sourceW to rect.top * sourceH,
            rect.right * sourceW to rect.top * sourceH,
            rect.left * sourceW to rect.bottom * sourceH,
            rect.right * sourceW to rect.bottom * sourceH,
        ).map { (sx, sy) ->
            val mx = if (front) sourceW - sx else sx
            val comp = normalizeDeg(-display)
            val (rx, ry) = rotateCw(mx, sy, sourceW, sourceH, comp)
            val (ow, oh) = if (comp % 180 != 0) sourceH to sourceW else sourceW to sourceH
            val scale = maxOf(viewW.toFloat() / ow, viewH.toFloat() / oh)
            val vx = viewW / 2f + scale * (rx - ow / 2f)
            val vy = viewH / 2f + scale * (ry - oh / 2f)
            (vx / viewW).coerceIn(0f, 1f) to (vy / viewH).coerceIn(0f, 1f)
        }
        return NormalizedRect(
            left = corners.minOf { it.first },
            top = corners.minOf { it.second },
            right = corners.maxOf { it.first },
            bottom = corners.maxOf { it.second },
        )
    }

    private fun assertRectNear(expected: NormalizedRect?, actual: NormalizedRect?, delta: Float = 0.002f) {
        assertNotNull(actual)
        assertEquals(expected!!.left, actual!!.left, delta)
        assertEquals(expected.top, actual.top, delta)
        assertEquals(expected.right, actual.right, delta)
        assertEquals(expected.bottom, actual.bottom, delta)
    }

    @Test
    fun frontAndBackAcrossAllDisplayRotationsMatchReferenceTransform() {
        val sourceW = 1080
        val sourceH = 1920
        val face = NormalizedRect(0.1f, 0.2f, 0.3f, 0.4f)
        for (front in listOf(false, true)) {
            for (display in listOf(0, 90, 180, 270)) {
                val viewW = if (display == 90 || display == 270) 1920 else 1080
                val viewH = if (display == 90 || display == 270) 1080 else 1920
                val expected = referenceMap(face, sourceW, sourceH, viewW, viewH, display, front)
                val actual = FaceOverlayMapper.mapSourceToView(
                    face, sourceW, sourceH, viewW, viewH, display, front,
                )
                assertRectNear(expected, actual)
                assertTrue(actual!!.isValid)
            }
        }
    }

    @Test
    fun frontPortraitMirrorsHorizontallyAndBackDoesNot() {
        val face = NormalizedRect(0.1f, 0.2f, 0.3f, 0.4f)
        val back = FaceOverlayMapper.mapSourceToView(face, 1080, 1920, 1080, 1920, 0, false)!!
        assertRectNear(face, back)
        val front = FaceOverlayMapper.mapSourceToView(face, 1080, 1920, 1080, 1920, 0, true)!!
        assertEquals(0.7f, front.left, 0.002f)
        assertEquals(0.9f, front.right, 0.002f)
        assertEquals(0.2f, front.top, 0.002f)
        assertEquals(0.4f, front.bottom, 0.002f)
    }

    @Test
    fun centerCropAndNonPortraitAspectMapFacesConsistently() {
        val sourceW = 1440
        val sourceH = 1080
        val viewW = 1080
        val viewH = 1920
        val face = NormalizedRect(0.35f, 0.30f, 0.55f, 0.50f)
        for (front in listOf(false, true)) {
            val expected = referenceMap(face, sourceW, sourceH, viewW, viewH, 0, front)
            val actual = FaceOverlayMapper.mapSourceToView(face, sourceW, sourceH, viewW, viewH, 0, front)
            assertRectNear(expected, actual, 0.003f)
        }
    }

    @Test
    fun faceRectOutsideCropIsClampedAndInvalidInputsReturnNull() {
        val rect = NormalizedRect(0f, 0f, 0.05f, 0.05f)
        val mapped = FaceOverlayMapper.mapSourceToView(rect, 1440, 1080, 1080, 1920, 0, false)
        assertNotNull(mapped)
        assertTrue(mapped!!.left >= 0f && mapped.top >= 0f)
        assertNull(FaceOverlayMapper.mapSourceToView(NormalizedRect(0.5f, 0.5f, 0.4f, 0.4f), 100, 100, 100, 100, 0, false))
        assertNull(FaceOverlayMapper.mapSourceToView(rect, 0, 100, 100, 100, 0, false))
        assertNull(FaceOverlayMapper.mapSourceToView(rect, 100, 100, 0, 100, 0, false))
    }

    @Test
    fun sourceRectMapsBackToRawBufferForLumaFaceRegion() {
        val rect = NormalizedRect(0.1f, 0.2f, 0.3f, 0.4f)
        // sensor 0: identity
        val s0 = FaceOverlayMapper.mapSourceRectToBufferNormalized(rect, 1080, 1920, 0)!!
        assertRectNear(rect, s0)
        // buffer 1920x1080, sensor 90 -> source 1080x1920; source->buffer rotates CCW 90.
        val s90 = FaceOverlayMapper.mapSourceRectToBufferNormalized(rect, 1920, 1080, 90)!!
        assertEquals(0.2f, s90.left, 0.005f)
        assertEquals(0.7f, s90.top, 0.005f)
        assertEquals(0.4f, s90.right, 0.005f)
        assertEquals(0.9f, s90.bottom, 0.005f)
        assertTrue(abs(s90.width - 0.2f) <= 0.005f)
    }
}
