package com.lingmou.aicamera.camera

import kotlin.math.abs
import kotlin.math.roundToInt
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

    /**
     * AOSP CameraUtils rule: both facings rotate CLOCKWISE by sensor; a front camera's FLIP_H is
     * applied in buffer space before the rotation, which equals a horizontal mirror in natural
     * orientation after the clockwise rotation.
     */
    private fun referenceBufferToSource(
        point: Point2D,
        w: Int,
        h: Int,
        sensor: Int,
        front: Boolean,
        includeFrontMirror: Boolean,
    ): Point2D {
        val s = normalizeDeg(sensor)
        val rotated = rotatePointCw(point.x, point.y, w, h, s)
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
    // Synthetic SurfaceTexture matrices (column-major GL 4x4), exact outputs of AOSP
    // CameraUtils::getRotationTransform + GLConsumer::computeTransformMatrix for each facing and
    // sensor orientation (back: ROT flags; front: FLIP_H XOR ROT flag, flips before rotation).
    // ---------------------------------------------------------------------------------------------

    private fun matrix(
        m0: Float, m1: Float, m4: Float, m5: Float, m12: Float, m13: Float,
    ): FloatArray = floatArrayOf(
        m0, m1, 0f, 0f,
        m4, m5, 0f, 0f,
        0f, 0f, 1f, 0f,
        m12, m13, 0f, 1f,
    )

    // Back camera AOSP matrices.
    /** Back 0: A(s,t) = (s, 1-t) -> buffer->source = (x, y). */
    private val mNoPlatform = matrix(1f, 0f, 0f, -1f, 0f, 1f)
    /** Back 90: A(s,t) = (1-t, 1-s) -> buffer->source = (H-y, x). */
    private val mRot90 = matrix(0f, -1f, -1f, 0f, 1f, 1f)
    /** Back 180: A(s,t) = (1-s, t) -> buffer->source = (W-x, H-y). */
    private val mRot180 = matrix(-1f, 0f, 0f, 1f, 1f, 0f)
    /** Back 270: A(s,t) = (t, s) -> buffer->source = (y, W-x). */
    private val mRot270 = matrix(0f, 1f, 1f, 0f, 0f, 0f)

    // Front camera AOSP matrices (flags FLIP_H ^ ROT_*), source contains the selfie mirror.
    /** Front 0 flags 0x01 FLIP_H: A(s,t) = (1-s, 1-t) -> buffer->source = (W-x, y). */
    private val mFront0 = matrix(-1f, 0f, 0f, -1f, 1f, 1f)
    /** Front 90 flags 0x06 FLIP_V|ROT_90: A(s,t) = (1-t, s) -> buffer->source = (y, x). */
    private val mFront90 = matrix(0f, 1f, -1f, 0f, 1f, 0f)
    /** Front 180 flags 0x02 FLIP_V: A(s,t) = (s, t) -> buffer->source = (x, H-y). */
    private val mFront180 = matrix(1f, 0f, 0f, 1f, 0f, 0f)
    /** Front 270 flags 0x05 FLIP_H|ROT_90: A(s,t) = (t, 1-s) -> buffer->source = (H-y, W-x). */
    private val mFront270 = matrix(0f, -1f, 1f, 0f, 0f, 1f)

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
        mFront0 -> Point2D(bufferW - bp.x, bp.y)
        mFront90 -> Point2D(bp.y, bp.x)
        mFront180 -> Point2D(bp.x, bufferH - bp.y)
        mFront270 -> Point2D(bufferH - bp.y, bufferW - bp.x)
        else -> error("unknown synthetic matrix")
    }

    private fun platformSize(matrix: FloatArray): Pair<Int, Int> =
        if (
            matrix === mRot90 || matrix === mRot270 ||
            matrix === mFront90 || matrix === mFront270
        ) {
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
    fun relativeRotationIsClockwiseBySensorForBothFacings() {
        // AOSP CameraUtils rotates both facings clockwise by SENSOR_ORIENTATION; front adds a mirror.
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(90, 0, false))
        assertEquals(0, PreviewTransformCalculator.relativeRotationDegrees(90, 90, false))
        assertEquals(270, PreviewTransformCalculator.relativeRotationDegrees(270, 0, true))
        assertEquals(180, PreviewTransformCalculator.relativeRotationDegrees(270, 90, true))
        assertEquals(90, PreviewTransformCalculator.relativeRotationDegrees(90, 0, true))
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
            Case(mFront0, bufferW to bufferH, Point2D(1920f - 400f, 300f), Point2D(400f, 300f), true),
            Case(mFront90, bufferH to bufferW, Point2D(300f, 400f), Point2D(400f, 300f), true),
            Case(mFront180, bufferW to bufferH, Point2D(400f, 1080f - 300f), Point2D(400f, 300f), true),
            Case(mFront270, bufferH to bufferW, Point2D(1080f - 300f, 1920f - 400f), Point2D(400f, 300f), true),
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
    }

    @Test
    fun expectedPlatformTransformMatchesAospFrontAndBackForAllSensors() {
        // expected() fallback (before a real matrix is observed) must match AOSP exactly; parser of
        // AOSP synthetic matrices must agree with it.
        data class Case(val matrix: FloatArray, val sensor: Int, val front: Boolean, val point: Point2D)
        val cases = listOf(
            Case(mNoPlatform, 0, false, Point2D(400f, 300f)),
            Case(mRot90, 90, false, Point2D(1080f - 300f, 400f)),
            Case(mRot180, 180, false, Point2D(1920f - 400f, 1080f - 300f)),
            Case(mRot270, 270, false, Point2D(300f, 1920f - 400f)),
            Case(mFront0, 0, true, Point2D(1920f - 400f, 300f)),
            Case(mFront90, 90, true, Point2D(300f, 400f)),
            Case(mFront180, 180, true, Point2D(400f, 1080f - 300f)),
            Case(mFront270, 270, true, Point2D(1080f - 300f, 1920f - 400f)),
        )
        for (c in cases) {
            val expected = PlatformTextureTransformParser.expected(
                bufferWidth = bufferW,
                bufferHeight = bufferH,
                sensorOrientation = c.sensor,
                frontFacing = c.front,
                includeFrontMirror = c.front,
            )
            val parsed = platformFrom(c.matrix)
            assertEquals(platformSize(c.matrix), expected.sourceWidth to expected.sourceHeight)
            assertEquals(c.front, expected.mirrored)
            assertPointNear(c.point, expected.bufferToSource.map(Point2D(400f, 300f)), 0.1f)
            assertPointNear(c.point, parsed.bufferToSource.map(Point2D(400f, 300f)), 0.1f)
            // Every component of the AOSP matrix-derived affine equals the expected fallback.
            assertPointNear(expected.bufferToSource.map(Point2D(10f, 20f)), parsed.bufferToSource.map(Point2D(10f, 20f)), 0.1f)
        }
    }

    @Test
    fun frontPlatformMatricesRotatedUnrotatedMirroredUnmirroredAllMapToSameDesiredTotal() {
        // Front sensor 270, portrait view: platform may be unrotated (identity), correctly rotated
        // but unmirrored (mRot270), mirrored unrotated (some reflections), or the full AOSP matrix.
        val variants = listOf(mNoPlatform, mRot90, mRot180, mRot270, mFront0, mFront90, mFront180, mFront270)
        for (variant in variants) {
            val t = PreviewTransformCalculator.compute(
                viewWidth = 1080,
                viewHeight = 1920,
                bufferWidth = bufferW,
                bufferHeight = bufferH,
                sensorOrientation = 270,
                displayRotationDegrees = 0,
                frontFacing = true,
                platformTransform = platformFrom(variant),
            )!!
            // Total mapping is always desired front 270: view->buffer = (W-y, H-x).
            assertPointNear(Point2D(1920f, 1080f), t.viewToBuffer(Point2D(0f, 0f)), 0.2f)
            assertPointNear(Point2D(1920f, 0f), t.viewToBuffer(Point2D(1080f, 0f)), 0.2f)
            assertPointNear(Point2D(0f, 1080f), t.viewToBuffer(Point2D(0f, 1920f)), 0.2f)
            assertPointNear(Point2D(0f, 0f), t.viewToBuffer(Point2D(1080f, 1920f)), 0.2f)
            // Matrix applied after TextureView's default stretch reproduces the desired total.
            val bp = Point2D(400f, 300f)
            val ps = platformPoint(variant, bp)
            val psize = platformSize(variant)
            val defaultView = Point2D(ps.x / psize.first * 1080f, ps.y / psize.second * 1920f)
            assertPointNear(
                Point2D(1080f - 300f, 1920f - 400f),
                applyAffine(t.textureViewMatrix, defaultView),
                0.5f,
            )
        }
        // Full AOSP matrix for front 270 must leave app textureViewMatrix as identity in portrait.
        val official = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mFront270),
        )!!
        assertTrue(official.platformFromSurfaceTexture)
        assertTrue(official.platformMirrored)
        assertPointNear(Point2D(100f, 200f), applyAffine(official.textureViewMatrix, Point2D(100f, 200f)), 0.1f)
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
            Case(true, 270, 0, mFront270),
            Case(true, 270, 90, mFront270),
            Case(false, 0, 0, mNoPlatform),
            Case(true, 0, 0, mFront0),
            Case(true, 90, 0, mFront90),
            Case(true, 180, 0, mFront180),
        )
        val variants = listOf(
            mNoPlatform, mRot90, mRot180, mRot270,
            mFront0, mFront90, mFront180, mFront270,
        )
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

        // Front 270 platform already mirrored: V is identity too (no app mirror, no 180° offset).
        val frontPortrait = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mFront270),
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
        // Both totals are the same desired official mapping (front 270: view->buffer (W-y, H-x)).
        for (t in listOf(api33, api30)) {
            assertPointNear(Point2D(1920f, 1080f), t.viewToBuffer(Point2D(0f, 0f)), 0.2f)
            assertPointNear(Point2D(1920f, 0f), t.viewToBuffer(Point2D(1080f, 0f)), 0.2f)
            assertPointNear(Point2D(0f, 1080f), t.viewToBuffer(Point2D(0f, 1920f)), 0.2f)
            assertPointNear(Point2D(0f, 0f), t.viewToBuffer(Point2D(1080f, 1920f)), 0.2f)
            assertEquals(SensorPoint(960, 540), t.viewToSensor(Point2D(540f, 960f), SensorRect(0, 0, 1920, 1080)))
        }

        // API 30-32 after observing an already-mirrored platform transform: app mirror disappears.
        val observedMirrored = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mFront270),
            assumePlatformFrontMirror = false,
        )!!
        assertTrue(observedMirrored.platformMirrored)
        assertTrue(observedMirrored.platformFromSurfaceTexture)
        assertPointNear(Point2D(100f, 200f), applyAffine(observedMirrored.textureViewMatrix, Point2D(100f, 200f)), 0.1f)
        // API 33+ with an unexpectedly unmirrored platform transform (rotated, no mirror): app supplies the mirror.
        val observedUnmirrored = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mRot270),
            assumePlatformFrontMirror = true,
        )!!
        assertFalse(observedUnmirrored.platformMirrored)
        assertPointNear(Point2D(980f, 200f), applyAffine(observedUnmirrored.textureViewMatrix, Point2D(100f, 200f)), 0.1f)
        assertPointNear(Point2D(1920f, 1080f), observedUnmirrored.viewToBuffer(Point2D(0f, 0f)), 0.2f)
    }

    // ---------------------------------------------------------------------------------------------
    // Touch focus: corners, center, symmetry, crop region
    // ---------------------------------------------------------------------------------------------

    @Test
    fun frontTouchFocusCornersCenterAndSymmetryUseSharedChain() {
        val active = SensorRect(0, 0, 1920, 1080)
        val official = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mFront270),
        )!!
        val noPlatform = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mNoPlatform),
        )!!
        for (t in listOf(official, noPlatform)) {
            // AOSP front 270 portrait: view (x,y) -> buffer (W-y, H-x) -> sensor.
            assertEquals(SensorPoint(960, 540), t.viewToSensor(Point2D(540f, 960f), active))
            assertEquals(SensorPoint(1919, 1079), t.viewToSensor(Point2D(0f, 0f), active))
            assertEquals(SensorPoint(1919, 0), t.viewToSensor(Point2D(1080f, 0f), active))
            assertEquals(SensorPoint(0, 1079), t.viewToSensor(Point2D(0f, 1920f), active))
            assertEquals(SensorPoint(0, 0), t.viewToSensor(Point2D(1080f, 1920f), active))
            // Off-center: view (270,480) -> buffer (1440,810) -> sensor (1439,809)
            // (sensor mapping uses (width-1)/(height-1)).
            assertEquals(SensorPoint(1439, 809), t.viewToSensor(Point2D(270f, 480f), active))
            // Horizontal mirror symmetry in view: left/right map to sensor vertical symmetry.
            assertEquals(SensorPoint(1619, 979), t.viewToSensor(Point2D(100f, 300f), active))
            assertEquals(SensorPoint(1619, 100), t.viewToSensor(Point2D(980f, 300f), active))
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

        // Front with the same crop: view TL -> buffer (1920,1080) -> crop bottom-right;
        // view BR -> buffer (0,0) -> crop top-left.
        val front = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 270, 0, true,
            platformTransform = platformFrom(mFront270),
        )!!
        assertEquals(SensorPoint(2999, 2249), front.viewToSensor(Point2D(0f, 0f), active, cropRegion = crop))
        assertEquals(SensorPoint(1000, 750), front.viewToSensor(Point2D(1080f, 1920f), active, cropRegion = crop))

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
        // 16:9 front 4096x2304 sensor 270: view TL -> source (230.4, 0) -> buffer (4096, 2073.6).
        val front169 = PreviewTransformCalculator.compute(
            1080, 2400, 4096, 2304, 270, 0, true,
            platformTransform = PlatformTextureTransformParser.expected(4096, 2304, 270, true, true),
        )!!
        assertPointNear(Point2D(4096f, 2073.6f), front169.viewToBuffer(Point2D(0f, 0f)), 0.6f)
        assertPointNear(Point2D(2048f, 1152f), front169.viewToBuffer(Point2D(540f, 1200f)), 0.6f)

        // 4:3 back 4000x3000 sensor 90 view 1080x1920; scale 0.48 -> view TL -> buffer (0,2625).
        val back43 = PreviewTransformCalculator.compute(
            1080, 1920, 4000, 3000, 90, 0, false,
            platformTransform = PlatformTextureTransformParser.expected(4000, 3000, 90, false, false),
        )!!
        assertNear(0.48f, back43.scale)
        assertPointNear(Point2D(0f, 2625f), back43.viewToBuffer(Point2D(0f, 0f)), 0.6f)
        // 4:3 front: view TL -> source (375, 0) -> buffer (4000, 2625).
        val front43 = PreviewTransformCalculator.compute(
            1080, 1920, 4000, 3000, 270, 0, true,
            platformTransform = PlatformTextureTransformParser.expected(4000, 3000, 270, true, true),
        )!!
        assertPointNear(Point2D(4000f, 2625f), front43.viewToBuffer(Point2D(0f, 0f)), 0.6f)
    }

    @Test
    fun frontFourCornerMappingsAndTouchFocusMatchAospForAllDisplayRotations() {
        val active = SensorRect(0, 0, 1920, 1080)
        data class Case(
            val display: Int,
            val vw: Int,
            val vh: Int,
            val corners: List<Pair<Point2D, Point2D>>,
            val offsetView: Point2D,
            val offsetBuffer: Point2D,
        )
        val cases = listOf(
            Case(
                0, 1080, 1920,
                listOf(
                    Point2D(0f, 0f) to Point2D(1920f, 1080f),
                    Point2D(1080f, 0f) to Point2D(1920f, 0f),
                    Point2D(0f, 1920f) to Point2D(0f, 1080f),
                    Point2D(1080f, 1920f) to Point2D(0f, 0f),
                ),
                Point2D(270f, 480f), Point2D(1440f, 810f),
            ),
            Case(
                90, 1920, 1080,
                listOf(
                    Point2D(0f, 0f) to Point2D(1920f, 0f),
                    Point2D(1920f, 0f) to Point2D(0f, 0f),
                    Point2D(0f, 1080f) to Point2D(1920f, 1080f),
                    Point2D(1920f, 1080f) to Point2D(0f, 1080f),
                ),
                Point2D(270f, 480f), Point2D(1650f, 480f),
            ),
            Case(
                180, 1080, 1920,
                listOf(
                    Point2D(0f, 0f) to Point2D(0f, 0f),
                    Point2D(1080f, 0f) to Point2D(0f, 1080f),
                    Point2D(0f, 1920f) to Point2D(1920f, 0f),
                    Point2D(1080f, 1920f) to Point2D(1920f, 1080f),
                ),
                Point2D(270f, 480f), Point2D(480f, 270f),
            ),
            Case(
                270, 1920, 1080,
                listOf(
                    Point2D(0f, 0f) to Point2D(0f, 1080f),
                    Point2D(1920f, 0f) to Point2D(1920f, 1080f),
                    Point2D(0f, 1080f) to Point2D(0f, 0f),
                    Point2D(1920f, 1080f) to Point2D(1920f, 0f),
                ),
                Point2D(270f, 480f), Point2D(270f, 600f),
            ),
        )
        for (c in cases) {
            val t = PreviewTransformCalculator.compute(
                c.vw, c.vh, bufferW, bufferH, 270, c.display, true,
                platformTransform = platformFrom(mFront270),
            )!!
            for ((view, buffer) in c.corners) {
                assertPointNear(buffer, t.viewToBuffer(view), 0.2f)
                assertPointNear(view, t.bufferToView(buffer), 0.2f)
            }
            assertPointNear(c.offsetBuffer, t.viewToBuffer(c.offsetView), 0.2f)
            val sensor = t.viewToSensor(c.offsetView, active)!!
            val expectedX = (c.offsetBuffer.x / bufferW * (active.width - 1)).roundToInt()
            val expectedY = (c.offsetBuffer.y / bufferH * (active.height - 1)).roundToInt()
            assertEquals(SensorPoint(expectedX, expectedY), sensor)
            assertEquals(SensorPoint(960, 540), t.viewToSensor(Point2D(c.vw / 2f, c.vh / 2f), active))
        }
    }

    @Test
    fun frontSensor90AndBackSensor90KeepDistinctMirrorMappings() {
        // Front sensor 90 AOSP: buffer->source (y,x); portrait view = source, so view->buffer = (y,x).
        val front90 = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, true,
            platformTransform = platformFrom(mFront90),
        )!!
        assertPointNear(Point2D(0f, 0f), front90.viewToBuffer(Point2D(0f, 0f)), 0.2f)
        assertPointNear(Point2D(0f, 1080f), front90.viewToBuffer(Point2D(1080f, 0f)), 0.2f)
        assertPointNear(Point2D(1920f, 0f), front90.viewToBuffer(Point2D(0f, 1920f)), 0.2f)
        assertPointNear(Point2D(1920f, 1080f), front90.viewToBuffer(Point2D(1080f, 1920f)), 0.2f)
        assertPointNear(Point2D(480f, 270f), front90.viewToBuffer(Point2D(270f, 480f)), 0.2f)
        // Back sensor 90 portrait: view->buffer (H-y, x) = (1080-y, x).
        val back90 = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, false,
            platformTransform = platformFrom(mRot90),
        )!!
        assertPointNear(Point2D(0f, 1080f), back90.viewToBuffer(Point2D(0f, 0f)), 0.2f)
        assertPointNear(Point2D(0f, 0f), back90.viewToBuffer(Point2D(1080f, 0f)), 0.2f)
        assertPointNear(Point2D(1920f, 1080f), back90.viewToBuffer(Point2D(0f, 1920f)), 0.2f)
        assertPointNear(Point2D(1920f, 0f), back90.viewToBuffer(Point2D(1080f, 1920f)), 0.2f)
    }

    @Test
    fun backRegressionUnchangedByFrontFix() {
        // Back sensor 90, display 0, portrait: buffer->view (H-y, x), identical to pre-fix mapping.
        val t = PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, false,
            platformTransform = platformFrom(mRot90),
        )!!
        assertPointNear(Point2D(1080f, 0f), t.bufferToView(Point2D(0f, 0f)), 0.2f)
        assertPointNear(Point2D(1080f, 1920f), t.bufferToView(Point2D(1920f, 0f)), 0.2f)
        assertPointNear(Point2D(0f, 0f), t.bufferToView(Point2D(0f, 1080f)), 0.2f)
        assertPointNear(Point2D(0f, 1920f), t.bufferToView(Point2D(1920f, 1080f)), 0.2f)
        assertPointNear(Point2D(780f, 400f), t.bufferToView(Point2D(400f, 300f)), 0.2f)
        assertPointNear(Point2D(400f, 300f), t.viewToBuffer(Point2D(780f, 400f)), 0.2f)
        // Back platform transform contains no reflection; app matrix adds none.
        assertFalse(t.platformMirrored)
        assertFalse(PreviewTransformCalculator.compute(
            1080, 1920, bufferW, bufferH, 90, 0, false,
            platformTransform = platformFrom(mRot90),
        )!!.frontFacing)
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
            platformTransform = platformFrom(mFront270),
        )!!
        // Front and back use the same clockwise sensor rotation; the front adds one mirror, so
        // (270,480) maps to buffer (1440,810) instead of back's (480,810).
        assertNotEquals(backPortrait.viewToBuffer(Point2D(270f, 480f)), frontPortrait.viewToBuffer(Point2D(270f, 480f)))
        assertPointNear(Point2D(480f, 810f), backPortrait.viewToBuffer(Point2D(270f, 480f)), 0.1f)
        assertPointNear(Point2D(1440f, 810f), frontPortrait.viewToBuffer(Point2D(270f, 480f)), 0.1f)

        // Switching back -> front must not reuse the previous camera's textureViewMatrix, and
        // switching front -> back must restore the back mapping.
        assertNotEquals(backPortrait.bufferToView, frontPortrait.bufferToView)
        assertNotEquals(backPortrait.platformBufferToSource, frontPortrait.platformBufferToSource)
        val frontLandscape = PreviewTransformCalculator.compute(
            1920, 1080, bufferW, bufferH, 270, 90, true,
            platformTransform = platformFrom(mFront270),
        )!!
        assertNotEquals(frontPortrait.textureViewMatrix, frontLandscape.textureViewMatrix)
        // Front 270 display 90 (view 1920x1080): desired total is source rotated CCW 90 + crop;
        // scale = max(1920/1920, 1080/1080) = 1, view center maps to buffer center.
        assertPointNear(Point2D(960f, 540f), frontLandscape.viewToBuffer(Point2D(960f, 540f)), 0.2f)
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
