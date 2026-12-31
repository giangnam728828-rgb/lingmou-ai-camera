package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchFocusMapperTest {
    @Test
    fun bufferCoordinatesMapToActiveArrayPixels() {
        val active = SensorRect(100, 50, 4100, 3050) // width 4000, height 3000
        assertEquals(
            SensorPoint(100, 50),
            TouchFocusMapper.bufferPointToSensor(Point2D(0f, 0f), 1920, 1080, active),
        )
        assertEquals(
            SensorPoint(4099, 3049),
            TouchFocusMapper.bufferPointToSensor(Point2D(1920f, 1080f), 1920, 1080, active),
        )
        assertEquals(
            SensorPoint(2100, 1550),
            TouchFocusMapper.bufferPointToSensor(Point2D(960f, 540f), 1920, 1080, active),
        )
    }

    @Test
    fun outOfRangeBufferPointsClampInsideArray() {
        val active = SensorRect(0, 0, 4000, 3000)
        assertEquals(SensorPoint(0, 0), TouchFocusMapper.bufferPointToSensor(Point2D(-50f, -50f), 1920, 1080, active))
        assertEquals(
            SensorPoint(3999, 2999),
            TouchFocusMapper.bufferPointToSensor(Point2D(5000f, 5000f), 1920, 1080, active),
        )
    }

    @Test
    fun invalidInputsReturnNull() {
        val active = SensorRect(0, 0, 4000, 3000)
        assertNull(TouchFocusMapper.bufferPointToSensor(Point2D(10f, 10f), 0, 1080, active))
        assertNull(TouchFocusMapper.bufferPointToSensor(Point2D(10f, 10f), 1920, -1, active))
        assertNull(TouchFocusMapper.bufferPointToSensor(Point2D(10f, 10f), 1920, 1080, SensorRect(0, 0, 0, 0)))
        assertNull(
            TouchFocusMapper.bufferPointToSensor(
                Point2D(Float.NaN, 10f),
                1920,
                1080,
                active,
            ),
        )
    }

    @Test
    fun focusRectIsCenteredAndClampedInsideActiveArray() {
        val active = SensorRect(0, 0, 1000, 800)
        val rect = TouchFocusMapper.focusRect(SensorPoint(500, 400), active, fraction = 0.2f)
        assertEquals(200, rect.width)
        assertEquals(160, rect.height)
        assertEquals(400, rect.left)
        assertEquals(320, rect.top)
        assertTrue(rect.left >= active.left && rect.top >= active.top)
        assertTrue(rect.right <= active.right && rect.bottom <= active.bottom)

        val clamped = TouchFocusMapper.focusRect(SensorPoint(0, 0), active, fraction = 0.2f)
        assertTrue(clamped.left >= 0 && clamped.top >= 0)
        assertTrue(clamped.width > 0 && clamped.height > 0)
        val clampedBottom = TouchFocusMapper.focusRect(SensorPoint(999, 799), active, fraction = 0.2f)
        assertTrue(clampedBottom.right <= 1000 && clampedBottom.bottom <= 800)
    }

    @Test
    fun invalidActiveArrayReturnsUnchangedRect() {
        val invalid = SensorRect(0, 0, 0, 0)
        assertEquals(invalid, TouchFocusMapper.focusRect(SensorPoint(10, 10), invalid))
    }

    @Test
    fun cropRegionRestrictsMappingToNonFullActiveArrayCrop() {
        val active = SensorRect(0, 0, 4000, 3000)
        val crop = SensorRect(1000, 750, 3000, 2250)
        // Buffer corners/center map inside the crop, not the full active array.
        assertEquals(
            SensorPoint(1000, 750),
            TouchFocusMapper.bufferPointToSensor(Point2D(0f, 0f), 1920, 1080, active, crop),
        )
        assertEquals(
            SensorPoint(2999, 2249),
            TouchFocusMapper.bufferPointToSensor(Point2D(1920f, 1080f), 1920, 1080, active, crop),
        )
        assertEquals(
            SensorPoint(2000, 1500),
            TouchFocusMapper.bufferPointToSensor(Point2D(960f, 540f), 1920, 1080, active, crop),
        )
        // Full-array mapping differs at the corner.
        assertEquals(
            SensorPoint(0, 0),
            TouchFocusMapper.bufferPointToSensor(Point2D(0f, 0f), 1920, 1080, active, null),
        )
    }

    @Test
    fun clampCropRegionFallsBackAndClampsInsideActiveArray() {
        val active = SensorRect(100, 50, 4100, 3050)
        assertEquals(active, TouchFocusMapper.clampCropRegion(null, active))
        assertEquals(active, TouchFocusMapper.clampCropRegion(SensorRect(0, 0, 0, 0), active))
        assertEquals(
            SensorRect(1000, 750, 3000, 2250),
            TouchFocusMapper.clampCropRegion(SensorRect(1000, 750, 3000, 2250), active),
        )
        assertEquals(
            active,
            TouchFocusMapper.clampCropRegion(SensorRect(-500, -500, 9000, 9000), active),
        )
        assertEquals(
            SensorRect(100, 50, 500, 400),
            TouchFocusMapper.clampCropRegion(SensorRect(-100, -100, 500, 400), active),
        )
    }
}
