package com.lingmou.aicamera.camera

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the full preview chain:
 *
 *   buffer -> platformTextureTransform (SurfaceTexture) -> displayTransform (app) -> view
 *   view -> inverse(displayTransform) -> inverse(platformTextureTransform) -> buffer -> active array
 *
 * Independent expectations are derived from the official Camera2 preview rules and from the
 * documented SurfaceTexture/GLConsumer matrix layout; production matrix helpers are not used to
 * compute expected coordinates.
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

    // ---------------------------------------------------------------------------------------------
    // Independent reference implementation (test only)
    // ---------------------------------------------------------------------------------------------

    private fun normalizeDeg(degrees: Int): Int {
        val mod = degrees % 360
        return if (mod < 0) mod + 360 else mod
    }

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

    /** Official rule: back CW sensor; front CCW sensor; optionally horizontal mirror in natural source. */
    private fun referenceBufferToSource(
        point: Point2D,
        w: Int,
        h: Int,
        sensor: Int,
        front: Boolean,
        includeFrontMirror: Boolean,
    ): Point2D {
        val s = normalizeDeg(sensor)
        val rotationDegrees = if (front) normalizeDeg(-s) else s
        val rotated = rotatePointCw(point.x, point.y, w, h, rotationDegrees)
        if (!front || !includeFrontMirror) return rotated
        val sourceW = referenceSourceSize(w, h, s).first
        return Point2D(sourceW - rotated.x, rotated.y)
    }

    /** Desired total buffer -> view mapping: official source (with one front mirror) + display transform. */
    private fun referenceDesiredBufferToView(
        bp: Point2D,
        viewW: Int,
        viewH: Int,
        w: Int,
        h: Int,
        sensor: Int,
        display: Int,
        front: Boolean,
    ): Point2D {
        val (sw, sh) = referenceSourceSize(w, h, sensor)
        val sp = referenceBufferToSource(bp, w, h, sensor, front, includeFrontMirror = front)
        val d = normalizeDeg(display)
        val (ow, oh) = if (d == 90 || d == 270) sh to sw else sw to sh
        val scale = maxOf(viewW.toFloat() / ow, viewH.toFloat() / oh)
        val dx = sp.x - sw / 2f
        val dy = sp.y - sh / 2f
        val rotated = rotateVectorCw(dx, dy, normalizeDeg(-d))
        return Point2D(viewW / 2f + scale * rotated.x, viewH / 2f + scale * rotated.y)
    }

    private fun referenceViewSizeFor(sensor: Int, display: Int): Pair<Int, Int> {
        val (sw, sh) = referenceSourceSize(bufferW, bufferH, sensor)
        val d = normalizeDeg(display)
        return if (d == 90 || d == 270) sh to sw else sw to sh
    }

    private fun applyAffine(m: AffineMatrix, p: Point2D): Point2D =
        Point2D(
            m.scaleX * p.x + m.skewX * p.y + m.translateX,
            m.skewY * p.x + m.scaleY * p.y + m.translateY,
        )

    // ---------------------------------------------------------------------------------------------
    // Synthetic SurfaceTexture matrices (column-major GL 4x4), derived from GLConsumer convention:
    // input (s,t) in GL bottom-left coords -> sampling (u,v) in buffer memory top-left coords.
    // ---------------------------------------------------------------------------------------------

    private fun matrix(
        m0: Float, m1: Float, m4: Float, m5: Float, m12: Float, m13: Float,
    ): FloatArray = floatArrayOf(
        m0, m1, 0f, 0f,
        m4, m5, 0f, 0f,
        0f, 0f, 1f, 0f,
        m12, m13, 0f, 1f,
    )

    // No platform transform: A(s,t) = (s, 1-t) -> buffer identity.
    private val mNoPlatform = matrix(1f, 0f, 0f, -1f, 0f, 1f)
    // 90 clockwise display of buffer: A(s,t) = (1-t, 1-s) -> buffer->source = (H-y, x).
    private val mRot90 = matrix(0f, -1f, -1f, 0f, 1f, 1f)
    // 180: A(s,t) = (1-s, t) -> buffer->source = (W-x, H-y).
    private val mRot180 = matrix(-1f, 0f, 0f, 1f, 1f, 0f)
    // 270: A(s,t) = (t, s) -> buffer->source = (y, W-x).
    private val mRot270 = matrix(0f, 1f, 1f, 0f, 0f, 0f)
    // Horizontal mirror only: A(s,t) = (1-s, 1-t) -> buffer->source = (W-x, y).
    private val mMirrorH = matrix(-1f, 0f, 0f, -1f, 1f, 1f)
    // 90 clockwise + horizontal mirror: A(s,t) = (1-t, s) -> buffer->source = (y, x)
    // (matches official front sensor 270 platform transform: CCW 270 = CW 90, then mirror once).
    private val mRot90Mirror = matrix(0f, 1f, -1f, 0f, 1f, 0f)

    private fun platformFrom(matrix: FloatArray): PlatformTextureTransform =
        PlatformTextureTransformParser.fromSurfaceTextureMatrix(matrix, bufferW, bufferH)!!

    private fun platformPoint(
        matrix: FloatArray,
        bp: Point2D,
    ): Point2D = when (matrix) {
        mNoPlatform -> Point2D(bp.x, bp.y)
        mRot90 -> Point2D(bufferH - bp.y, bp.x)
        mRot180 -> Point2D(bufferW - bp.x, bufferH - bp.y)
        mRot270 -> Point2D(bp.y, bufferW - bp.x)
        mMirrorH -> Point2D(bufferW - bp.x, bp.y)
        mRot90Mirror -> Point2D(bp.y, bp.x)
        else -> error("unknown synthetic matrix")
    }

    private fun platformSize(matrix: FloatArray): Pair<Int, Int> =
        if (matrix === mRot90 || matrix === mRot270 || matrix === mRot90Mirror) {
            bufferH to bufferW
        } else {
            bufferW to bufferH
        }

    // ---------------------------------------------------------------------------------------------
    // Basic math helpers
    // ---------------------------------------------------------------------------------------------

    @Test
    fun platformSourceDimensionsSwapForSensor90And270Only() {
        assertEquals(1080 to 1920, PreviewTransformCalculator.sourceSize(1920, 1080, 90))
        assertEquals(1080 to 1920, PreviewTransformCalculator.sourceSize(1920, 1080, 270))
        assertEquals(1920 to 1080, PreviewTransformCalculator.sourceSize(1920, 1080, 0))
        assertEquals(1920 to 1080, PreviewTransformCalculator.sourceSize(1920, 1080, 180))
    }

    @Test
    fun displayCompensationIsCounterClockwiseDisplayRotation() {
        assertEquals(0, PreviewTransformCalculator.displayCompensationDegrees(0))
        assertEquals(270, PreviewTransformCalculator.displayCompensationDegrees(90))
        assertEquals(180, PreviewTransformCalculator.displayCompensationDegrees(180))
        assertEquals(90, PreviewTransformCalculator.displayCompensationDegrees(270))
        assertEquals(270, PreviewTransformCalculator.normalizeDegrees(-90))
    }

    @Test
    fun relativeRotationUsesClockwiseForBackAndCounterClockwiseForFrontSensor() {
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(90, 0, false))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(90, 90, false))
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(270, 0, true))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(270, 90, true))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(90, 0, true))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(0, 0, true))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(180, 0, true))
    }

    // ---------------------------------------------------------------------------------------------
    // SurfaceTexture transform parser
    // ---------------------------------------------------------------------------------------------

    @Test
    fun parserConvertsDocumentedSurfaceTextureMatricesToPlatformTransforms() {
        data class Case(
            val matrix: FloatArray,
            val expectedDims: Pair<Int, Int>,
            val expectedPoint: Point2D,
            val inputPoint: Point2D,
            val mirrored: Boolean,
        )
        val cases = listOf(
            Case(mNoPlatform, bufferW to bufferH, Point2D(400f, 300f), Point2D(400f, 300f), false),
            Case(mRot90, bufferH to bufferW, Point2D(1080f - 300f, 400f), Point2D(400f, 300f), false),
            Case(mRot180, bufferW to bufferH, Point2D(1920f - 400f, 1080f - 300f), Point2D(400f, 300f), false),
            Case(mRot270, bufferH to bufferW, Point2D(300f, 1920f - 400f), Point2D(400f, 300f), false),
            Case(mMirrorH, bufferW to bufferH, Point2D(1920f - 400f, 300f), Point2D(400f, 300f), true),
            Case(mRot90Mirror, bufferH to bufferW, Point2D(300f, 400f), Point2D(400f, 300f), true),
        )
        for (c in cases) {
            val parsed = platformFrom(c.matrix)
            assertEquals(c.expectedDims.first, parsed.sourceWidth)
            assertEquals(c.expectedDims.second, parsed.sourceHeight)
            assertEquals(c.mirrored, parsed.mirrored)
            assertTrue(parsed.fromSurfaceTexture)
            assertTrue(parsed.isCompatibleWith(bufferW, bufferH))
            assertPointNear(c.expectedPoint, parsed.bufferToSource.map(c.inputPoint), 0.1f)
        }
        // Front 270 platform transform (CW90 + mirror) gives the official desired single mirror (y,x).
        val front270 = platformFrom(mRot90Mirror)
        assertPointNear(Point2D(0f, 0f), front270.bufferToSource.map(Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 1920f), front270.bufferToSource.map(Point2D(1920f, 0f)), 0.1f)
        assertPointNear(Point2D(1080f, 0f), front270.bufferToSource.map(Point2D(0f, 1080f)), 0.1f)
    }

    @Test
    fun parserRejectsMalformedMatrices() {
        assertNull(PlatformTextureTransformParser.fromSurfaceTextureMatrix(FloatArray(10), 1920, 1080))
        assertNull(
            PlatformTextureTransformParser.fromSurfaceTextureMatrix(FloatArray(16), 1920, 1080),
        )
        assertNull(
            PlatformTextureTransformParser.fromSurfaceTextureMatrix(mNoPlatform, 0, 1080),
        )
        val nan = mNoPlatform.copyOf().also { it[0] = Float.NaN }
        assertNull(PlatformTextureTransformParser.fromSurfaceTextureMatrix(nan, 1920, 1080))
        assertNull(PreviewTransformCalculator.compute(0, 1920, bufferW, bufferH, 90, 0, false))
        assertNull(PreviewTransformCalculator.compute(1080, 1920, bufferW, -1, 90, 0, false))
    }

    // ---------------------------------------------------------------------------------------------
    // Full desired totals: independent official expectations across front/back x 4 sensors x 4 displays
    // ---------------------------------------------------------------------------------------------

    @Test
    fun desiredTotalMatchesOfficialRuleForAllSensorsDisplaysAndFacings() {
        for (front in listOf(false, true)) {
            for (sensor in listOf(0, 90, 180, 270)) {
                for (display in listOf(0, 90, 180, 270)) {
                    val (vw, vh) = referenceViewSizeFor(sensor, display)
                    // platformTransform = null exercises the fallback; assumePlatformFrontMirror true
                    // makes the fallback platform transform equal the official one. The final total
                    // (bufferToView) must always be the desired official mapping.
                    val t = PreviewTransformCalculator.compute(
                        vw, vh, bufferW, bufferH, sensor, display, front,
                        platformTransform = null,
                        assumePlatformFrontMirror = front,
                    )!!
                    val probes = listOf(
                        Point2D(0f, 0f),
                        Point2D(bufferW.toFloat(), 0f),
                        Point2D(0f, bufferH.toFloat()),
                        Point2D(bufferW.toFloat(), bufferH.toFloat()),
                        Point2D(400f, 300f),
                        Point2D(960f, 540f),
                    )
                    for (bp in probes) {
                        val expectedView = referenceDesiredBufferToView(
                            bp, vw, vh, bufferW, bufferH, sensor, display, front,
                        )
                        assertPointNear(expectedView, t.bufferToView(bp), 0.2f)
                        val back = t.viewToBuffer(expectedView)
                        assertPointNear(bp, back, 0.2f)
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Real platform matrix participation: total is invariant, app matrix adapts
    // ---------------------------------------------------------------------------------------------

    @Test
    fun textureViewMatrixWithPlatformTransformAlwaysProducesDesiredOfficialDisplay() {
        data class Case(
            val front: Boolean,
            val sensor: Int,
            val display: Int,
            val officialMatrix: FloatArray,
        )
        val cases = listOf(
            Case(false, 90, 0, mRot90),
            Case(false, 90, 90, mRot90),
            Case(true, 270, 0, mRot90Mirror),
            Case(true, 270, 90, mRot90Mirror),
            Case(false, 0, 0, mNoPlatform),
            Case(true, 0, 0, mMirrorH),
        )
        val variants = listOf(mNoPlatform, mRot90, mRot180, mRot270, mMirrorH, mRot90Mirror)
        for (c in cases) {
            val (vw, vh) = referenceViewSizeFor(c.sensor, c.display)
            for (variant in variants) {
                val platform = platformFrom(variant)
                val t = PreviewTransformCalculator.compute(
                    vw, vh, bufferW, bufferH, c.sensor, c.display, c.front,
                    platformTransform = platform,
                    assumePlatformFrontMirror = true,
                )!!
                // Desired total mapping is invariant regardless of what the platform transform is.
                for (bp in listOf(
                    Point2D(0f, 0f),
                    Point2D(bufferW.toFloat(), 0f),
                    Point2D(0f, bufferH.toFloat()),
                    Point2D(bufferW.toFloat(), bufferH.toFloat()),
                    Point2D(400f, 300f),
                )) {
                    val expectedView = referenceDesiredBufferToView(
                        bp, vw, vh, bufferW, bufferH, c.sensor, c.display, c.front,
                    )
                    assertPointNear(expectedView, t.bufferToView(bp), 0.2f)
                    // Apply the app TextureView matrix the way TextureView does: default stretch of
                    // platform source -> view, then textureViewMatrix.
                    val ps = platformPoint(variant, bp)
                    val psize = platformSize(variant)
                    val defaultView = Point2D(
                        ps.x / psize.first * vw,
                        ps.y / psize.second * vh,
                    )
                    val mappedByMatrix = applyAffine(t.textureViewMatrix, defaultView)
                    assertPointNear(expectedView, mappedByMatrix, 0.5f)
                    assertPointNear(bp, t.viewToBuffer(expectedView), 0.5f)
                }
                // App display source is the platform source: inverse chain view -> platform -> buffer.
                val viewSample = Point2D(vw * 0.3f, vh * 0.4f)
                val platformPointFromView = applyAffine(t.viewToDisplaySource, viewSample)
                val bufferViaChain = t.platformSourceToBuffer.map(platformPointFromView)
                assertPointNear(t.viewToBuffer(viewSample), bufferViaChain, 0.4f)
            }
            // When the platform provides the official transform, the app matrix is only display
            // rotation/crop; no repeated sensor rotation or mirror.
            val official = platformFrom(c.officialMatrix)
            val tOfficial = PreviewTransformCalculator.compute(
                vw, vh, bufferW, bufferH, c.sensor, c.display, c.front,
                platformTransform = official,
                assumePlatformFrontMirror = true,
            )!!
            val ps = platformPoint(c.officialMatrix, Point2D(bufferW / 2f, bufferH / 2f))
            val psize = platformSize(c.officialMatrix)
            val defaultCenter = Point2D(ps.x / psize.first * vw, ps.y / psize.second * vh)
            assertPointNear(Point2D(vw / 2f, vh / 2f), applyAffine(tOfficial.textureViewMatrix, defaultCenter), 0.5f)
        }
    }

    @Test
    fun officialPlatformTransformLeavesOnlyDisplayCompensationInAppMatrix() {
        // Back 90, portrait view 1080x1920, platform rot90 source 1080x1920 = view: V = identity.
        val backPortrait = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, false,
            platformTransform = platformFrom(mRot90),
        )!!
        assertPointNear(Point2D(0f, 0f), applyAffine(backPortrait.textureViewMatrix, Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(1080f, 0f), applyAffine(backPortrait.textureViewMatrix, Point2D(1080f, 0f)), 0.1f)
        assertPointNear(Point2D(0f, 1920f), applyAffine(backPortrait.textureViewMatrix, Point2D(0f, 1920f)), 0.1f)
        assertPointNear(Point2D(1080f, 1920f), applyAffine(backPortrait.textureViewMatrix, Point2D(1080f, 1920f)), 0.1f)

        // Front 270 platform already mirrored: V is identity too (no app mirror).
        val frontPortrait = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mRot90Mirror),
        )!!
        assertTrue(frontPortrait.platformMirrored)
        assertPointNear(Point2D(0f, 0f), applyAffine(frontPortrait.textureViewMatrix, Point2D(0f, 0f)), 0.1f)
        assertPointNear(Point2D(1080f, 0f), applyAffine(frontPortrait.textureViewMatrix, Point2D(1080f, 0f)), 0.1f)

        // Back landscape display 90: V rotates the default content CCW 90 (corner check).
        val backLandscape = PreviewTransformCalculator.compute(
            1920, 1080, bufferW, bufferH, 90, 90, false,
            platformTransform = platformFrom(mRot90),
        )!!
        assertPointNear(Point2D(0f, 1080f), applyAffine(backLandscape.textureViewMatrix, Point2D(0f, 0f)), 0.2f)
        assertPointNear(Point2D(0f, 0f), applyAffine(backLandscape.textureViewMatrix, Point2D(1920f, 0f)), 0.2f)
        assertPointNear(Point2D(1920f, 1080f), applyAffine(backLandscape.textureViewMatrix, Point2D(0f, 1080f)), 0.2f)
        assertPointNear(Point2D(1920f, 0f), applyAffine(backLandscape.textureViewMatrix, Point2D(1920f, 1080f)), 0.2f)
    }

    @Test
    fun platformTransformWithMismatchedBufferSizeIsIgnored() {
        val wrong = PlatformTextureTransformParser.fromSurfaceTextureMatrix(mRot90, 1280, 720)!!
        val t = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, false,
            platformTransform = wrong,
            assumePlatformFrontMirror = false,
        )!!
        assertFalse(t.platformFromSurfaceTexture)
        assertPointNear(Point2D(480f, 810f), t.viewToBuffer(Point2D(270f, 480f)), 0.1f)
    }

    // ---------------------------------------------------------------------------------------------
    // Mirror policy: API 33+ vs API 30-32, and single mirror guarantee
    // ---------------------------------------------------------------------------------------------

    @Test
    fun api33AndApi30FallbackMirrorPoliciesMatchExpectations() {
        // API 33+: platform mirror expected before observation; API 30-32: app mirrors until measured.
        assertTrue(PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(33, true))
        assertTrue(PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(34, true))
        assertFalse(PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(32, true))
        assertFalse(PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(30, true))
        assertFalse(PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(33, false))
        assertFalse(PreviewMirrorPolicy.appMirrorRequired(true, true))
        assertTrue(PreviewMirrorPolicy.appMirrorRequired(true, false))
        assertFalse(PreviewMirrorPolicy.appMirrorRequired(false, false))

        // Front 270, portrait view 1080x1920, no platform matrix observed yet.
        val api33 = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = null,
            assumePlatformFrontMirror = PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(33, true),
        )!!
        val api30 = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = null,
            assumePlatformFrontMirror = PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(30, true),
        )!!
        // API 33+ fallback assumes platform mirrored -> app matrix is identity (no app mirror).
        assertPointNear(Point2D(100f, 200f), applyAffine(api33.textureViewMatrix, Point2D(100f, 200f)), 0.1f)
        // API 30-32 fallback applies the mirror in the app view matrix: x -> 1080 - x.
        assertPointNear(Point2D(980f, 200f), applyAffine(api30.textureViewMatrix, Point2D(100f, 200f)), 0.1f)
        assertTrue(api33.platformMirrored)
        assertFalse(api30.platformMirrored)
        // Both totals are the same desired official mapping (front view (x,y) -> buffer (y,x)).
        for (t in listOf(api33, api30)) {
            assertPointNear(Point2D(0f, 0f), t.viewToBuffer(Point2D(0f, 0f)), 0.2f)
            assertPointNear(Point2D(1080f, 0f), t.viewToBuffer(Point2D(0f, 1080f)), 0.2f) // view TR -> buffer BL
            assertPointNear(Point2D(0f, 1920f), t.viewToBuffer(Point2D(1920f, 0f)), 0.2f)
            assertPointNear(Point2D(1080f, 1920f), t.viewToBuffer(Point2D(1920f, 1080f)), 0.2f)
            assertEquals(SensorPoint(960, 540), t.viewToSensor(Point2D(540f, 960f), SensorRect(0, 0, 1920, 1080)))
        }

        // API 30-32 after observing an already-mirrored platform transform: app mirror disappears.
        val observedMirrored = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mRot90Mirror),
            assumePlatformFrontMirror = false,
        )!!
        assertTrue(observedMirrored.platformMirrored)
        assertTrue(observedMirrored.platformFromSurfaceTexture)
        assertPointNear(Point2D(100f, 200f), applyAffine(observedMirrored.textureViewMatrix, Point2D(100f, 200f)), 0.1f)
        // API 33+ with an unexpectedly unmirrored platform transform: app supplies the mirror.
        val observedUnmirrored = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mRot90),
            assumePlatformFrontMirror = true,
        )!!
        assertFalse(observedUnmirrored.platformMirrored)
        assertPointNear(Point2D(980f, 200f), applyAffine(observedUnmirrored.textureViewMatrix, Point2D(100f, 200f)), 0.1f)
        assertPointNear(Point2D(0f, 0f), observedUnmirrored.viewToBuffer(Point2D(0f, 0f)), 0.2f)
    }

    // ---------------------------------------------------------------------------------------------
    // Touch focus: corners, center, symmetry, crop region
    // ---------------------------------------------------------------------------------------------

    @Test
    fun frontTouchFocusCornersCenterAndSymmetryUseSharedChain() {
        val active = SensorRect(0, 0, 1920, 1080)
        val official = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mRot90Mirror),
        )!!
        val noPlatform = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mNoPlatform),
        )!!
        for (t in listOf(official, noPlatform)) {
            assertEquals(SensorPoint(960, 540), t.viewToSensor(Point2D(540f, 960f), active))
            assertEquals(SensorPoint(0, 0), t.viewToSensor(Point2D(0f, 0f), active))
            assertEquals(SensorPoint(0, 1079), t.viewToSensor(Point2D(1080f, 0f), active))
            assertEquals(SensorPoint(1919, 0), t.viewToSensor(Point2D(0f, 1920f), active))
            assertEquals(SensorPoint(1919, 1079), t.viewToSensor(Point2D(1080f, 1920f), active))
            // Off-center: view (270,480) -> buffer (480,270) -> sensor (480,270).
            assertEquals(SensorPoint(480, 270), t.viewToSensor(Point2D(270f, 480f), active))
            // Left/right symmetric points.
            assertEquals(SensorPoint(300, 100), t.viewToSensor(Point2D(100f, 300f), active))
            assertEquals(SensorPoint(300, 979), t.viewToSensor(Point2D(980f, 300f), active))
        }
    }

    @Test
    fun backTouchFocusCornersCenterAndSymmetryUseSharedChain() {
        val active = SensorRect(0, 0, 1920, 1080)
        val t = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, false,
            platformTransform = platformFrom(mRot90),
        )!!
        assertEquals(SensorPoint(960, 540), t.viewToSensor(Point2D(540f, 960f), active))
        // view TL -> buffer (0,1080) -> sensor (0,1079); TR -> buffer (0,0); BL -> (1920,1080); BR -> (1920,0).
        assertEquals(SensorPoint(0, 1079), t.viewToSensor(Point2D(0f, 0f), active))
        assertEquals(SensorPoint(0, 0), t.viewToSensor(Point2D(1080f, 0f), active))
        assertEquals(SensorPoint(1919, 1079), t.viewToSensor(Point2D(0f, 1920f), active))
        assertEquals(SensorPoint(1919, 0), t.viewToSensor(Point2D(1080f, 1920f), active))
        assertEquals(SensorPoint(480, 809), t.viewToSensor(Point2D(270f, 480f), active))
        assertEquals(SensorPoint(300, 979), t.viewToSensor(Point2D(100f, 300f), active))
        assertEquals(SensorPoint(300, 100), t.viewToSensor(Point2D(980f, 300f), active))
    }

    @Test
    fun nonFullArrayCropRegionMapsTouchIntoDisplayedCrop() {
        val active = SensorRect(0, 0, 4000, 3000)
        val crop = SensorRect(1000, 750, 3000, 2250) // 2x center crop
        val back = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, false,
            platformTransform = platformFrom(mRot90),
        )!!
        // view TL -> buffer (0,1080) -> normalized (0,1) -> crop (1000, 2249), not full-array (0,2999).
        val tlCrop = back.viewToSensor(Point2D(0f, 0f), active, cropRegion = crop)!!
        assertEquals(SensorPoint(1000, 2249), tlCrop)
        val tlFull = back.viewToSensor(Point2D(0f, 0f), active, cropRegion = null)!!
        assertEquals(SensorPoint(0, 2999), tlFull)
        assertNotEquals(tlFull, tlCrop)
        // view TR -> buffer (0,0) -> crop top-left.
        assertEquals(SensorPoint(1000, 750), back.viewToSensor(Point2D(1080f, 0f), active, cropRegion = crop))
        // Center maps to crop center.
        val center = back.viewToSensor(Point2D(540f, 960f), active, cropRegion = crop)!!
        assertTrue(abs(center.x - 1999) <= 1 && abs(center.y - 1499) <= 1)
        // sensorToView is the inverse inside the crop: crop top-left (buffer (0,0)) is view TR
        // for back sensor 90; crop bottom-left (buffer (0,H)) is view TL; center maps to center.
        assertPointNear(Point2D(1080f, 0f), back.sensorToView(SensorPoint(1000, 750), active, crop)!!, 1.5f)
        assertPointNear(Point2D(0f, 0f), back.sensorToView(SensorPoint(1000, 2249), active, crop)!!, 1.5f)
        assertPointNear(Point2D(540f, 960f), back.sensorToView(center, active, crop)!!, 1.5f)

        // Front with the same crop: view TL -> buffer (0,0) -> crop top-left.
        val front = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mRot90Mirror),
        )!!
        assertEquals(SensorPoint(1000, 750), front.viewToSensor(Point2D(0f, 0f), active, cropRegion = crop))
        assertEquals(SensorPoint(2999, 2249), front.viewToSensor(Point2D(1080f, 1920f), active, cropRegion = crop))

        // Invalid crop falls back to the active array.
        assertEquals(
            back.viewToSensor(Point2D(0f, 0f), active, cropRegion = SensorRect(0, 0, 0, 0)),
            tlFull,
        )
        // Crop outside active array is clamped: right/bottom limited, left/top clamped.
        val clamped = TouchFocusMapper.clampCropRegion(SensorRect(-50, -50, 5000, 5000), active)
        assertEquals(SensorRect(0, 0, 4000, 3000), clamped)
    }

    @Test
    fun sixteenByNineAndFourByThreeCenterCropWithOfficialChain() {
        // 16:9 back 4096x2304 sensor 90 view 1080x2400; scale 2400/4096.
        val back169 = PreviewTransformCalculator.compute(
            1080, 2400, 4096, 2304, 90, 0, false,
            platformTransform = PlatformTextureTransformParser.expected(4096, 2304, 90, false, false),
        )!!
        assertNear(2400f / 4096f, back169.scale)
        assertPointNear(Point2D(0f, 2073.6f), back169.viewToBuffer(Point2D(0f, 0f)), 0.6f)
        assertPointNear(Point2D(2048f, 1152f), back169.viewToBuffer(Point2D(540f, 1200f)), 0.6f)
        // 16:9 front 4096x2304 sensor 270: desired front mirror gives view TL -> buffer (0,230.4).
        val front169 = PreviewTransformCalculator.compute(
            1080, 2400, 4096, 2304, 270, 0, true,
            platformTransform = PlatformTextureTransformParser.expected(4096, 2304, 270, true, true),
        )!!
        assertPointNear(Point2D(0f, 230.4f), front169.viewToBuffer(Point2D(0f, 0f)), 0.6f)

        // 4:3 back 4000x3000 sensor 90 view 1080x1920; scale 0.48 -> view TL -> buffer (0,2625).
        val back43 = PreviewTransformCalculator.compute(
            1080, 1920, 4000, 3000, 90, 0, false,
            platformTransform = PlatformTextureTransformParser.expected(4000, 3000, 90, false, false),
        )!!
        assertNear(0.48f, back43.scale)
        assertPointNear(Point2D(0f, 2625f), back43.viewToBuffer(Point2D(0f, 0f)), 0.6f)
        // 4:3 front: view TL -> buffer (0,375).
        val front43 = PreviewTransformCalculator.compute(
            1080, 1920, 4000, 3000, 270, 0, true,
            platformTransform = PlatformTextureTransformParser.expected(4000, 3000, 270, true, true),
        )!!
        assertPointNear(Point2D(0f, 375f), front43.viewToBuffer(Point2D(0f, 0f)), 0.6f)
    }

    @Test
    fun displayRotationAndCameraSwitchProduceNewTransforms() {
        val backPortrait = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, false,
            platformTransform = platformFrom(mRot90),
        )!!
        val backLandscape = PreviewTransformCalculator.compute(
            1920, 1080, bufferW, bufferH, 90, 90, false,
            platformTransform = platformFrom(mRot90),
        )!!
        assertNotEquals(backPortrait.textureViewMatrix, backLandscape.textureViewMatrix)
        assertNotEquals(backPortrait.bufferToView, backLandscape.bufferToView)

        val frontPortrait = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mRot90Mirror),
        )!!
        assertNotEquals(backPortrait.viewToBuffer(Point2D(270f, 480f)), frontPortrait.viewToBuffer(Point2D(270f, 480f)))
        assertPointNear(Point2D(480f, 810f), backPortrait.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        assertPointNear(Point2D(480f, 270f), frontPortrait.viewToBuffer(Point2D(270f, 480f)), 0.1f)
    }

    @Test
    fun boundaryAndInvalidInputsAreSafe() {
        val active = SensorRect(100, 50, 4100, 3050)
        val t = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, false,
            platformTransform = platformFrom(mRot90),
        )!!
        val tl = t.viewToSensor(Point2D(-500f, -500f), active)!!
        val br = t.viewToSensor(Point2D(5000f, 5000f), active)!!
        assertTrue(tl.x in 100..4099 && tl.y in 50..3049)
        assertTrue(br.x in 100..4099 && br.y in 50..3049)
        val center = t.viewToSensor(Point2D(540f, 960f), active)!!
        assertNear(2100f, center.x.toFloat(), 2f)
        assertNear(1550f, center.y.toFloat(), 2f)
        assertNull(t.viewToSensor(Point2D(Float.NaN, 10f), active))
        assertNull(t.viewToSensor(Point2D(10f, Float.NaN), active))
        assertNull(t.viewToSensor(Point2D(10f, 10f), SensorRect(0, 0, 0, 0)))
        assertNull(t.sensorToView(SensorPoint(1, 1), SensorRect(5, 5, 5, 5)))
        assertNotNull(PreviewTransformCalculator.compute(1, 1, bufferW, bufferH, 90, 0, false))
    }
}
