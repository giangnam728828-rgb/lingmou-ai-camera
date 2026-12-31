package com.lingmou.aicamera.camera

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewTransformTest {
    private val bufferW = 1920
    private val bufferH = 1080

    private fun assertNear(expected: Float, actual: Float, delta: Float = 0.05f) {
        assertTrue("expected $expected but was $actual", abs(expected - actual) <= delta)
    }

    private fun assertPointNear(expected: Point2D, actual: Point2D, delta: Float = 0.05f) {
        assertNear(expected.x, actual.x, delta)
        assertNear(expected.y, actual.y, delta)
    }

    private fun assertUniformScale(t: PreviewTransform, sourceW: Float, sourceH: Float) {
        val origin = Point2D(t.sourceWidth / 2f, t.sourceHeight / 2f)
        val right = t.sourceToView.map(Point2D(origin.x + sourceW, origin.y))
        val down = t.sourceToView.map(Point2D(origin.x, origin.y + sourceH))
        val mappedOrigin = t.sourceToView.map(origin)
        val lenX = hypot(right.x - mappedOrigin.x, right.y - mappedOrigin.y)
        val lenY = hypot(down.x - mappedOrigin.x, down.y - mappedOrigin.y)
        // Same scale on both axes = no non-uniform stretch.
        assertNear(lenX / sourceW, lenY / sourceH, 0.001f)
    }

    // ---------------------------------------------------------------------------------------------
    // Source dimensions, display compensation, relative rotation
    // ---------------------------------------------------------------------------------------------

    @Test
    fun platformSourceDimensionsSwapForSensor90And270Only() {
        assertEquals(1080 to 1920, PreviewTransformCalculator.sourceSize(1920, 1080, 90))
        assertEquals(1080 to 1920, PreviewTransformCalculator.sourceSize(1920, 1080, 270))
        assertEquals(1920 to 1080, PreviewTransformCalculator.sourceSize(1920, 1080, 0))
        assertEquals(1920 to 1080, PreviewTransformCalculator.sourceSize(1920, 1080, 180))
        // 4:3 still follows sensor orientation.
        assertEquals(3000 to 4000, PreviewTransformCalculator.sourceSize(4000, 3000, 90))
    }

    @Test
    fun displayCompensationIsCounterClockwiseDisplayRotation() {
        assertEquals(0, PreviewTransformCalculator.displayCompensationDegrees(0))
        assertEquals(270, PreviewTransformCalculator.displayCompensationDegrees(90))
        assertEquals(180, PreviewTransformCalculator.displayCompensationDegrees(180))
        assertEquals(90, PreviewTransformCalculator.displayCompensationDegrees(270))
        assertEquals(0, PreviewTransformCalculator.normalizeDegrees(-360))
        assertEquals(270, PreviewTransformCalculator.normalizeDegrees(-90))
    }

    @Test
    fun relativeRotationCoversBackAndFrontForAllDisplayOrientations() {
        // Back sensor 90: total raw-to-view rotation = sensor - display.
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(90, 0, false))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(90, 90, false))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(90, 180, false))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(90, 270, false))
        // Front sensor 270: platform handles sensor rotation, display compensation is still -display.
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(270, 0, true))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(270, 90, true))
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(270, 180, true))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(270, 270, true))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(-90, 0, false))
    }

    // ---------------------------------------------------------------------------------------------
    // Back camera portrait/natural: no extra sensor rotation (fixes real-device landscape bug)
    // ---------------------------------------------------------------------------------------------

    @Test
    fun backCameraPortraitNaturalOrientationUsesIdentityTransform() {
        val t = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        assertEquals(1080, t.sourceWidth)
        assertEquals(1920, t.sourceHeight)
        assertEquals(0, t.displayCompensationDegrees)
        assertNear(1f, t.scale)
        // Platform already rotated buffers to portrait source; TextureView matrix must be identity.
        val values = t.textureViewMatrix.toAndroidMatrixValues()
        assertNear(1f, values[0]); assertNear(0f, values[1]); assertNear(0f, values[2])
        assertNear(0f, values[3]); assertNear(1f, values[4]); assertNear(0f, values[5])
        // Source corners -> view corners directly.
        assertPointNear(Point2D(0f, 0f), t.sourceToView.map(Point2D(0f, 0f)))
        assertPointNear(Point2D(1080f, 1920f), t.sourceToView.map(Point2D(1080f, 1920f)))
        // Raw buffer corners follow the platform's clockwise sensor rotation (90).
        assertPointNear(Point2D(1080f, 0f), t.bufferToView(Point2D(0f, 0f)))
        assertPointNear(Point2D(0f, 1920f), t.bufferToView(Point2D(1920f, 1080f)))
        assertPointNear(Point2D(540f, 960f), t.bufferToView(Point2D(960f, 540f)))
    }

    @Test
    fun backCameraDisplayRotationsCompensateDisplayOnly() {
        // Display rotation 90 -> landscape view 1920x1080; displayComp 270 = 90 CCW.
        val landscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertEquals(270, landscape.displayCompensationDegrees)
        assertNear(1f, landscape.scale)
        assertPointNear(Point2D(0f, 1080f), landscape.sourceToView.map(Point2D(0f, 0f)))
        assertPointNear(Point2D(0f, 0f), landscape.sourceToView.map(Point2D(1080f, 0f)))
        assertPointNear(Point2D(1920f, 1080f), landscape.sourceToView.map(Point2D(0f, 1920f)))
        assertPointNear(Point2D(1920f, 0f), landscape.sourceToView.map(Point2D(1080f, 1920f)))
        assertPointNear(Point2D(960f, 540f), landscape.sourceToView.map(Point2D(540f, 960f)))

        // Display rotation 180: source rotated 180.
        val inverted = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 180, false)!!
        assertEquals(180, inverted.displayCompensationDegrees)
        assertPointNear(Point2D(1080f, 1920f), inverted.sourceToView.map(Point2D(0f, 0f)))
        assertPointNear(Point2D(0f, 0f), inverted.sourceToView.map(Point2D(1080f, 1920f)))

        // Display rotation 270 -> landscape view; displayComp 90 = 90 CW.
        val landscape270 = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 270, false)!!
        assertEquals(90, landscape270.displayCompensationDegrees)
        assertPointNear(Point2D(1920f, 0f), landscape270.sourceToView.map(Point2D(0f, 0f)))
        assertPointNear(Point2D(1920f, 1080f), landscape270.sourceToView.map(Point2D(1080f, 0f)))
        assertPointNear(Point2D(0f, 0f), landscape270.sourceToView.map(Point2D(0f, 1920f)))
    }

    // ---------------------------------------------------------------------------------------------
    // Front mirror for all rotations
    // ---------------------------------------------------------------------------------------------

    @Test
    fun frontCameraMirrorsInDisplaySpaceForAllDirections() {
        val viewCases = listOf(
            Triple(270, 0, 1080 to 1920),
            Triple(270, 90, 1920 to 1080),
            Triple(270, 180, 1080 to 1920),
            Triple(270, 270, 1920 to 1080),
        )
        for ((sensor, display, viewSize) in viewCases) {
            val front = PreviewTransformCalculator.compute(
                viewSize.first, viewSize.second, bufferW, bufferH, sensor, display, true,
            )!!
            val back = PreviewTransformCalculator.compute(
                viewSize.first, viewSize.second, bufferW, bufferH, sensor, display, false,
            )!!
            for (sourcePoint in listOf(
                Point2D(0f, 0f),
                Point2D(front.sourceWidth.toFloat(), 0f),
                Point2D(0f, front.sourceHeight.toFloat()),
                Point2D(front.sourceWidth.toFloat(), front.sourceHeight.toFloat()),
                Point2D(321f, 654f),
            )) {
                val f = front.sourceToView.map(sourcePoint)
                val b = back.sourceToView.map(sourcePoint)
                // Mirror across vertical center in final display space.
                assertNear(viewSize.first.toFloat() - b.x, f.x)
                assertNear(b.y, f.y)
            }
        }
        // Front portrait sensor 270, display 0: source 1080x1920, mirror only.
        val frontPortrait = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        assertEquals(1080, frontPortrait.sourceWidth)
        assertEquals(1920, frontPortrait.sourceHeight)
        assertPointNear(Point2D(1080f, 0f), frontPortrait.sourceToView.map(Point2D(0f, 0f)))
        assertPointNear(Point2D(0f, 0f), frontPortrait.sourceToView.map(Point2D(1080f, 0f)))
    }

    // ---------------------------------------------------------------------------------------------
    // Aspect ratio: uniform scale + center crop for 16:9, 4:3 and different viewports
    // ---------------------------------------------------------------------------------------------

    @Test
    fun sixteenByNinePreviewCenterCropsUniformlyInTallerViewport() {
        // buffer 4096x2304 (16:9), sensor 90 -> source 2304x4096 portrait (9:16).
        // view 1080x2400 (taller than 9:16) -> scale = max(1080/2304, 2400/4096) = 0.5859375.
        val t = PreviewTransformCalculator.compute(1080, 2400, 4096, 2304, 90, 0, false)!!
        assertEquals(2304, t.sourceWidth)
        assertEquals(4096, t.sourceHeight)
        assertNear(2400f / 4096f, t.scale)
        assertPointNear(Point2D(540f, 1200f), t.sourceToView.map(Point2D(1152f, 2048f)))
        assertUniformScale(t, 500f, 500f)
        // All view corners map inside preview buffer (cover crop).
        for (vp in listOf(Point2D(0f, 0f), Point2D(1080f, 0f), Point2D(0f, 2400f), Point2D(1080f, 2400f))) {
            val bp = t.viewToBuffer(vp)
            assertTrue(bp.x in -0.1f..(4096f + 0.1f))
            assertTrue(bp.y in -0.1f..(2304f + 0.1f))
        }
        // Left edge maps to interior (cropped horizontally, not stretched).
        val leftMid = t.viewToBuffer(Point2D(0f, 1200f))
        assertTrue(leftMid.x > 1f && leftMid.x < 4095f && leftMid.y > 1f && leftMid.y < 2303f)
    }

    @Test
    fun fourByThreePreviewCenterCropsUniformlyInPortraitViewport() {
        // buffer 4000x3000 (4:3), sensor 90 -> source 3000x4000 (3:4).
        // view 1080x1920 -> scale = max(1080/3000=0.36, 1920/4000=0.48) = 0.48.
        val t = PreviewTransformCalculator.compute(1080, 1920, 4000, 3000, 90, 0, false)!!
        assertEquals(3000, t.sourceWidth)
        assertEquals(4000, t.sourceHeight)
        assertNear(0.48f, t.scale)
        assertUniformScale(t, 600f, 600f)
        assertPointNear(Point2D(540f, 960f), t.sourceToView.map(Point2D(1500f, 2000f)))
        val displayedTL = t.sourceToView.map(Point2D(0f, 0f))
        val displayedBR = t.sourceToView.map(Point2D(3000f, 4000f))
        assertTrue(displayedTL.x <= 0f && displayedBR.x >= 1080f)
        assertTrue(displayedTL.y <= 0f && displayedBR.y >= 1920f)
    }

    @Test
    fun matchingAspectLandscapeViewportHasNoStretchAcrossRotations() {
        // buffer 1920x1080, sensor 90, display 90 -> source 1080x1920, comp 270 -> oriented 1920x1080.
        val matching = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertNear(1f, matching.scale)
        assertUniformScale(matching, 400f, 400f)

        // Wider viewport 2400x1080 must crop horizontally with uniform scale 1.25.
        val wider = PreviewTransformCalculator.compute(2400, 1080, bufferW, bufferH, 90, 90, false)!!
        assertNear(1.25f, wider.scale)
        assertUniformScale(wider, 400f, 400f)
        val corners = listOf(
            Point2D(0f, 0f),
            Point2D(1080f, 0f),
            Point2D(0f, 1920f),
            Point2D(1080f, 1920f),
        ).map { wider.sourceToView.map(it) }
        assertTrue(corners.minOf { it.x } <= 0f)
        assertTrue(corners.maxOf { it.x } >= 2400f)
        assertTrue(corners.minOf { it.y } <= 0f)
        assertTrue(corners.maxOf { it.y } >= 1080f)
    }

    @Test
    fun sensorZeroNaturalLandscapeDeviceKeepsSourceUnswapped() {
        val t = PreviewTransformCalculator.compute(1280, 720, 1280, 720, 0, 0, false)!!
        assertEquals(1280, t.sourceWidth)
        assertEquals(720, t.sourceHeight)
        assertNear(1f, t.scale)
        val values = t.textureViewMatrix.toAndroidMatrixValues()
        assertNear(1f, values[0]); assertNear(0f, values[1]); assertNear(0f, values[2])
        assertNear(0f, values[3]); assertNear(1f, values[4]); assertNear(0f, values[5])
    }

    // ---------------------------------------------------------------------------------------------
    // TextureView matrix consistency, touch forward/inverse, boundaries and invalids
    // ---------------------------------------------------------------------------------------------

    @Test
    fun textureViewMatrixMatchesSharedSourceToViewMapping() {
        val cases = listOf(
            Triple(90, 0, 1080 to 1920),
            Triple(90, 90, 1920 to 1080),
            Triple(90, 180, 1080 to 1920),
            Triple(90, 270, 1920 to 1080),
            Triple(270, 0, 1080 to 2400),
            Triple(0, 0, 1280 to 720),
        )
        for (front in listOf(false, true)) {
            for ((sensor, display, viewSize) in cases) {
                val t = PreviewTransformCalculator.compute(
                    viewSize.first, viewSize.second, bufferW, bufferH, sensor, display, front,
                )!!
                val sourcePoint = Point2D(321f, 654f)
                val expectedView = t.sourceToView.map(sourcePoint)
                // Default TextureView stretches platform-aligned source to fill view.
                val defaultViewPoint = Point2D(
                    sourcePoint.x / t.sourceWidth * viewSize.first,
                    sourcePoint.y / t.sourceHeight * viewSize.second,
                )
                val mapped = t.textureViewMatrix.map(defaultViewPoint)
                assertPointNear(expectedView, mapped, 0.1f)
            }
        }
    }

    @Test
    fun touchMappingIsExactInverseOfDisplayTransform() {
        val active = SensorRect(0, 0, 4000, 3000)
        val transforms = listOf(
            PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!,
            PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!,
            PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!,
            PreviewTransformCalculator.compute(1080, 2400, 4096, 2304, 90, 0, false)!!,
        )
        for (t in transforms) {
            val viewPoints = listOf(
                Point2D(t.viewWidth / 2f, t.viewHeight / 2f),
                Point2D(100f, 200f),
                Point2D(t.viewWidth - 100f, t.viewHeight - 200f),
                Point2D(0f, 0f),
                Point2D(t.viewWidth.toFloat(), t.viewHeight.toFloat()),
            )
            for (vp in viewPoints) {
                val bp = t.viewToBuffer(vp)
                assertPointNear(vp, t.bufferToView(bp), 0.1f)
            }
            for (vp in listOf(
                Point2D(t.viewWidth * 0.25f, t.viewHeight * 0.25f),
                Point2D(t.viewWidth / 2f, t.viewHeight / 2f),
                Point2D(t.viewWidth * 0.75f, t.viewHeight * 0.75f),
            )) {
                val sensor = t.viewToSensor(vp, active)
                assertNotNull(sensor)
                val back = t.sensorToView(sensor!!, active)!!
                assertNear(vp.x, back.x, 2f)
                assertNear(vp.y, back.y, 2f)
            }
        }
    }

    @Test
    fun backPortraitTouchMapsViewTopLeftToRawBufferBottomLeft() {
        val active = SensorRect(0, 0, 1920, 1080)
        val t = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val center = t.viewToSensor(Point2D(540f, 960f), active)!!
        assertNear(960f, center.x.toFloat(), 2f)
        assertNear(540f, center.y.toFloat(), 2f)
        // View top-left corresponds to platform-rotated source top-left = raw buffer bottom-left.
        val corner = t.viewToSensor(Point2D(0f, 0f), active)!!
        assertNear(0f, corner.x.toFloat(), 2f)
        assertNear(1079f, corner.y.toFloat(), 2f)
        // View top-right = platform-rotated source top-right = raw buffer top-left.
        val rightTop = t.viewToSensor(Point2D(1080f, 0f), active)!!
        assertNear(0f, rightTop.x.toFloat(), 2f)
        assertNear(0f, rightTop.y.toFloat(), 2f)
    }

    @Test
    fun frontTouchMappingUsesMirroredInverse() {
        val active = SensorRect(0, 0, 1920, 1080)
        val t = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        val leftTouch = t.viewToSensor(Point2D(100f, 960f), active)!!
        val rightTouch = t.viewToSensor(Point2D(980f, 960f), active)!!
        // Mirrored preview: display-left corresponds to the opposite side of the raw sensor.
        // For sensor 270 that mirrored axis lands on sensor y (x stays centered).
        assertTrue(leftTouch.y > rightTouch.y)
        assertNear(leftTouch.x.toFloat(), rightTouch.x.toFloat(), 2f)
    }

    @Test
    fun orientationSwitchingRecomputesTransformAndKeepsTouchConsistent() {
        val active = SensorRect(0, 0, 4000, 3000)
        val portrait = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val landscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        val portraitAgain = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val front = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!

        assertEquals(portrait.textureViewMatrix, portraitAgain.textureViewMatrix)
        assertTrue(portrait.textureViewMatrix != landscape.textureViewMatrix)
        assertTrue(portrait.textureViewMatrix != front.textureViewMatrix)

        for (t in listOf(portrait, landscape, portraitAgain, front)) {
            val vp = Point2D(t.viewWidth / 2f, t.viewHeight / 2f)
            val sensor = t.viewToSensor(vp, active)!!
            val back = t.sensorToView(sensor, active)!!
            assertNear(vp.x, back.x, 2f)
            assertNear(vp.y, back.y, 2f)
        }
    }

    @Test
    fun boundaryAndInvalidInputsAreHandledSafely() {
        val active = SensorRect(100, 50, 4100, 3050) // width 4000, height 3000
        val t = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val clampedTL = t.viewToSensor(Point2D(-500f, -500f), active)!!
        val clampedBR = t.viewToSensor(Point2D(5000f, 5000f), active)!!
        assertTrue(clampedTL.x in 100..4099 && clampedTL.y in 50..3049)
        assertTrue(clampedBR.x in 100..4099 && clampedBR.y in 50..3049)
        val center = t.viewToSensor(Point2D(540f, 960f), active)!!
        assertNear(2100f, center.x.toFloat(), 2f)
        assertNear(1550f, center.y.toFloat(), 2f)

        assertNull(PreviewTransformCalculator.compute(0, 1920, bufferW, bufferH, 90, 0, false))
        assertNull(PreviewTransformCalculator.compute(-1, 1920, bufferW, bufferH, 90, 0, false))
        assertNull(PreviewTransformCalculator.compute(1080, 0, bufferW, bufferH, 90, 0, false))
        assertNull(PreviewTransformCalculator.compute(1080, 1920, 0, bufferH, 90, 0, false))
        assertNull(PreviewTransformCalculator.compute(1080, 1920, bufferW, -5, 90, 0, false))
        assertNull(t.viewToSensor(Point2D(100f, 100f), SensorRect(0, 0, 0, 0)))
        assertNull(t.sensorToView(SensorPoint(1, 1), SensorRect(5, 5, 5, 5)))
        assertNotNull(PreviewTransformCalculator.compute(1, 1, bufferW, bufferH, 90, 0, false))
    }
}
