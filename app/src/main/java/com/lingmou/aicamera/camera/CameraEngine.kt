package com.lingmou.aicamera.camera

import android.graphics.SurfaceTexture
import com.lingmou.aicamera.ai.AiViewState

/**
 * Contract between the Compose/ViewModel layer and the Camera2 implementation. The UI never sees a
 * CameraDevice or CameraCaptureSession. All callbacks are delivered on the main thread.
 */
interface CameraEngine : AutoCloseable {
    interface Listener {
        fun onStateChanged(state: CameraState)
        fun onCameraInfoChanged(cameraId: String?, facing: LensFacing, canSwitch: Boolean)
        fun onCapabilitiesChanged(capabilities: CameraCapabilities?)
        fun onPreviewSizeChanged(size: SizeI?)
        fun onCaptureFinished(outcome: CaptureOutcome)
        fun onFocusStateChanged(state: FocusUiState)
        fun onZoomChanged(ratio: Float)
        fun onExposureChanged(index: Int, ev: Float)
        fun onError(failure: CameraFailure)
        fun onPhysicalRouteUpdated(result: PhysicalRouteResult)
        fun onMessage(message: String)
        fun onAiStateChanged(state: AiViewState)
    }

    fun setListener(listener: Listener?)
    fun onPermissionGranted()
    fun onPermissionDenied()
    fun start()
    fun stop()
    fun attachPreviewSurface(surfaceTexture: SurfaceTexture?)
    fun detachPreviewSurface()
    fun updateDisplayRotation(degrees: Int)
    fun updatePreviewViewport(width: Int, height: Int)
    fun updatePlatformTextureTransform(transform: PlatformTextureTransform?)
    fun switchCamera()
    fun capture()
    fun focusAt(normalizedX: Float, normalizedY: Float)
    fun setZoomRatio(ratio: Float)
    fun setExposureCompensation(index: Int)
    fun retry()
    fun testPhysicalRoute(physicalCameraId: String)
    fun setAiAssistEnabled(enabled: Boolean)
    override fun close()
}
