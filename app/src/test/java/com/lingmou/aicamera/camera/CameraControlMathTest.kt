package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraControlMathTest {
    @Test
    fun exposureIndexClampsAndMapsToEvFromDeviceCapability() {
        val cap = EvCapability(minIndex = -40, maxIndex = 40, step = 0.1f)
        assertEquals(-40, ExposureMath.clampIndex(-100, cap))
        assertEquals(40, ExposureMath.clampIndex(100, cap))
        assertEquals(20, ExposureMath.clampIndex(20, cap))
        assertEquals(4.0f, ExposureMath.evFor(40, cap), 0.0001f)
        assertEquals(-1.5f, ExposureMath.evFor(-15, cap), 0.0001f)
        assertEquals(0.0f, ExposureMath.evFor(0, cap), 0.0001f)
    }

    @Test
    fun exposureNearestIndexUsesStepAndRange() {
        val cap = EvCapability(minIndex = -40, maxIndex = 40, step = 0.1f)
        assertEquals(20, ExposureMath.nearestIndex(2.0f, cap))
        assertEquals(-10, ExposureMath.nearestIndex(-1.04f, cap))
        assertEquals(40, ExposureMath.nearestIndex(99f, cap))
        assertEquals(-40, ExposureMath.nearestIndex(-99f, cap))
        assertEquals("+2.0", ExposureMath.formatEv(2.0f))
        assertEquals("+1.5", ExposureMath.formatEv(1.5f))
        assertEquals("-0.5", ExposureMath.formatEv(-0.5f))
        // Zero step never divides by zero.
        assertEquals(0, ExposureMath.nearestIndex(1.0f, EvCapability(0, 0, 0f)))
    }

    @Test
    fun zoomRatioClampsToDeviceRangeAndRejectsInvalidValues() {
        assertEquals(1.0f, ZoomMath.clampRatio(1.0f, 0.67f, 10f), 0.0001f)
        assertEquals(0.67f, ZoomMath.clampRatio(0.1f, 0.67f, 10f), 0.0001f)
        assertEquals(10f, ZoomMath.clampRatio(50f, 0.67f, 10f), 0.0001f)
        assertEquals(1f, ZoomMath.clampRatio(Float.NaN, 0.67f, 10f), 0.0001f)
        assertEquals(1f, ZoomMath.clampRatio(2f, 2f, 1f), 0.0001f)
    }

    @Test
    fun cropRegionForZoomStaysInsideActiveArray() {
        val active = SensorRect(8, 16, 4008, 3016) // width 4000, height 3000
        val one = ZoomMath.cropRectForZoom(active, 1f, 10f)
        assertEquals(active, one)

        val two = ZoomMath.cropRectForZoom(active, 2f, 10f)
        assertEquals(2000, two.width)
        assertEquals(1500, two.height)
        assertEquals(1008, two.left)
        assertEquals(766 + 1, two.top + 1) // rounded center: (3016-16-1500)/2 = 750 -> top 766
        assertTrue(two.left >= active.left && two.top >= active.top)
        assertTrue(two.right <= active.right && two.bottom <= active.bottom)

        // Ratio below 1 cannot widen beyond active array when using crop fallback.
        assertEquals(active, ZoomMath.cropRectForZoom(active, 0.5f, 10f))
        // Capped by max digital zoom.
        val capped = ZoomMath.cropRectForZoom(active, 99f, 4f)
        assertEquals(1000, capped.width)
        assertEquals(750, capped.height)
        assertTrue(capped.left >= active.left && capped.right <= active.right)
        assertTrue(capped.top >= active.top && capped.bottom <= active.bottom)
    }

    @Test
    fun zoomCapabilityFromPrefersZoomRatioKeyAndFallsBackToCropArray() {
        val active = SensorRect(0, 0, 4000, 3000)
        val keyZoom = ZoomMath.zoomCapabilityFrom(
            zoomRatioMin = 0.67f,
            zoomRatioMax = 10f,
            supportsZoomRatioKey = true,
            maxDigitalZoom = 8f,
            activeArray = active,
        )
        assertNotNull(keyZoom)
        assertEquals(0.67f, keyZoom?.minRatio ?: 0f, 0.0001f)
        assertEquals(10f, keyZoom?.maxRatio ?: 0f, 0.0001f)
        assertTrue(keyZoom?.useZoomRatioKey == true)

        val cropZoom = ZoomMath.zoomCapabilityFrom(
            zoomRatioMin = null,
            zoomRatioMax = null,
            supportsZoomRatioKey = false,
            maxDigitalZoom = 4f,
            activeArray = active,
        )
        assertNotNull(cropZoom)
        assertEquals(1f, cropZoom?.minRatio ?: 0f, 0.0001f)
        assertEquals(4f, cropZoom?.maxRatio ?: 0f, 0.0001f)
        assertEquals(false, cropZoom?.useZoomRatioKey)

        assertNull(ZoomMath.zoomCapabilityFrom(null, null, false, 1f, active))
    }
}
