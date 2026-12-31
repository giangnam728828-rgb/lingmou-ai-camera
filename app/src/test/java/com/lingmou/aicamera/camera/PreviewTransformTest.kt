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
 * Independent-coordinate tests for the shared preview/touch transform.
 *
 * Platform model (Android Camera2 + TextureView):
 * 1. The camera transform rotates the raw buffer clockwise by SENSOR_ORIENTATION into the device's
 *    natural orientation ("source", dimensions swapped for 90/270).
 * 2. OutputConfiguration defaults to MIRROR_MODE_AUTO: front camera source is additionally mirrored
 *    horizontally in natural orientation (x_local -> sourceWidth - x_local) after step 1.
 * 3. The app compensates display rotation by rotating source counter-clockwise by displayRotation
 *    (-displayRotation in screen coordinates) and scales uniformly (center crop). The app must not
 *    mirror front preview again, because the platform already did.
 *
 * Expected coordinates below are derived from those formulas by hand, not by calling production
 * helpers, so the tests cannot pass via circular self-consistency.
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
    // Source dimensions, display compensation, relative rotation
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
    fun relativeRotationIsSensorMinusDisplayWithoutExtraFrontRotation() {
        // Back sensor 90: clockwise rotation from raw buffer to view excluding reflections.
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(90, 0))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(90, 90))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(90, 180))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(90, 270))
        // Front sensor 270: platform sensor rotation is the same clockwise definition; the front
        // difference is a reflection, not an extra rotation.
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(270, 0))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(270, 90))
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(270, 180))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(270, 270))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(-90, 0))
    }

    // ---------------------------------------------------------------------------------------------
    // Back camera: independent expected view -> buffer coordinates for 0/90/180/270
    // ---------------------------------------------------------------------------------------------

    @Test
    fun backCameraViewToBufferMatchesHandDerivedCoordinatesForAllDisplayRotations() {
        // s=90, buffer 1920x1080 -> source 1080x1920, source(x,y) = (1080 - y_b, x_b).
        // Inverse: buffer(x,y) = (y_s, 1080 - x_s).
        // App display rotation: d=0 (u,v); d=90 (v,1080-u); d=180 (1080-u,1920-v);
        // d=270 (1920-v,u), matching view sizes 1080x1920 (0/180) and 1920x1080 (90/270).
        data class Case(
            val display: Int,
            val viewW: Int,
            val viewH: Int,
            val view: Point2D,
            val expectedBuffer: Point2D,
        )

        val cases = listOf(
            // d=0: view=(270,480) -> source=(270,480) -> buffer=(480, 1080-270=810).
            Case(0, 1080, 1920, Point2D(270f, 480f), Point2D(480f, 810f)),
            Case(0, 1080, 1920, Point2D(540f, 960f), Point2D(960f, 540f)),
            // d=90: view=(300,400) -> source=(1080-400, 300) -> buffer=(300, 400).
            Case(90, 1920, 1080, Point2D(300f, 400f), Point2D(300f, 400f)),
            Case(90, 1920, 1080, Point2D(960f, 540f), Point2D(960f, 540f)),
            // d=180: view=(270,480) -> source=(810,1440) -> buffer=(1440, 270).
            Case(180, 1080, 1920, Point2D(270f, 480f), Point2D(1440f, 270f)),
            Case(180, 1080, 1920, Point2D(540f, 960f), Point2D(960f, 540f)),
            // d=270: view=(300,400) -> source=(400,1620) -> buffer=(1620, 680).
            Case(270, 1920, 1080, Point2D(300f, 400f), Point2D(1620f, 680f)),
            Case(270, 1920, 1080, Point2D(960f, 540f), Point2D(960f, 540f)),
        )
        for (c in cases) {
            val t = PreviewTransformCalculator.compute(
                viewWidth = c.viewW,
                viewHeight = c.viewH,
                bufferWidth = bufferW,
                bufferHeight = bufferH,
                sensorOrientation = 90,
                displayRotationDegrees = c.display,
                frontFacing = false,
            )!!
            assertPointNear(c.expectedBuffer, t.viewToBuffer(c.view), 0.1f)
        }
    }

    @Test
    fun backCameraPortraitCornersMapToHandDerivedBufferCorners() {
        val t = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        // view TL -> buffer BL, view TR -> buffer TL, view BL -> buffer BR, view BR -> buffer TR.
        assertPointNear(Point2D(0f, 1080f), t.viewToBuffer(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 0f), t.viewToBuffer(Point2D(1080f, 0f)), 0.1f)
        assertPointNear(Point2D(1920f, 1080f), t.viewToBuffer(Point2D(0f, 1920f)), 0.1f)
        assertPointNear(Point2D(1920f, 0f), t.viewToBuffer(Point2D(1080f, 1920f)), 0.1f)
        // Platform-aligned source (no app rotation for display 0).
        assertPointNear(Point2D(0f, 0f), t.sourceToView.map(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(1080f, 1920f), t.sourceToView.map(Point2D(1080f, 1920f)), 0.1f)
    }

    // ---------------------------------------------------------------------------------------------
    // Front camera: platform mirror is in natural source space, app transform has no mirror
    // ---------------------------------------------------------------------------------------------

    @Test
    fun frontCameraViewToBufferMatchesHandDerivedCoordinatesForAllDisplayRotations() {
        // s=270, buffer 1920x1080. Platform: clockwise 270 rotation gives (y_b, 1920-x_b), then
        // horizontal mirror in natural source (width 1080): source(x,y) = (1080-y_b, 1920-x_b).
        // Inverse: buffer(x,y) = (1920 - y_s, 1080 - x_s).
        // App view->source is the same as back: d=0 (u,v); d=90 (1080-v,u); d=180 (1080-u,1920-v);
        // d=270 (1920-v,u).
        data class Case(
            val display: Int,
            val viewW: Int,
            val viewH: Int,
            val view: Point2D,
            val expectedBuffer: Point2D,
        )

        val cases = listOf(
            // d=0: view=(270,480) -> source=(270,480) -> buffer=(1920-480=1440, 1080-270=810).
            Case(0, 1080, 1920, Point2D(270f, 480f), Point2D(1440f, 810f)),
            Case(0, 1080, 1920, Point2D(540f, 960f), Point2D(960f, 540f)),
            // d=90: view=(300,400) -> source=(680,300) -> buffer=(1920-300=1620, 1080-680=400).
            Case(90, 1920, 1080, Point2D(300f, 400f), Point2D(1620f, 400f)),
            Case(90, 1920, 1080, Point2D(960f, 540f), Point2D(960f, 540f)),
            // d=180: view=(270,480) -> source=(810,1440) -> buffer=(1920-1440=480, 1080-810=270).
            Case(180, 1080, 1920, Point2D(270f, 480f), Point2D(480f, 270f)),
            Case(180, 1080, 1920, Point2D(540f, 960f), Point2D(960f, 540f)),
            // d=270: view=(300,400) -> source=(400,1620) -> buffer=(1920-1620=300, 1080-400=680).
            Case(270, 1920, 1080, Point2D(300f, 400f), Point2D(300f, 680f)),
            Case(270, 1920, 1080, Point2D(960f, 540f), Point2D(960f, 540f)),
        )
        for (c in cases) {
            val t = PreviewTransformCalculator.compute(
                viewWidth = c.viewW,
                viewHeight = c.viewH,
                bufferWidth = bufferW,
                bufferHeight = bufferH,
                sensorOrientation = 270,
                displayRotationDegrees = c.display,
                frontFacing = true,
            )!!
            assertPointNear(c.expectedBuffer, t.viewToBuffer(c.view), 0.1f)
        }
    }

    @Test
    fun frontCameraViewCornersMapToHandDerivedBufferCornersForAllRotations() {
        val expected = mapOf(
            0 to listOf(
                Point2D(1920f, 1080f), // view TL
                Point2D(1920f, 0f), // view TR
                Point2D(0f, 1080f), // view BL
                Point2D(0f, 0f), // view BR
            ),
            90 to listOf(
                Point2D(1920f, 0f),
                Point2D(0f, 0f),
                Point2D(1920f, 1080f),
                Point2D(0f, 1080f),
            ),
            180 to listOf(
                Point2D(0f, 0f),
                Point2D(0f, 1080f),
                Point2D(1920f, 0f),
                Point2D(1920f, 1080f),
            ),
            270 to listOf(
                Point2D(0f, 1080f),
                Point2D(1920f, 1080f),
                Point2D(0f, 0f),
                Point2D(1920f, 0f),
            ),
        )
        for (d in listOf(0, 90, 180, 270)) {
            val landscape = d == 90 || d == 270
            val vw = if (landscape) 1920 else 1080
            val vh = if (landscape) 1080 else 1920
            val t = PreviewTransformCalculator.compute(vw, vh, bufferW, bufferH, 270, d, true)!!
            val viewCorners = listOf(
                Point2D(0f, 0f),
                Point2D(vw.toFloat(), 0f),
                Point2D(0f, vh.toFloat()),
                Point2D(vw.toFloat(), vh.toFloat()),
            )
            val exp = expected.getValue(d)
            for (i in viewCorners.indices) {
                assertPointNear(exp[i], t.viewToBuffer(viewCorners[i]), 0.1f)
            }
        }
    }

    @Test
    fun frontPlatformMirrorIsSeparatedFromRotationAndAppDoesNotMirrorAgain() {
        // Same sensor orientation isolates the front/back difference to the platform mirror.
        val front = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        val backSameSensor = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, false)!!

        // The app display transform (and TextureView matrix) is identical; no app-side mirror.
        assertEquals(backSameSensor.sourceToView, front.sourceToView)
        assertEquals(backSameSensor.textureViewMatrix, front.textureViewMatrix)
        assertNotEquals(backSameSensor.bufferToSource, front.bufferToSource)

        // sourceToView does not flip: source top-left stays view top-left at natural orientation.
        assertPointNear(Point2D(0f, 0f), front.sourceToView.map(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(1080f, 0f), front.sourceToView.map(Point2D(1080f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 1920f), front.sourceToView.map(Point2D(0f, 1920f)), 0.1f)
        assertPointNear(Point2D(1080f, 1920f), front.sourceToView.map(Point2D(1080f, 1920f)), 0.1f)

        // Same buffer point lands on horizontally mirrored source positions in natural space.
        val bufferPoint = Point2D(400f, 300f)
        val frontSource = front.bufferToSource.map(bufferPoint)
        val backSource = backSameSensor.bufferToSource.map(bufferPoint)
        assertNear(1080f, frontSource.x + backSource.x)
        assertNear(backSource.y, frontSource.y)
    }

    @Test
    fun frontAndBackWithTypicalSensorsUseDifferentBufferMappingsAtSameTap() {
        // Real-device sensor convention: back 90, front 270. At view (270,480) portrait:
        // back touches buffer (480, 810); front touches buffer (1440, 810).
        val back = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val front = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        assertPointNear(Point2D(480f, 810f), back.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        assertPointNear(Point2D(1440f, 810f), front.viewToBuffer(Point2D(270f, 480f)), 0.1f)
    }

    // ---------------------------------------------------------------------------------------------
    // Touch focus to sensor active array: front corners, symmetry, round-trip
    // ---------------------------------------------------------------------------------------------

    @Test
    fun frontTouchFocusCornersAndCenterMapToIndependentExpectedSensorCoordinates() {
        val active = SensorRect(0, 0, 1920, 1080)
        val t = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!

        // buffer -> active array is linear: sensor_x = round(bx/1920 * 1919),
        // sensor_y = round(by/1080 * 1079).
        assertEquals(SensorPoint(960, 540), t.viewToSensor(Point2D(540f, 960f), active))
        assertEquals(SensorPoint(1919, 1079), t.viewToSensor(Point2D(0f, 0f), active))
        assertEquals(SensorPoint(1919, 0), t.viewToSensor(Point2D(1080f, 0f), active))
        assertEquals(SensorPoint(0, 1079), t.viewToSensor(Point2D(0f, 1920f), active))
        assertEquals(SensorPoint(0, 0), t.viewToSensor(Point2D(1080f, 1920f), active))

        // Off-center: view (270,480) -> buffer (1440,810) -> sensor (round(.75*1919),  # round(.75*1079)).
        val offCenter = t.viewToSensor(Point2D(270f, 480f), active)!!
        assertEquals(1439, offCenter.x)
        assertEquals(809, offCenter.y)

        // All mapped points stay inside the active array.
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

        // Portrait front: view (100,300) -> buffer (1620, 980) -> sensor (1619, 979);
        // view (980,300) -> buffer (1620, 100) -> sensor (1619, 100). Same sensor x, mirrored y.
        val portrait = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        val left = portrait.viewToSensor(Point2D(100f, 300f), active)!!
        val right = portrait.viewToSensor(Point2D(980f, 300f), active)!!
        assertEquals(SensorPoint(1619, 979), left)
        assertEquals(SensorPoint(1619, 100), right)

        // Landscape front (d=90): view (100,400) -> buffer (1820,400) -> sensor (1819,400);
        // view (1820,400) -> buffer (100,400) -> sensor (100,400). Mirror is horizontal in view.
        val landscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 270, 90, true)!!
        val leftL = landscape.viewToSensor(Point2D(100f, 400f), active)!!
        val rightL = landscape.viewToSensor(Point2D(1820f, 400f), active)!!
        assertEquals(SensorPoint(1819, 400), leftL)
        assertEquals(SensorPoint(100, 400), rightL)

        // Back camera at the same landscape tap is not mirrored: view (100,400) -> sensor (100,400).
        val back = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertEquals(SensorPoint(100, 400), back.viewToSensor(Point2D(100f, 400f), active))
    }

    @Test
    fun forwardAndInverseMappingsAgreeForFrontAndBackAcrossRotations() {
        val active = SensorRect(0, 0, 4000, 3000)
        val sensors = listOf(90 to false, 270 to true)
        for ((sensor, front) in sensors) {
            for (display in listOf(0, 90, 180, 270)) {
                val landscape = display == 90 || display == 270
                val vw = if (landscape) 1920 else 1080
                val vh = if (landscape) 1080 else 1920
                val t = PreviewTransformCalculator.compute(vw, vh, bufferW, bufferH, sensor, display, front)!!
                val points = listOf(
                    Point2D(vw / 2f, vh / 2f),
                    Point2D(vw * 0.25f, vh * 0.25f),
                    Point2D(vw * 0.75f, vh * 0.25f),
                    Point2D(vw * 0.25f, vh * 0.75f),
                    Point2D(vw * 0.75f, vh * 0.75f),
                )
                for (vp in points) {
                    val bp = t.viewToBuffer(vp)
                    assertPointNear(vp, t.bufferToView(bp), 0.1f)
                    val sp = t.viewToSensor(vp, active)!!
                    assertTrue(sp.x in 0..3999 && sp.y in 0..2999)
                    val backToView = t.sensorToView(sp, active)!!
                    assertPointNear(vp, backToView, 2.5f)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // TextureView matrix: independent expected values, rotation changes, camera switch
    // ---------------------------------------------------------------------------------------------

    @Test
    fun textureViewMatrixHasHandDerivedCornerMappingForPortraitLandscapeAndFront() {
        // Back portrait natural: platform source 1080x1920 fills 1080x1920 view -> identity.
        val backPortrait = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val values = backPortrait.textureViewMatrix.toAndroidMatrixValues()
        assertNear(1f, values[0]); assertNear(0f, values[1]); assertNear(0f, values[2])
        assertNear(0f, values[3]); assertNear(1f, values[4]); assertNear(0f, values[5])

        // Back landscape d=90: default view corner mapping rotates the contents CCW 90:
        // TL->BL(0,1080), TR->TL(0,0), BL->BR(1920,1080), BR->TR(1920,0).
        val backLandscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertPointNear(Point2D(0f, 1080f), backLandscape.textureViewMatrix.map(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 0f), backLandscape.textureViewMatrix.map(Point2D(1920f, 0f)), 0.1f)
        assertPointNear(Point2D(1920f, 1080f), backLandscape.textureViewMatrix.map(Point2D(0f, 1080f)), 0.1f)
        assertPointNear(Point2D(1920f, 0f), backLandscape.textureViewMatrix.map(Point2D(1920f, 1080f)), 0.1f)

        // Front s=270, d=90, landscape view: the app matrix depends only on source size and display
        // rotation (front mirror is already in the platform source), so its corners match the back
        // landscape mapping: TL->BL(0,1080), TR->TL(0,0), BL->BR(1920,1080), BR->TR(1920,0).
        val frontLandscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 270, 90, true)!!
        assertPointNear(Point2D(0f, 1080f), frontLandscape.textureViewMatrix.map(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 0f), frontLandscape.textureViewMatrix.map(Point2D(1920f, 0f)), 0.1f)
        assertPointNear(Point2D(1920f, 1080f), frontLandscape.textureViewMatrix.map(Point2D(0f, 1080f)), 0.1f)
        assertPointNear(Point2D(1920f, 0f), frontLandscape.textureViewMatrix.map(Point2D(1920f, 1080f)), 0.1f)
        // App matrix for the same sensor orientation/display is identical front vs back.
        val backSameSensor = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 270, 90, false)!!
        assertEquals(backSameSensor.textureViewMatrix, frontLandscape.textureViewMatrix)
    }

    @Test
    fun displayRotationChangeUpdatesMappingAndCameraSwitchDoesNotReuseOldTransform() {
        // Rotation change: portrait vs landscape transform differ and map independent points.
        val portrait = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val landscape = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertNotEquals(portrait.textureViewMatrix, landscape.textureViewMatrix)
        assertNotEquals(portrait.bufferToView, landscape.bufferToView)

        // Camera switch back -> front must use the newly computed mapping, never the old matrix.
        val back = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        val front = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 270, 0, true)!!
        assertNotEquals(back.viewToBuffer(Point2D(270f, 480f)), front.viewToBuffer(Point2D(270f, 480f)))
        assertPointNear(Point2D(480f, 810f), back.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        assertPointNear(Point2D(1440f, 810f), front.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        // Recomputing the old parameters yields the old transform (no shared mutable state).
        val backAgain = PreviewTransformCalculator.compute(1080, 1920, bufferW, bufferH, 90, 0, false)!!
        assertEquals(back, backAgain)
    }

    // ---------------------------------------------------------------------------------------------
    // Aspect ratios: 16:9 and 4:3, back and front, uniform center crop
    // ---------------------------------------------------------------------------------------------

    @Test
    fun sixteenByNinePreviewCenterCropsUniformlyWithIndependentTouchCoordinates() {
        // Back 4096x2304 (16:9), sensor 90 -> source 2304x4096 portrait; view 1080x2400.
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

        // Front 4096x2304 sensor 270: same app crop; platform mirror flips buffer x.
        // view TL -> source (230.4, 0) -> buffer (4096-0=4096, 2304-230.4=2073.6).
        val front = PreviewTransformCalculator.compute(1080, 2400, 4096, 2304, 270, 0, true)!!
        assertNear(2400f / 4096f, front.scale)
        assertPointNear(Point2D(2048f, 1152f), front.viewToBuffer(Point2D(540f, 1200f)), 0.5f)
        assertPointNear(Point2D(4096f, 2073.6f), front.viewToBuffer(Point2D(0f, 0f)), 0.5f)
        assertUniformScale(front, 500f, 500f)
    }

    @Test
    fun fourByThreePreviewCenterCropsUniformlyWithIndependentTouchCoordinates() {
        // Back 4000x3000 (4:3), sensor 90 -> source 3000x4000 portrait; view 1080x1920.
        // scale = max(1080/3000=0.36, 1920/4000=0.48) = 0.48.
        // view TL -> source (1500-1125=375, 0) -> buffer (0, 3000-375=2625).
        val back = PreviewTransformCalculator.compute(1080, 1920, 4000, 3000, 90, 0, false)!!
        assertEquals(3000, back.sourceWidth)
        assertEquals(4000, back.sourceHeight)
        assertNear(0.48f, back.scale)
        assertUniformScale(back, 600f, 600f)
        assertPointNear(Point2D(540f, 960f), back.sourceToView.map(Point2D(1500f, 2000f)), 0.1f)
        assertPointNear(Point2D(2000f, 1500f), back.viewToBuffer(Point2D(540f, 960f)), 0.5f)
        assertPointNear(Point2D(0f, 2625f), back.viewToBuffer(Point2D(0f, 0f)), 0.5f)

        // Front 4000x3000 sensor 270: view TL -> source (375,0) -> buffer (4000, 2625).
        val front = PreviewTransformCalculator.compute(1080, 1920, 4000, 3000, 270, 0, true)!!
        assertNear(0.48f, front.scale)
        assertUniformScale(front, 600f, 600f)
        assertPointNear(Point2D(2000f, 1500f), front.viewToBuffer(Point2D(540f, 960f)), 0.5f)
        assertPointNear(Point2D(4000f, 2625f), front.viewToBuffer(Point2D(0f, 0f)), 0.5f)
    }

    @Test
    fun matchingAspectLandscapeViewportHasNoStretchAcrossRotations() {
        // Back buffer 1920x1080, sensor 90, display 90 -> source 1080x1920, comp 270.
        val matching = PreviewTransformCalculator.compute(1920, 1080, bufferW, bufferH, 90, 90, false)!!
        assertNear(1f, matching.scale)
        assertUniformScale(matching, 400f, 400f)

        // Wider viewport 2400x1080 crops horizontally with uniform scale 1.25.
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
