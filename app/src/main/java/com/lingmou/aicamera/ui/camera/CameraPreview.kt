package com.lingmou.aicamera.ui.camera

import android.graphics.Matrix
import android.graphics.SurfaceTexture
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
import com.lingmou.aicamera.camera.PreviewTransformCalculator
import com.lingmou.aicamera.camera.SizeI

/**
 * TextureView-based camera preview. Applies the same pure [PreviewTransformCalculator] matrix used
 * by touch-to-focus mapping so display rotation, front mirror, scale and center crop are consistent.
 * Matrix is recalculated when the surface is created/resized, parameters change (camera switch /
 * rotation) or the viewport changes.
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
) {
    val textureViewRef = remember { mutableStateOf<TextureView?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val currentPreviewSize by rememberUpdatedState(previewSize)
    val currentSensorOrientation by rememberUpdatedState(sensorOrientation)
    val currentDisplayRotation by rememberUpdatedState(displayRotationDegrees)
    val currentFrontFacing by rememberUpdatedState(frontFacing)
    val currentOnViewportChanged by rememberUpdatedState(onViewportSizeChanged)
    val currentOnSurfaceAvailable by rememberUpdatedState(onSurfaceAvailable)
    val currentOnSurfaceDestroyed by rememberUpdatedState(onSurfaceDestroyed)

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
            currentOnSurfaceDestroyed()
        }
    }

    LaunchedEffect(
        currentPreviewSize,
        currentSensorOrientation,
        currentDisplayRotation,
        currentFrontFacing,
        viewport,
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
                        applyTransform(this@apply, width, height)
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        currentOnSurfaceDestroyed()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
            }
        },
        update = { view ->
            textureViewRef.value = view
            applyTransform(view, viewport.width, viewport.height)
        },
    )
}
