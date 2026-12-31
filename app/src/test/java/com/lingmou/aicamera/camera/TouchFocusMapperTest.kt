package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchFocusMapperTest {
    // Active array 0..1000 inclusive on both axes so normalized 0.5 maps exactly to 500.
    private val active = SensorRect(0, 0, 1001, 1001)
    private val point = NormalizedPoint(0.25f, 0.75f)

    @Test
    fun rotationZeroMapsDirectlyAndClampsInsideActiveArray() {
        val mapped = TouchFocusMapper.mapToSensor(point, active, sensorOrientation = 0, displayRotationDegrees = 0, frontFacing = false)
        assertEquals(SensorPoint(250, 750), mapped)
        val outside = TouchFocusMapper.mapToSensor(
            NormalizedPoint(2f, -3f), active, 0, 0, frontFacing = false,
        )
        assertEquals(SensorPoint(1000, 0), outside)
    }

    @Test
    fun rotation90MapsDisplayPointToSensorCorrectly() {
        val mapped = TouchFocusMapper.mapToSensor(point, active, sensorOrientation = 90, displayRotationDegrees = 0, frontFacing = false)
        assertEquals(SensorPoint(750, 750), mapped)
        val center = TouchFocusMapper.mapToSensor(NormalizedPoint(0.5f, 0.5f), active, 90, 0, false)
        assertEquals(SensorPoint(500, 500), center)
    }

    @Test
    fun rotation180And270MapCorrectly() {
        val r180 = TouchFocusMapper.mapToSensor(point, active, 180, 0, frontFacing = false)
        assertEquals(SensorPoint(750, 250), r180)
        val r270 = TouchFocusMapper.mapToSensor(point, active, 270, 0, frontFacing = false)
        assertEquals(SensorPoint(250, 250), r270)
    }

    @Test
    fun displayRotationIsSubtractedForBackCamera() {
        // sensor 90, display 90 -> relative 0 -> direct mapping.
        val mapped = TouchFocusMapper.mapToSensor(point, active, 90, 90, frontFacing = false)
        assertEquals(SensorPoint(250, 750), mapped)
        // Negative normalization: sensor 0, display 270 -> relative 90.
        val mapped2 = TouchFocusMapper.mapToSensor(point, active, 0, 270, frontFacing = false)
        assertEquals(SensorPoint(750, 750), mapped2)
    }

    @Test
    fun frontCameraMirrorsXAfterRotation() {
        // sensor 270, display 0, front: relative 270, then mirror x.
        val mapped = TouchFocusMapper.mapToSensor(point, active, 270, 0, frontFacing = true)
        assertEquals(SensorPoint(750, 250), mapped)
        assertEquals(0, TouchFocusMapper.normalizeDegrees(360))
        assertEquals(270, TouchFocusMapper.normalizeDegrees(-90))
    }

    @Test
    fun sensorOffsetIsRespected() {
        val offsetActive = SensorRect(100, 50, 1101, 1051)
        val mapped = TouchFocusMapper.mapToSensor(point, offsetActive, 0, 0, false)
        assertEquals(SensorPoint(350, 800), mapped)
    }

    @Test
    fun focusRectIsCenteredAndClampedInsideActiveArray() {
        val active2 = SensorRect(0, 0, 1000, 800)
        val rect = TouchFocusMapper.focusRect(SensorPoint(500, 400), active2, fraction = 0.2f)
        assertEquals(200, rect.width)
        assertEquals(160, rect.height)
        assertEquals(400, rect.left)
        assertEquals(320, rect.top)
        assertTrue(rect.left >= active2.left && rect.top >= active2.top)
        assertTrue(rect.right <= active2.right && rect.bottom <= active2.bottom)

        val clamped = TouchFocusMapper.focusRect(SensorPoint(0, 0), active2, fraction = 0.2f)
        assertTrue(clamped.left >= 0 && clamped.top >= 0)
        assertTrue(clamped.width > 0 && clamped.height > 0)
        val clampedBottom = TouchFocusMapper.focusRect(SensorPoint(999, 799), active2, fraction = 0.2f)
        assertTrue(clampedBottom.right <= 1000 && clampedBottom.bottom <= 800)
    }

    @Test
    fun invalidActiveArrayDoesNotCrash() {
        val invalid = SensorRect(0, 0, 0, 0)
        assertEquals(SensorPoint(0, 0), TouchFocusMapper.mapToSensor(point, invalid, 90, 0, false))
        assertEquals(invalid, TouchFocusMapper.focusRect(SensorPoint(0, 0), invalid))
    }
}
