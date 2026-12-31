package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class LumaExtractorTest {
    @Test
    fun extractRespectsRowStrideAndPixelStride() {
        val width = 3; val height = 2; val rowStride = 5; val pixelStride = 1
        val raw = ByteArray(rowStride * height) { 0 }
        val values = intArrayOf(10, 20, 30, 40, 50, 60)
        values.forEachIndexed { index, v -> raw[(index / width) * rowStride + (index % width) * pixelStride] = v.toByte() }
        val frame = LumaExtractor.extractOriented(
            ByteBuffer.wrap(raw), width, height, rowStride, pixelStride, sensorOrientation = 0, maxLongEdge = 100,
        )
        assertEquals(3, frame.width)
        assertEquals(2, frame.height)
        assertEquals(10, frame.at(0, 0))
        assertEquals(30, frame.at(2, 0))
        assertEquals(40, frame.at(0, 1))
        assertEquals(60, frame.at(2, 1))
    }

    @Test
    fun extractRotatesClockwiseIntoNaturalSourceOrientation() {
        // raw 2 wide x 3 tall: values row-major 1..6
        val raw = byteArrayOf(1, 2, 3, 4, 5, 6)
        val frame = LumaExtractor.extractOriented(
            ByteBuffer.wrap(raw), 2, 3, 2, 1, sensorOrientation = 90, maxLongEdge = 100,
        )
        // sensor 90 -> source 3x2; source(x,y) = raw(y, H-1-x)
        assertEquals(3, frame.width)
        assertEquals(2, frame.height)
        assertEquals(5, frame.at(0, 0))
        assertEquals(6, frame.at(0, 1))
        assertEquals(3, frame.at(1, 0))
        assertEquals(1, frame.at(2, 0))
        assertEquals(2, frame.at(2, 1))
    }

    @Test
    fun viewTransformerMirrorsFrontAndKeepsBackOrientation() {
        val w = 60; val h = 40
        // source left half dark, right half bright
        val values = IntArray(w * h) { i -> if (i % w < w / 2) 30 else 220 }
        val source = LumaFrame.fromInts(w, h, values)
        val back = LumaViewTransformer.toViewOrientation(source, frontFacing = false, displayRotationDegrees = 0, viewWidth = w, viewHeight = h)!!
        assertTrue(back.atNormalized(0.2f, 0.5f) < 80)
        assertTrue(back.atNormalized(0.8f, 0.5f) > 170)
        val front = LumaViewTransformer.toViewOrientation(source, frontFacing = true, displayRotationDegrees = 0, viewWidth = w, viewHeight = h)!!
        assertTrue(front.atNormalized(0.2f, 0.5f) > 170)
        assertTrue(front.atNormalized(0.8f, 0.5f) < 80)
        // Display rotation 90 swaps view axes; transformed frame follows view dimensions.
        val rotated = LumaViewTransformer.toViewOrientation(source, frontFacing = false, displayRotationDegrees = 90, viewWidth = h, viewHeight = w)!!
        assertEquals(40, rotated.width)
        assertEquals(60, rotated.height)
        assertNotNull(rotated)
    }
}
