package com.lingmou.aicamera.ui.camera

import android.graphics.SurfaceTexture
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import android.view.TextureView
import androidx.compose.runtime.Composable

/**
 * TextureView-based preview. TextureView was chosen over SurfaceView because it composes cleanly
 * inside Compose overlays (focus box, controls), supports arbitrary transforms and reports the
 * SurfaceTexture lifecycle directly for deterministic camera attach/detach.
 */
@Composable
fun CameraPreview(
    modifier: Modifier = Modifier,
    onSurfaceAvailable: (SurfaceTexture) -> Unit,
    onSurfaceDestroyed: () -> Unit,
) {
    DisposableEffect(Unit) {
        onDispose { onSurfaceDestroyed() }
    }
    AndroidView(
        modifier = modifier.testTag("camera-preview"),
        factory = { context ->
            TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        onSurfaceAvailable(surface)
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        onSurfaceDestroyed()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
            }
        },
        update = {},
    )
}
