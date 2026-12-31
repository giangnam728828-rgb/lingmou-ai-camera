package com.lingmou.aicamera.camera

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Official-rule based tests for the shared preview/touch transform.
 *
 * Android Camera2 preview rules (official Camera preview documentation):
 * 1. SENSOR_ORIENTATION is the angle by which the raw output buffer is rotated to align with the
 *    device natural orientation. BACK cameras rotate CLOCKWISE by SENSOR_ORIENTATION. FRONT cameras
 *    rotate COUNTER-CLOCKWISE by SENSOR_ORIENTATION (equivalently clockwise by 360 - sensor, so a
 *    common front sensor 270 is 90 clockwise).
 * 2. Camera2 OutputConfiguration defaults to MIRROR_MODE_AUTO: front camera output is additionally
 *    mirrored horizontally in natural orientation (after the sensor rotation). TextureView /
 *    SurfaceView apply this platform transform automatically. ImageReader (JPEG) is not mirrored.
 * 3. TextureView does not compensate Display Rotation or aspect ratio; the app rotates the
 *    platform-aligned source counter-clockwise by displayRotation (-display) and applies a uniform
 *    center-crop scale. The app never repeats the sensor rotation or the front mirror.
 *
 * Expected values below are derived from these rules (hard-coded anchors and an independent
 * reference implementation in this test file); production helpers are not used to compute
 * expectations.
 */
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
        assertNear(lenX / sourceW, lenY / sourceH, 0.001f)
    }

    // ---------------------------------------------------------------------------------------------
    // Independent reference implementation of the official rules (test-only, no production calls)
    // ---------------------------------------------------------------------------------------------

    private fun normalizeDeg(degrees: Int): Int {
        val mod = degrees % 360
        return if (mod < 0) mod + 360 else mod
    }

    /** Rotates a point clockwise by deg inside a w x h buffer (output dims swap for 90/270). */
    private fun rotatePointCw(x: Float, y: Float, w: Int, h: Int, degrees: Int): Point2D =
        when (normalizeDeg(degrees)) {
            90 -> Point2D(h - y, x)
            180 -> Point2D(w - x, h - y)
            270 -> Point2D(y, w - x)
            else -> Point2D(x, y)
        }

    private fun rotateVectorCw(x: Float, y: Float, degrees: Int): Point2D =
        when (normalizeDeg(degrees)) {
            90 -> Point2D(-y, x)
            180 -> Point2D(-x, -y)
            270 -> Point2D(y, -x)
            else -> Point2D(x, y)
        }

    private fun referenceSourceSize(w: Int, h: Int, sensor: Int): Pair<Int, Int> {
        val s = normalizeDeg(sensor)
        return if (s == 90 || s == 270) h to w else w to h
    }

    /** buffer -> source per official rule: back CW sensor; front CCW sensor then horizontal mirror. */
    private fun referenceBufferToSource(
        point: Point2D,
        w: Int,
        h: Int,
        sensor: Int,
        front: Boolean,
    ): Point2D {
        val s = normalizeDeg(sensor)
        val rotationDegrees = if (front) normalizeDeg(-s) else s
        val rotated = rotatePointCw(point.x, point.y, w, h, rotationDegrees)
        if (!front) return rotated
        val sourceW = referenceSourceSize(w, h, s).first
        // Platform mirror is applied once in natural orientation after the sensor rotation.
        return Point2D(sourceW - rotated.x, rotated.y)
    }

    /** view -> buffer reference: invert app display rotation/scale, then invert platform transform. */
    private fun referenceViewToBuffer(
        vp: Point2D,
        viewW: Int,
        viewH: Int,
        w: Int,
        h: Int,
        sensor: Int,
        display: Int,
        front: Boolean,
    ): Point2D {
        val s = normalizeDeg(sensor)
        val d = normalizeDeg(display)
        val (sourceW, sourceH) = referenceSourceSize(w, h, s)
        val (orientedW, orientedH) = if (d == 90 || d == 270) sourceH to sourceW else sourceW to sourceH
        val scale = maxOf(viewW.toFloat() / orientedW, viewH.toFloat() / orientedH)
        // App source->view rotates by -display; inverse rotates view offset by +display.
        val dx = (vp.x - viewW / 2f) / scale
        val dy = (vp.y - viewH / 2f) / scale
        val sourceOffset = rotateVectorCw(dx, dy, d)
        val sp = Point2D(sourceW / 2f + sourceOffset.x, sourceH / 2f + sourceOffset.y)
        // Undo platform mirror (self-inverse), then undo sensor rotation.
        val rotated = if (front) Point2D(sourceW - sp.x, sp.y) else sp
        val rotationDegrees = if (front) normalizeDeg(-s) else s
        val rotatedW = if (normalizeDeg(rotationDegrees) == 90 || normalizeDeg(rotationDegrees) == 270) h else w
        val rotatedH = if (normalizeDeg(rotationDegrees) == 90 || normalizeDeg(rotationDegrees) == 270) w else h
        return rotatePointCw(
            rotated.x,
            rotated.y,
            rotatedW,
            rotatedH,
            normalizeDeg(-rotationDegrees),
        )
    }

    private fun expectedViewSizeFor(sensor: Int, display: Int): Pair<Int, Int> {
        val (sw, sh) = referenceSourceSize(bufferW, bufferH, sensor)
        val d = normalizeDeg(display)
        return if (d == 90 || d == 270) sh to sw else sw to sh
    }

    // ---------------------------------------------------------------------------------------------
    // Rotation rules and direction checks
    // ---------------------------------------------------------------------------------------------

    @Test
    fun platformSourceDimensionsSwapForSensor90And270Only() {
        assertEquals(1080 to 1920, PreviewTransformCalculator.sourceSize(1920, 1080, 90))
        assertEquals(1080 to 1920, PreviewTransformCalculator.sourceSize(1920, 1080, 270))
        assertEquals(1920 to 1080, PreviewTransformCalculator.sourceSize(1920, 1080, 0))
        assertEquals(1920 to 1080, PreviewTransformCalculator.sourceSize(1920, 1080, 180))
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
    fun relativeRotationUsesClockwiseForBackAndCounterClockwiseForFrontSensor() {
        // Back: +sensor then -display.
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(90, 0, false))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(90, 90, false))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(90, 180, false))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(90, 270, false))
        // Front: -sensor (counter-clockwise) then -display. Front 270 => -270 = 90.
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(270, 0, true))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(270, 90, true))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(270, 180, true))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(270, 270, true))
        // Front sensor 90 => counter-clockwise 90 = 270 clockwise.
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(90, 0, true))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(90, 90, true))
        // Sensor 0/180 are self-inverse under the direction flip.
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(0, 0, true))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(0, 90, true))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(180, 0, true))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(-90, 0, false))
    }

    @Test
    fun bufferToSourceMatrixFollowsOfficialDirectionRulesForAllSensors() {
        val w = bufferW
        val h = bufferH
        val points = listOf(
            Point2D(0f, 0f),
            Point2D(100f, 200f),
            Point2D(960f, 540f),
            Point2D(400f, 800f),
            Point2D(1920f, 1080f),
        )
        // Hand-derived anchors for a mid-buffer point (100,200), buffer 1920x1080.
        val anchors = mapOf(
            (false to 0) to Point2D(100f, 200f),
            (false to 90) to Point2D(880f, 100f), // clockwise 90: (H-y, x)
            (false to 180) to Point2D(1820f, 880f), // clockwise 180: (W-x, H-y)
            (false to 270) to Point2D(200f, 1820f), // clockwise 270: (y, W-x)
            // Front rotates counter-clockwise by sensor, then mirrors x once in natural space.
            (true to 0) to Point2D(1820f, 200f), // mirror only: (W-x, y)
            (true to 90) to Point2D(880f, 1820f), // CCW 90 (=CW270) -> (y, W-x), mirror -> (H-y, ...)
            (true to 180) to Point2D(100f, 880f), // CCW 180 -> (W-x, H-y), mirror -> (x, H-y)
            (true to 270) to Point2D(200f, 100f), // CCW 270 (=CW90) -> (H-y, x), mirror -> (y, x)
        )
        for (front in listOf(false, true)) {
            for (sensor in listOf(0, 90, 180, 270)) {
                val m = PreviewTransformCalculator.bufferToSourceMatrix(w, h, sensor, front)
                assertPointNear(anchors.getValue(front to sensor), m.map(Point2D(100f, 200f)), 0.1f)
                for (p in points) {
                    assertPointNear(
                        referenceBufferToSource(p, w, h, sensor, front),
                        m.map(p),
                        0.1f,
                    )
                }
            }
        }
    }

    @Test
    fun front270CounterClockwiseRotationEqualsClockwise90BeforeMirror() {
        // Buffer 1920x1080 front sensor 270: counter-clockwise 270 == clockwise 90.
        // Clockwise 90 maps (x,y)->(1080-y, x); mirror in source width 1080 gives (y, x).
        val m = PreviewTransformCalculator.bufferToSourceMatrix(bufferW, bufferH, 270, true)
        val probes = listOf(
            Point2D(0f, 0f) to Point2D(0f, 0f),
            Point2D(1920f, 0f) to Point2D(0f, 1920f),
            Point2D(0f, 1080f) to Point2D(1080f, 0f),
            Point2D(1920f, 1080f) to Point2D(1080f, 1920f),
            Point2D(300f, 400f) to Point2D(400f, 300f),
        )
        for ((input, expected) in probes) {
            assertPointNear(expected, m.map(input), 0.1f)
        }
        // Not the back-camera clockwise-270 result (which would map (300,400)->(400,1620)).
        val back270 = PreviewTransformCalculator.bufferToSourceMatrix(bufferW, bufferH, 270, false)
        assertNotEquals(back270.map(Point2D(300f, 400f)).y, m.map(Point2D(300f, 400f)).y)
    }

    // ---------------------------------------------------------------------------------------------
    // Exhaustive view -> buffer checks against the independent reference (all sensors/displays)
    // ---------------------------------------------------------------------------------------------

    @Test
    fun viewToBufferMatchesOfficialRulesForAllSensorAndDisplayRotations() {
        val sensors = listOf(0, 90, 180, 270)
        val displays = listOf(0, 90, 180, 270)
        for (front in listOf(false, true)) {
            for (sensor in sensors) {
                for (display in displays) {
                    val (vw, vh) = expectedViewSizeFor(sensor, display)
                    val t = PreviewTransformCalculator.compute(
                        vw, vh, bufferW, bufferH, sensor, display, front,
                    )!!
                    val points = listOf(
                        Point2D(vw / 2f, vh / 2f),
                        Point2D(vw * 0.25f, vh * 0.25f),
                        Point2D(vw * 0.75f, vh * 0.25f),
                        Point2D(vw * 0.25f, vh * 0.75f),
                        Point2D(vw * 0.75f, vh * 0.75f),
                        Point2D(0f, 0f),
                        Point2D(vw.toFloat(), vh.toFloat()),
                    )
                    for (vp in points) {
                        val expected = referenceViewToBuffer(
                            vp, vw, vh, bufferW, bufferH, sensor, display, front,
                        )
                        assertPointNear(
                            expected,
                            t.viewToBuffer(vp),
                            0.2f,
                        )
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Hard-coded anchors for common typical sensors and directions
    // ---------------------------------------------------------------------------------------------

    @Test
    fun backCameraAnchorsForAllSensorsAndDisplayRotations() {
        // Typical back sensor 90 portrait/landscape anchors.
        val b90p = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        assertPointNear(Point2D(480f, 810f), b90p.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        assertPointNear(Point2D(960f, 540f), b90p.viewToBuffer(Point2D(540f, 960f)), 0.1f)
        // Back portrait corners: view TL->buffer BL, TR->TL, BL->BR, BR->TR.
        assertPointNear(Point2D(0f, 1080f), b90p.viewToBuffer(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 0f), b90p.viewToBuffer(Point2D(1080f, 0f)), 0.1f)
        assertPointNear(Point2D(1920f, 1080f), b90p.viewToBuffer(Point2D(0f, 1920f)), 0.1f)
        assertPointNear(Point2D(1920f, 0f), b90p.viewToBuffer(Point2D(1080f, 1920f)), 0.1f)

        val b90l = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertPointNear(Point2D(300f, 400f), b90l.viewToBuffer(Point2D(300f, 400f)), 0.1f)
        assertPointNear(Point2D(960f, 540f), b90l.viewToBuffer(Point2D(960f, 540f)), 0.1f)

        val b90i = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 180, false)!!
        assertPointNear(Point2D(1440f, 270f), b90i.viewToBuffer(Point2D(270f, 480f)), 0.1f)

        val b90r = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 270, false)!!
        assertPointNear(Point2D(1620f, 680f), b90r.viewToBuffer(Point2D(300f, 400f)), 0.1f)

        // Sensor 0 (landscape-natural device): rotation identity.
        val b0 = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 0, 0, false)!!
        assertPointNear(Point2D(400f, 300f), b0.viewToBuffer(Point2D(400f, 300f)), 0.1f)
        // Sensor 180: rotate 180 clockwise, then display 0.
        val b180 = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 180, 0, false)!!
        assertPointNear(Point2D(1520f, 780f), b180.viewToBuffer(Point2D(400f, 300f)), 0.1f)
        // Sensor 270: rotate 270 clockwise (= 90 counter-clockwise); source is 1080x1920.
        // view (270,480) -> source (270,480) -> buffer (1920-480=1440, 270).
        val b270 = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, false)!!
        assertPointNear(Point2D(1440f, 270f), b270.viewToBuffer(Point2D(270f, 480f)), 0.1f)
    }

    @Test
    fun frontCameraAnchorsForAllSensorsAndDisplayRotations() {
        // Common front sensor 270, portrait (display 0, view 1080x1920):
        // CCW 270 == CW 90 then mirror -> source=(y_b, x_b); view->buffer=(y_s, x_s).
        val f270p = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        assertPointNear(Point2D(480f, 270f), f270p.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        assertPointNear(Point2D(960f, 540f), f270p.viewToBuffer(Point2D(540f, 960f)), 0.1f)
        // Front portrait corners: view TL->buffer TL, TR->BL, BL->TR, BR->BR.
        assertPointNear(Point2D(0f, 0f), f270p.viewToBuffer(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 1080f), f270p.viewToBuffer(Point2D(1080f, 0f)), 0.1f)
        assertPointNear(Point2D(1920f, 0f), f270p.viewToBuffer(Point2D(0f, 1920f)), 0.1f)
        assertPointNear(Point2D(1920f, 1080f), f270p.viewToBuffer(Point2D(1080f, 1920f)), 0.1f)

        // Front sensor 270 landscape (display 90, view 1920x1080): view->buffer=(vx, 1080-vy).
        val f270l = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 270, 90, true)!!
        assertPointNear(Point2D(300f, 680f), f270l.viewToBuffer(Point2D(300f, 400f)), 0.1f)
        assertPointNear(Point2D(960f, 540f), f270l.viewToBuffer(Point2D(960f, 540f)), 0.1f)

        // Front sensor 270 display 180 and 270.
        val f270i = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 180, true)!!
        assertPointNear(Point2D(1440f, 810f), f270i.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        val f270r = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 270, 270, true)!!
        assertPointNear(Point2D(1620f, 400f), f270r.viewToBuffer(Point2D(300f, 400f)), 0.1f)

        // Front sensor 0 (mirror only).
        val f0 = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 0, 0, true)!!
        assertPointNear(Point2D(1520f, 300f), f0.viewToBuffer(Point2D(400f, 300f)), 0.1f)
        // Front sensor 90: CCW 90 (=CW 270) then mirror -> source=(1080-y, 1920-x).
        val f90 = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, true)!!
        assertPointNear(Point2D(1440f, 810f), f90.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        // Front sensor 180: CCW 180 (=CW 180) then mirror -> source=(x, 1080-y).
        val f180 = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 180, 0, true)!!
        assertPointNear(Point2D(400f, 780f), f180.viewToBuffer(Point2D(400f, 300f)), 0.1f)
    }

    // ---------------------------------------------------------------------------------------------
    // Mirror counted exactly once, isolated from rotation; app transform identical front/back
    // ---------------------------------------------------------------------------------------------

    @Test
    fun frontPlatformMirrorIsAppliedOnceAndSeparatedFromRotation() {
        val front = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        val backSameSensor = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, false)!!

        // App display transform and TextureView matrix do not depend on front/back: no second mirror.
        assertEquals(backSameSensor.sourceToView, front.sourceToView)
        assertEquals(backSameSensor.textureViewMatrix, front.textureViewMatrix)

        // sourceToView does not flip: source top-left stays view top-left at natural orientation.
        assertPointNear(Point2D(0f, 0f), front.sourceToView.map(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(1080f, 0f), front.sourceToView.map(Point2D(1080f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 1920f), front.sourceToView.map(Point2D(0f, 1920f)), 0.1f)
        assertPointNear(Point2D(1080f, 1920f), front.sourceToView.map(Point2D(1080f, 1920f)), 0.1f)

        // bufferToSource contains exactly one platform mirror: front 270 = CCW 270 (=CW 90) then
        // horizontal mirror in natural source space (width 1080).
        val p = Point2D(400f, 300f)
        val rotatedOnly = rotatePointCw(p.x, p.y, bufferW, bufferH, normalizeDeg(-270)) // (780, 400)
        assertPointNear(Point2D(780f, 400f), rotatedOnly, 0.1f)
        val expectedSource = Point2D(1080f - rotatedOnly.x, rotatedOnly.y) // (300, 400)
        assertPointNear(expectedSource, front.bufferToSource.map(p), 0.1f)
        // Double mirror would cancel the platform mirror and land on the un-mirrored rotation.
        assertFalse(
            abs(front.bufferToSource.map(p).x - rotatedOnly.x) < 0.1f &&
                abs(front.bufferToSource.map(p).y - rotatedOnly.y) < 0.1f,
        )
        // The app's touch inverse uses the same single-mirror transform as display:
        // buffer p -> source -> view, then view -> buffer must return p.
        val viewOfP = front.sourceToView.map(expectedSource)
        assertPointNear(p, front.viewToBuffer(viewOfP), 0.2f)
    }

    @Test
    fun frontAndBackWithTypicalSensorsMapSameTapDifferently() {
        // Buffer 1920x1080, portrait view 1080x1920, tap (270,480).
        val back = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val front = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        assertPointNear(Point2D(480f, 810f), back.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        assertPointNear(Point2D(480f, 270f), front.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        assertNotEquals(back.viewToBuffer(Point2D(270f, 480f)), front.viewToBuffer(Point2D(270f, 480f)))
    }

    // ---------------------------------------------------------------------------------------------
    // Touch focus sensor coordinates: front corners/center/symmetry
    // ---------------------------------------------------------------------------------------------

    @Test
    fun frontTouchFocusCornersAndCenterMapToIndependentExpectedSensorCoordinates() {
        val active = SensorRect(0, 0, 1920, 1080)
        val t = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!

        // buffer->active: sensor_x=round(bx/1920*1919), sensor_y=round(by/1080*1079).
        assertEquals(SensorPoint(960, 540), t.viewToSensor(Point2D(540f, 960f), active))
        assertEquals(SensorPoint(0, 0), t.viewToSensor(Point2D(0f, 0f), active))
        assertEquals(SensorPoint(0, 1079), t.viewToSensor(Point2D(1080f, 0f), active))
        assertEquals(SensorPoint(1919, 0), t.viewToSensor(Point2D(0f, 1920f), active))
        assertEquals(SensorPoint(1919, 1079), t.viewToSensor(Point2D(1080f, 1920f), active))
        // Off-center view (270,480) -> buffer (480,270) -> sensor (480,270).
        assertEquals(SensorPoint(480, 270), t.viewToSensor(Point2D(270f, 480f), active))

        for (vp in listOf(
            Point2D(0f, 0f), Point2D(1080f, 0f), Point2D(0f, 1920f), Point2D(1080f, 1920f),
        )) {
            val s = t.viewToSensor(vp, active)!!
            assertTrue(s.x in 0..1919 && s.y in 0..1079)
        }
    }

    @Test
    fun frontLeftAndRightSymmetricTouchesMapToMirrorSymmetricSensorCoordinates() {
        val active = SensorRect(0, 0, 1920, 1080)

        // Portrait front sensor 270: view (100,300)->buffer (300,100)->sensor (300,100);
        // view (980,300)->buffer (300,980)->sensor (300,979). Same sensor x, y mirrored.
        val portrait = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        assertEquals(SensorPoint(300, 100), portrait.viewToSensor(Point2D(100f, 300f), active))
        assertEquals(SensorPoint(300, 979), portrait.viewToSensor(Point2D(980f, 300f), active))

        // Landscape front sensor 270 (display 90): view (100,400)->buffer (100,680)->sensor (100,679);
        // view (1820,400)->buffer (1820,680)->sensor (1819,679). Mirror is horizontal in view.
        val landscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 270, 90, true)!!
        assertEquals(SensorPoint(100, 679), landscape.viewToSensor(Point2D(100f, 400f), active))
        assertEquals(SensorPoint(1819, 679), landscape.viewToSensor(Point2D(1820f, 400f), active))

        // Back camera at the same landscape tap is not mirrored: view (100,400)->buffer (100,400).
        val back = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertEquals(SensorPoint(100, 400), back.viewToSensor(Point2D(100f, 400f), active))
    }

    @Test
    fun forwardAndInverseMappingsAgreeForFrontAndBackAcrossAllRotations() {
        val active = SensorRect(0, 0, 4000, 3000)
        for (front in listOf(false, true)) {
            for (sensor in listOf(0, 90, 180, 270)) {
                for (display in listOf(0, 90, 180, 270)) {
                    val (vw, vh) = expectedViewSizeFor(sensor, display)
                    val t = PreviewTransformCalculator.compute(
                        vw, vh, bufferW, bufferH, sensor, display, front,
                    )!!
                    val points = listOf(
                        Point2D(vw / 2f, vh / 2f),
                        Point2D(vw * 0.25f, vh * 0.25f),
                        Point2D(vw * 0.75f, vh * 0.25f),
                        Point2D(vw * 0.25f, vh * 0.75f),
                        Point2D(vw * 0.75f, vh * 0.75f),
                    )
                    for (vp in points) {
                        val bp = t.viewToBuffer(vp)
                        assertPointNear(vp, t.bufferToView(bp), 0.2f)
                        val sp = t.viewToSensor(vp, active)!!
                        assertTrue(sp.x in 0..3999 && sp.y in 0..2999)
                        val backToView = t.sensorToView(sp, active)!!
                        assertPointNear(vp, backToView, 2.5f)
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // TextureView matrix: independent corner expectations, rotation change, camera switch
    // ---------------------------------------------------------------------------------------------

    @Test
    fun textureViewMatrixHasHandDerivedCornerMappingForPortraitLandscapeAndFront() {
        // Back portrait natural: platform source 1080x1920 fills 1080x1920 view -> identity.
        val backPortrait = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val values = backPortrait.textureViewMatrix.toAndroidMatrixValues()
        assertNear(1f, values[0]); assertNear(0f, values[1]); assertNear(0f, values[2])
        assertNear(0f, values[3]); assertNear(1f, values[4]); assertNear(0f, values[5])

        // Back landscape d=90: contents rotate CCW 90 in the view:
        // TL->BL(0,1080), TR->TL(0,0), BL->BR(1920,1080), BR->TR(1920,0).
        val backLandscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertPointNear(Point2D(0f, 1080f), backLandscape.textureViewMatrix.map(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 0f), backLandscape.textureViewMatrix.map(Point2D(1920f, 0f)), 0.1f)
        assertPointNear(Point2D(1920f, 1080f), backLandscape.textureViewMatrix.map(Point2D(0f, 1080f)), 0.1f)
        assertPointNear(Point2D(1920f, 0f), backLandscape.textureViewMatrix.map(Point2D(1920f, 1080f)), 0.1f)

        // Front s=270, d=90: app matrix depends only on source size/display (platform handles sensor
        // rotation and mirror), so corner mapping matches the back camera with the same source size.
        val frontLandscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 270, 90, true)!!
        assertPointNear(Point2D(0f, 1080f), frontLandscape.textureViewMatrix.map(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 0f), frontLandscape.textureViewMatrix.map(Point2D(1920f, 0f)), 0.1f)
        assertPointNear(Point2D(1920f, 1080f), frontLandscape.textureViewMatrix.map(Point2D(0f, 1080f)), 0.1f)
        assertPointNear(Point2D(1920f, 0f), frontLandscape.textureViewMatrix.map(Point2D(1920f, 1080f)), 0.1f)
        val backSameSensor = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 270, 90, false)!!
        assertEquals(backSameSensor.textureViewMatrix, frontLandscape.textureViewMatrix)
    }

    @Test
    fun displayRotationChangeUpdatesMappingAndCameraSwitchDoesNotReuseOldTransform() {
        val portrait = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val landscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertNotEquals(portrait.textureViewMatrix, landscape.textureViewMatrix)
        assertNotEquals(portrait.bufferToView, landscape.bufferToView)

        // Camera switch back -> front must use the newly computed mapping, never the old matrix.
        val back = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val front = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        assertNotEquals(back.viewToBuffer(Point2D(270f, 480f)), front.viewToBuffer(Point2D(270f, 480f)))
        assertPointNear(Point2D(480f, 810f), back.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        assertPointNear(Point2D(480f, 270f), front.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        val backAgain = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        assertEquals(back, backAgain)
    }

    // ---------------------------------------------------------------------------------------------
    // Aspect ratios: 16:9 and 4:3, back and front, uniform center crop
    // ---------------------------------------------------------------------------------------------

    @Test
    fun sixteenByNinePreviewCenterCropsUniformlyWithIndependentTouchCoordinates() {
        // Back 4096x2304 (16:9), sensor 90 -> source 2304x4096; view 1080x2400.
        // scale = max(1080/2304, 2400/4096) = 0.5859375.
        // view center -> source center (1152,2048) -> buffer (2048, 2304-1152=1152).
        // view TL -> source (230.4, 0) -> buffer (0, 2304-230.4=2073.6).
        val back = PreviewTransformCalculator.compute(1080, 2400, 4096, 2304, 90, 0, false)!!
        assertEquals(2304, back.sourceWidth)
        assertEquals(4096, back.sourceHeight)
        assertNear(2400f / 4096f, back.scale)
        assertPointNear(Point2D(540f, 1200f), back.sourceToView.map(Point2D(1152f, 2048f)), 0.1f)
        assertPointNear(Point2D(2048f, 1152f), back.viewToBuffer(Point2D(540f, 1200f)), 0.5f)
        assertPointNear(Point2D(0f, 2073.6f), back.viewToBuffer(Point2D(0f, 0f)), 0.5f)
        assertUniformScale(back, 500f, 500f)

        // Front 4096x2304 sensor 270: source=(y_b, x_b); inverse buffer=(y_s, x_s).
        // view TL -> source (230.4, 0) -> buffer (0, 230.4).
        val front = PreviewTransformCalculator.compute(1080, 2400, 4096, 2304, 270, 0, true)!!
        assertNear(2400f / 4096f, front.scale)
        assertPointNear(Point2D(2048f, 1152f), front.viewToBuffer(Point2D(540f, 1200f)), 0.5f)
        assertPointNear(Point2D(0f, 230.4f), front.viewToBuffer(Point2D(0f, 0f)), 0.5f)
        assertUniformScale(front, 500f, 500f)
    }

    @Test
    fun fourByThreePreviewCenterCropsUniformlyWithIndependentTouchCoordinates() {
        // Back 4000x3000 (4:3), sensor 90 -> source 3000x4000; view 1080x1920; scale 0.48.
        // view TL -> source (1500-1125=375, 0) -> buffer (0, 3000-375=2625).
        val back = PreviewTransformCalculator.compute(1080, 1920, 4000, 3000, 90, 0, false)!!
        assertEquals(3000, back.sourceWidth)
        assertEquals(4000, back.sourceHeight)
        assertNear(0.48f, back.scale)
        assertUniformScale(back, 600f, 600f)
        assertPointNear(Point2D(540f, 960f), back.sourceToView.map(Point2D(1500f, 2000f)), 0.1f)
        assertPointNear(Point2D(2000f, 1500f), back.viewToBuffer(Point2D(540f, 960f)), 0.5f)
        assertPointNear(Point2D(0f, 2625f), back.viewToBuffer(Point2D(0f, 0f)), 0.5f)

        // Front 4000x3000 sensor 270: source=(y_b, x_b); view TL -> source (375, 0) -> buffer (0, 375).
        val front = PreviewTransformCalculator.compute(1080, 1920, 4000, 3000, 270, 0, true)!!
        assertNear(0.48f, front.scale)
        assertUniformScale(front, 600f, 600f)
        assertPointNear(Point2D(2000f, 1500f), front.viewToBuffer(Point2D(540f, 960f)), 0.5f)
        assertPointNear(Point2D(0f, 375f), front.viewToBuffer(Point2D(0f, 0f)), 0.5f)
    }

    @Test
    fun matchingAspectLandscapeViewportHasNoStretchAcrossRotations() {
        val matching = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertNear(1f, matching.scale)
        assertUniformScale(matching, 400f, 400f)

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
        val back = PreviewTransformCalculator.compute(1280, 720, 1280, 720, 0, 0, false)!!
        assertEquals(1280, back.sourceWidth)
        assertEquals(720, back.sourceHeight)
        assertNear(1f, back.scale)
        val values = back.textureViewMatrix.toAndroidMatrixValues()
        assertNear(1f, values[0]); assertNear(0f, values[1]); assertNear(0f, values[2])
        assertNear(0f, values[3]); assertNear(1f, values[4]); assertNear(0f, values[5])
        // Front sensor 0: mirror only in natural source space.
        val front = PreviewTransformCalculator.compute(1280, 720, 1280, 720, 0, 0, true)!!
        assertPointNear(Point2D(1280f - 300f, 200f), front.viewToBuffer(Point2D(300f, 200f)), 0.1f)
    }

    // ---------------------------------------------------------------------------------------------
    // Self-consistency (complements the independent expected-value tests above)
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
            PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 270, 90, true)!!,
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

        assertNull(t.viewToSensor(Point2D(Float.NaN, 10f), active))
        assertNull(t.viewToSensor(Point2D(10f, Float.NaN), active))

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
