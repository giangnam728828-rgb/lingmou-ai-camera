package com.lingmou.aicamera

import android.graphics.Matrix
import android.view.TextureView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lingmou.aicamera.camera.PlatformTextureTransformParser
import com.lingmou.aicamera.camera.PreviewTransformCalculator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented checks for the actual application of the computed matrix through Android's
 * Matrix/TextureView APIs (same code path as CameraPreview.setTransform). These tests do not
 * require a camera; they verify the matrix application semantics on device.
 */
@RunWith(AndroidJUnit4::class)
class PreviewTransformInstrumentedTest {
    private val bufferW = 1920
    private val bufferH = 1080

    private fun platformTransform(matrix: FloatArray) =
        PlatformTextureTransformParser.fromSurfaceTextureMatrix(matrix, bufferW, bufferH)!!

    @Test
    fun androidMatrixAppliesTextureViewMatrixWithPlatformSourceStretch() {
        // AOSP SurfaceTexture matrix for front sensor 270: flags FLIP_H ^ ROT_90 (0x05), column-major.
        val mFront270 = floatArrayOf(
            0f, -1f, 0f, 0f,
            1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f,
        )
        val platform = platformTransform(mFront270)
        val t = PreviewTransformCalculator.compute(
            viewWidth = 1080,
            viewHeight = 1920,
            bufferWidth = bufferW,
            bufferHeight = bufferH,
            sensorOrientation = 270,
            displayRotationDegrees = 0,
            frontFacing = true,
            platformTransform = platform,
        )!!
        // AOSP front 270: buffer (400,300) -> source/view (H-y=780, W-x=1520).
        // Platform source is 1080x1920; TextureView default stretches it to the 1080x1920 view.
        val defaultView = floatArrayOf(780f / 1080f * 1080f, 1520f / 1920f * 1920f)
        val androidMatrix = Matrix().apply { setValues(t.textureViewMatrix.toAndroidMatrixValues()) }
        androidMatrix.mapPoints(defaultView)
        assertEquals(780f, defaultView[0], 0.5f)
        assertEquals(1520f, defaultView[1], 0.5f)
        assertTrue(platform.mirrored)
    }

    @Test
    fun androidMatrixRotatesLandscapeDisplayWithPlatformTransform() {
        // Back sensor 90, display rotation 90 (view 1920x1080), platform rot90 (source 1080x1920).
        val mRot90 = floatArrayOf(
            0f, -1f, 0f, 0f,
            -1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f,
            1f, 1f, 0f, 1f,
        )
        val platform = platformTransform(mRot90)
        val t = PreviewTransformCalculator.compute(
            viewWidth = 1920,
            viewHeight = 1080,
            bufferWidth = bufferW,
            bufferHeight = bufferH,
            sensorOrientation = 90,
            displayRotationDegrees = 90,
            frontFacing = false,
            platformTransform = platform,
        )!!
        // buffer (400,300) -> source (1080-300=780, 400).
        // Default TextureView stretch of 1080x1920 source into 1920x1080 view:
        val defaultView = floatArrayOf(780f / 1080f * 1920f, 400f / 1920f * 1080f)
        val androidMatrix = Matrix().apply { setValues(t.textureViewMatrix.toAndroidMatrixValues()) }
        androidMatrix.mapPoints(defaultView)
        // Display compensation -90 (CCW 90): source (780,400) -> view (400, 1080-780=300).
        assertEquals(400f, defaultView[0], 0.5f)
        assertEquals(300f, defaultView[1], 0.5f)
        // View -> platform source inverse transform applied through Android Matrix.
        val viewToPlatform = Matrix().apply {
            setValues(t.viewToDisplaySource.toAndroidMatrixValues())
        }
        val mappedFromView = floatArrayOf(400f, 300f)
        viewToPlatform.mapPoints(mappedFromView)
        assertEquals(780f, mappedFromView[0], 0.5f)
        assertEquals(400f, mappedFromView[1], 0.5f)
    }

    @Test
    fun textureViewStoresTheComputedSetTransformMatrix() {
        val platform = platformTransform(
            floatArrayOf(
                0f, -1f, 0f, 0f,
                -1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f,
                1f, 1f, 0f, 1f,
            ),
        )
        val t = PreviewTransformCalculator.compute(
            viewWidth = 1920,
            viewHeight = 1080,
            bufferWidth = bufferW,
            bufferHeight = bufferH,
            sensorOrientation = 90,
            displayRotationDegrees = 90,
            frontFacing = false,
            platformTransform = platform,
        )!!
        val expected = t.textureViewMatrix.toAndroidMatrixValues()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val view = arrayOfNulls<TextureView>(1)
        instrumentation.runOnMainSync {
            val tv = TextureView(instrumentation.targetContext)
            tv.setTransform(Matrix().apply { setValues(expected) })
            view[0] = tv
        }
        val out = Matrix()
        instrumentation.runOnMainSync { view[0]!!.getTransform(out) }
        val actual = FloatArray(9)
        out.getValues(actual)
        assertArrayEquals(expected, actual, 0.001f)
        assertTrue(actual[0].isFinite() && actual[4].isFinite())
    }
}
