package com.lingmou.aicamera.camera

import kotlin.math.abs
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

    // ---------------------------------------------------------------------------------------------
    // Relative rotation: back subtracts display rotation, front adds it
    // ---------------------------------------------------------------------------------------------

    @Test
    fun relativeRotationCoversBackAndFrontForAllDisplayOrientations() {
        // Back camera sensor 90.
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(90, 0, false))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(90, 90, false))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(90, 180, false))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(90, 270, false))
        // Front camera sensor 270 adds display rotation.
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(270, 0, true))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(270, 90, true))
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(270, 180, true))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(270, 270, true))
        // Normalization with negative / >360 inputs.
        assertEquals(0, PreviewTransformCalculator.normalizeDegrees(360))
        assertEquals(270, PreviewTransformCalculator.normalizeDegrees(-90))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(-90, 0, false))
    }

    // ---------------------------------------------------------------------------------------------
    // Back camera 0/90/180/270
    // ---------------------------------------------------------------------------------------------

    @Test
    fun backCameraQuarterRotationsMapBufferCornersToExpectedViewCorners() {
        // Relative 0 with exact matching view orientation: identity corner mapping.
        val r0 = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 0, 0, false)!!
        assertPointNear(Point2D(0f, 0f), r0.bufferToView(Point2D(0f, 0f)))
        assertPointNear(Point2D(1920f, 1080f), r0.bufferToView(Point2D(1920f, 1080f)))
        assertPointNear(Point2D(960f, 540f), r0.bufferToView(Point2D(960f, 540f)))

        // Relative 90 (sensor 90, display 0, portrait view 1080x1920).
        val r90 = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        assertEquals(90, r90.relativeRotationDegrees)
        assertNear(1f, r90.scale)
        assertPointNear(Point2D(1080f, 0f), r90.bufferToView(Point2D(0f, 0f)))
        assertPointNear(Point2D(1080f, 1920f), r90.bufferToView(Point2D(1920f, 0f)))
        assertPointNear(Point2D(0f, 0f), r90.bufferToView(Point2D(0f, 1080f)))
        assertPointNear(Point2D(0f, 1920f), r90.bufferToView(Point2D(1920f, 1080f)))
        assertPointNear(Point2D(540f, 960f), r90.bufferToView(Point2D(960f, 540f)))

        // Relative 180 (sensor 180, display 0, landscape view 1920x1080).
        val r180 = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 180, 0, false)!!
        assertEquals(180, r180.relativeRotationDegrees)
        assertPointNear(Point2D(1920f, 1080f), r180.bufferToView(Point2D(0f, 0f)))
        assertPointNear(Point2D(0f, 0f), r180.bufferToView(Point2D(1920f, 1080f)))
        assertPointNear(Point2D(960f, 540f), r180.bufferToView(Point2D(960f, 540f)))

        // Relative 270 (sensor 270, display 0, portrait view 1080x1920).
        val r270 = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, false)!!
        assertEquals(270, r270.relativeRotationDegrees)
        assertPointNear(Point2D(0f, 1920f), r270.bufferToView(Point2D(0f, 0f)))
        assertPointNear(Point2D(0f, 0f), r270.bufferToView(Point2D(1920f, 0f)))
        assertPointNear(Point2D(1080f, 0f), r270.bufferToView(Point2D(1920f, 1080f)))
        assertPointNear(Point2D(1080f, 1920f), r270.bufferToView(Point2D(0f, 1080f)))
    }

    @Test
    fun backCameraDisplayRotationChangesTransform() {
        val portrait = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val landscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertEquals(90, portrait.relativeRotationDegrees)
        assertEquals(0, landscape.relativeRotationDegrees)
        assertPointNear(Point2D(1080f, 0f), portrait.bufferToView(Point2D(0f, 0f)))
        assertPointNear(Point2D(0f, 0f), landscape.bufferToView(Point2D(0f, 0f)))
    }

    // ---------------------------------------------------------------------------------------------
    // Front camera mirroring for all rotations
    // ---------------------------------------------------------------------------------------------

    @Test
    fun frontCameraMirrorsHorizontallyForAllQuarterRotations() {
        // Front sensor 0/90/180/270 with display 0 gives relative rotation equal to sensor.
        for ((sensor, viewW, viewH) in listOf(
            Triple(0, 1920, 1080),
            Triple(90, 1080, 1920),
            Triple(180, 1920, 1080),
            Triple(270, 1080, 1920),
        )) {
            val transform = PreviewTransformCalculator.compute(
                viewWidth = viewW,
                viewHeight = viewH,
                bufferWidth = bufferW,
                bufferHeight = bufferH,
                sensorOrientation = sensor,
                displayRotationDegrees = 0,
                frontFacing = true,
            )!!
            // Center stays centered.
            assertPointNear(Point2D(viewW / 2f, viewH / 2f), transform.bufferToView(Point2D(bufferW / 2f, bufferH / 2f)))
            // Mirror in display space: front view x is the horizontal reflection of the unmirrored
            // transform around viewWidth/2; y is unchanged. Holds for every rotation.
            val unmirrored = PreviewTransformCalculator.compute(
                viewWidth = viewW,
                viewHeight = viewH,
                bufferWidth = bufferW,
                bufferHeight = bufferH,
                sensorOrientation = sensor,
                displayRotationDegrees = 0,
                frontFacing = false,
            )!!
            for (sample in listOf(
                Point2D(0f, 0f),
                Point2D(bufferW.toFloat(), 0f),
                Point2D(0f, bufferH.toFloat()),
                Point2D(bufferW.toFloat(), bufferH.toFloat()),
                Point2D(321f, 654f),
            )) {
                val mirroredPoint = transform.bufferToView(sample)
                val normalPoint = unmirrored.bufferToView(sample)
                assertNear(viewW.toFloat() - normalPoint.x, mirroredPoint.x)
                assertNear(normalPoint.y, mirroredPoint.y)
            }
        }
        // Explicit relative 0 front: buffer top-left appears top-right.
        val front0 = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 0, 0, true)!!
        assertPointNear(Point2D(1920f, 0f), front0.bufferToView(Point2D(0f, 0f)))
        assertPointNear(Point2D(0f, 0f), front0.bufferToView(Point2D(1920f, 0f)))
        // Explicit relative 90 front: rotated then mirrored in display space.
        val front90 = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, true)!!
        assertPointNear(Point2D(0f, 0f), front90.bufferToView(Point2D(0f, 0f)))
        assertPointNear(Point2D(0f, 1920f), front90.bufferToView(Point2D(1920f, 0f)))
    }

    // ---------------------------------------------------------------------------------------------
    // Crop / scale for different preview ratios
    // ---------------------------------------------------------------------------------------------

    @Test
    fun tallViewportCenterCropsPreviewHorizontally() {
        // buffer 1920x1080 rotated 90 -> oriented 1080x1920; view 1080x2400 needs 1.25x scale.
        val t = PreviewTransformCalculator.compute(1080, 2400, bufferW, bufferH, 90, 0, false)!!
        assertNear(1.25f, t.scale)
        assertPointNear(Point2D(540f, 1200f), t.bufferToView(Point2D(960f, 540f)))
        // View corners must map inside buffer (cover crop).
        for (p in listOf(Point2D(0f, 0f), Point2D(1080f, 0f), Point2D(0f, 2400f), Point2D(1080f, 2400f))) {
            val b = t.viewToBuffer(p)
            assertTrue("mapped x=${b.x} out of buffer", b.x >= -0.05f && b.x <= bufferW + 0.05f)
            assertTrue("mapped y=${b.y} out of buffer", b.y >= -0.05f && b.y <= bufferH + 0.05f)
        }
        // Left view edge is cropped (maps to interior buffer coordinate, not the buffer edge).
        val leftMid = t.viewToBuffer(Point2D(0f, 1200f))
        assertTrue(leftMid.x > 1f && leftMid.x < bufferW - 1f)
        assertTrue(leftMid.y > 1f && leftMid.y < bufferH - 1f)
    }

    @Test
    fun fourByThreeBufferCenterCropsIntoPortraitViewport() {
        // buffer 1600x1200 (4:3) rotated 90 -> oriented 1200x1600; view 1080x1920 -> scale 1.2.
        val t = PreviewTransformCalculator.compute(1080, 1920, 1600, 1200, 90, 0, false)!!
        assertNear(1.2f, t.scale)
        assertPointNear(Point2D(540f, 960f), t.bufferToView(Point2D(800f, 600f)))
        // Both dimensions cover the viewport after scaling: crop bounds contain view.
        val displayedLeftTop = t.bufferToView(Point2D(0f, 0f))
        val displayedRightBottom = t.bufferToView(Point2D(1600f, 1200f))
        val minX = minOf(displayedLeftTop.x, displayedRightBottom.x)
        val maxX = maxOf(displayedLeftTop.x, displayedRightBottom.x)
        val minY = minOf(displayedLeftTop.y, displayedRightBottom.y)
        val maxY = maxOf(displayedLeftTop.y, displayedRightBottom.y)
        assertTrue(minX <= 0f && maxX >= 1080f)
        assertTrue(minY <= 0f && maxY >= 1920f)
    }

    @Test
    fun landscapeViewportOfDifferentAspectCenterCropsVertically() {
        val t = PreviewTransformCalculator.compute(2400, 1080, bufferW, bufferH, 0, 0, false)!!
        assertNear(2400f / 1920f, t.scale)
        val topMid = t.viewToBuffer(Point2D(1200f, 0f))
        assertTrue(topMid.y > 1f && topMid.y < bufferH - 1f)
    }

    // ---------------------------------------------------------------------------------------------
    // TextureView matrix consistency + forward/inverse touch mapping + boundaries
    // ---------------------------------------------------------------------------------------------

    @Test
    fun textureViewMatrixMatchesSharedForwardMappingForAllOrientations() {
        val cases = listOf(
            Triple(0, 1920, 1080),
            Triple(90, 1080, 1920),
            Triple(180, 1920, 1080),
            Triple(270, 1080, 1920),
            Triple(90, 1080, 2400),
        )
        for (front in listOf(false, true)) {
            for ((sensor, vw, vh) in cases) {
                val t = PreviewTransformCalculator.compute(vw, vh, bufferW, bufferH, sensor, 0, front)!!
                val bufferPoint = Point2D(321f, 654f)
                val expectedView = t.bufferToView(bufferPoint)
                // Default TextureView stretches buffer to fill view:
                val defaultViewPoint = Point2D(
                    bufferPoint.x / bufferW * vw,
                    bufferPoint.y / bufferH * vh,
                )
                val matrixView = t.textureViewMatrix.map(defaultViewPoint)
                assertPointNear(expectedView, matrixView, 0.1f)
            }
        }
    }

    @Test
    fun touchMappingIsExactInverseOfDisplayTransform() {
        val transform = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val viewPoints = listOf(
            Point2D(540f, 960f),
            Point2D(100f, 200f),
            Point2D(900f, 1500f),
            Point2D(0f, 0f),
            Point2D(1080f, 1920f),
        )
        for (vp in viewPoints) {
            val bufferPoint = transform.viewToBuffer(vp)
            assertPointNear(vp, transform.bufferToView(bufferPoint))
        }
        // Roundtrip view -> sensor -> view for interior points (sensor int rounding <= ~1px).
        val active = SensorRect(0, 0, 4000, 3000)
        for (vp in listOf(Point2D(540f, 960f), Point2D(270f, 480f), Point2D(810f, 1440f))) {
            val sensor = transform.viewToSensor(vp, active)
            assertNotNull(sensor)
            val back = transform.sensorToView(sensor!!, active)!!
            assertNear(vp.x, back.x, 2f)
            assertNear(vp.y, back.y, 2f)
        }
        // Non-center off-axis point confirms rotation rather than identity.
        val sensorTopLeft = transform.viewToSensor(Point2D(100f, 200f), active)!!
        val sensorCenter = transform.viewToSensor(Point2D(540f, 960f), active)!!
        assertTrue(sensorTopLeft != sensorCenter)
    }

    @Test
    fun frontTouchMappingUsesMirroredInverse() {
        val transform = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 0, 0, true)!!
        val active = SensorRect(0, 0, 1920, 1080)
        val leftTouch = transform.viewToSensor(Point2D(100f, 540f), active)!!
        val rightTouch = transform.viewToSensor(Point2D(1820f, 540f), active)!!
        // Mirrored preview: display-left corresponds to larger sensor x.
        assertTrue(leftTouch.x > rightTouch.x)
        assertNear(540f, leftTouch.y.toFloat(), 2f)
        assertNear(540f, rightTouch.y.toFloat(), 2f)
    }

    @Test
    fun boundaryAndInvalidInputsAreHandledSafely() {
        val active = SensorRect(100, 50, 4100, 3050) // width 4000, height 3000
        val transform = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        // Out-of-bounds view points are clamped before mapping.
        val clampedTopLeft = transform.viewToSensor(Point2D(-500f, -500f), active)!!
        val clampedBottomRight = transform.viewToSensor(Point2D(5000f, 5000f), active)!!
        assertTrue(clampedTopLeft.x in 100..4099 && clampedTopLeft.y in 50..3049)
        assertTrue(clampedBottomRight.x in 100..4099 && clampedBottomRight.y in 50..3049)
        // Offset active array is respected; center view maps near active center.
        val center = transform.viewToSensor(Point2D(540f, 960f), active)!!
        assertNear(2100f, center.x.toFloat(), 2f)
        assertNear(1550f, center.y.toFloat(), 2f)
        // Invalid transform inputs return null instead of producing NaN/infinite matrices.
        assertNull(PreviewTransformCalculator.compute(0, 1920, bufferW, bufferH, 90, 0, false))
        assertNull(PreviewTransformCalculator.compute(-1, 1920, bufferW, bufferH, 90, 0, false))
        assertNull(PreviewTransformCalculator.compute(1080, 0, bufferW, bufferH, 90, 0, false))
        assertNull(PreviewTransformCalculator.compute(1080, 1920, 0, bufferH, 90, 0, false))
        assertNull(PreviewTransformCalculator.compute(1080, 1920, bufferW, -5, 90, 0, false))
        // Invalid active array returns null for touch mapping.
        assertNull(transform.viewToSensor(Point2D(100f, 100f), SensorRect(0, 0, 0, 0)))
        assertNull(transform.sensorToView(SensorPoint(1, 1), SensorRect(5, 5, 5, 5)))
        // Zero-size view transform has no map.
        val t = PreviewTransformCalculator.compute(1, 1, bufferW, bufferH, 90, 0, false)
        assertNotNull(t)
    }
}
