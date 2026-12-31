package com.lingmou.aicamera.ui.camera

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.Build
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import com.lingmou.aicamera.camera.PlatformTextureTransform
import com.lingmou.aicamera.camera.PlatformTextureTransformParser
import com.lingmou.aicamera.camera.PreviewMirrorPolicy
import com.lingmou.aicamera.camera.PreviewTransformCalculator
import com.lingmou.aicamera.camera.SizeI

/**
 * TextureView-based camera preview.
 *
 * The actual display matrix is the app View transform from the shared [PreviewTransformCalculator]
 * chain, composed from:
 *  - the real platform texture transform read from [SurfaceTexture.getTransformMatrix] (sensor
 *    rotation and, when the platform provides it, the front mirror),
 *  - the app display rotation compensation / center crop,
 *  - TextureView's default stretch of the platform source to the view.
 * Touch focus uses the inverse of the same chain. The matrix is refreshed on surface
 * creation/resize, first and later frames (platform transform may arrive with the first buffer),
 * camera switch and display rotation changes.
 */
@Composable
fun CameraPreview(
    modifier: Modifier = Modifier,
    previewSize: SizeI?,
    sensorOrientation: Int,
    displayRotationDegrees: Int,
    frontFacing: Boolean,
    onSurfaceAvailable: (SurfaceTexture) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onViewportSizeChanged: (Int, Int) -> Unit = { _, _ -> },
    onPlatformTransformChanged: (PlatformTextureTransform?) -> Unit = {},
) {
    val textureViewRef = remember { mutableStateOf<TextureView?>(null) }
    val platformTransformState = remember { mutableStateOf<PlatformTextureTransform?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val currentPreviewSize by rememberUpdatedState(previewSize)
    val currentSensorOrientation by rememberUpdatedState(sensorOrientation)
    val currentDisplayRotation by rememberUpdatedState(displayRotationDegrees)
    val currentFrontFacing by rememberUpdatedState(frontFacing)
    val currentPlatformTransform by rememberUpdatedState(platformTransformState.value)
    val currentOnViewportChanged by rememberUpdatedState(onViewportSizeChanged)
    val currentOnSurfaceAvailable by rememberUpdatedState(onSurfaceAvailable)
    val currentOnSurfaceDestroyed by rememberUpdatedState(onSurfaceDestroyed)
    val currentOnPlatformTransformChanged by rememberUpdatedState(onPlatformTransformChanged)

    fun applyTransform(view: TextureView?, width: Int, height: Int) {
        val tv = view ?: return
        if (width <= 0 || height <= 0) return
        val size = currentPreviewSize
        val values = if (size != null) {
            PreviewTransformCalculator.compute(
                viewWidth = width,
                viewHeight = height,
                bufferWidth = size.width,
                bufferHeight = size.height,
                sensorOrientation = currentSensorOrientation,
                displayRotationDegrees = currentDisplayRotation,
                frontFacing = currentFrontFacing,
                platformTransform = currentPlatformTransform,
                assumePlatformFrontMirror = PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(
                    Build.VERSION.SDK_INT,
                    currentFrontFacing,
                ),
            )?.textureViewMatrix?.toAndroidMatrixValues()
        } else {
            null
        }
        if (values != null) {
            tv.setTransform(Matrix().apply { setValues(values) })
        } else {
            tv.setTransform(Matrix())
        }
    }

    fun readPlatformTransform(surface: SurfaceTexture) {
        val size = currentPreviewSize ?: return
        val matrix = FloatArray(16)
        try {
            surface.getTransformMatrix(matrix)
        } catch (_: Throwable) {
            return
        }
        val parsed = PlatformTextureTransformParser.fromSurfaceTextureMatrix(
            matrix = matrix,
            bufferWidth = size.width,
            bufferHeight = size.height,
        ) ?: return
        if (platformTransformState.value != parsed) {
            platformTransformState.value = parsed
            currentOnPlatformTransformChanged(parsed)
        }
    }

    fun clearPlatformTransform() {
        if (platformTransformState.value != null) {
            platformTransformState.value = null
            currentOnPlatformTransformChanged(null)
        }
    }

    fun updateViewport(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            viewport = IntSize(width, height)
            currentOnViewportChanged(width, height)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            textureViewRef.value?.setTransform(Matrix())
            textureViewRef.value = null
            clearPlatformTransform()
            currentOnSurfaceDestroyed()
        }
    }

    // Camera switch / preview size / sensor orientation invalidate the previously observed
    // platform transform; fall back until the new stream's matrix is read from a frame.
    LaunchedEffect(previewSize, frontFacing, sensorOrientation) {
        clearPlatformTransform()
    }

    LaunchedEffect(
        currentPreviewSize,
        currentSensorOrientation,
        currentDisplayRotation,
        currentFrontFacing,
        viewport,
        platformTransformState.value,
    ) {
        applyTransform(textureViewRef.value, viewport.width, viewport.height)
    }

    AndroidView(
        modifier = modifier
            .testTag("camera-preview")
            .onSizeChanged { size ->
                updateViewport(size.width, size.height)
                applyTransform(textureViewRef.value, size.width, size.height)
            },
        factory = { context ->
            TextureView(context).apply {
                textureViewRef.value = this
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        updateViewport(width, height)
                        applyTransform(this@apply, width, height)
                        currentOnSurfaceAvailable(surface)
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                        updateViewport(width, height)
                        readPlatformTransform(surface)
                        applyTransform(this@apply, width, height)
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        clearPlatformTransform()
                        currentOnSurfaceDestroyed()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                        // Called after TextureView updated the texture, so the SurfaceTexture
                        // transform matrix now reflects the real camera stream transform.
                        readPlatformTransform(surface)
                    }
                }
            }
        },
        update = { view ->
            textureViewRef.value = view
            applyTransform(view, viewport.width, viewport.height)
        },
    )
}
