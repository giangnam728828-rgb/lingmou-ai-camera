package com.lingmou.aicamera.ui.camera

import android.app.Application
import android.graphics.SurfaceTexture
import androidx.lifecycle.AndroidViewModel
import com.lingmou.aicamera.ai.AiUiReducer
import com.lingmou.aicamera.ai.AiViewState
import com.lingmou.aicamera.camera.Camera2Engine
import com.lingmou.aicamera.camera.CameraCapabilities
import com.lingmou.aicamera.camera.CameraEngine
import com.lingmou.aicamera.camera.CameraErrorCode
import com.lingmou.aicamera.camera.CameraFailure
import com.lingmou.aicamera.camera.CameraState
import com.lingmou.aicamera.camera.CaptureOutcome
import com.lingmou.aicamera.camera.FocusUiState
import com.lingmou.aicamera.camera.LensFacing
import com.lingmou.aicamera.camera.PlatformTextureTransform
import com.lingmou.aicamera.camera.PhysicalRouteResult
import com.lingmou.aicamera.camera.PreviewTransformCalculator
import com.lingmou.aicamera.camera.SizeI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class CameraUiState(
    val state: CameraState = CameraState.NO_PERMISSION,
    val hasPermission: Boolean = false,
    val displayRotationDegrees: Int = 0,
    val cameraId: String? = null,
    val lensFacing: LensFacing = LensFacing.BACK,
    val canSwitchCamera: Boolean = false,
    val capabilities: CameraCapabilities? = null,
    val previewSize: SizeI? = null,
    val zoomRatio: Float = 1f,
    val zoomMinRatio: Float = 1f,
    val zoomMaxRatio: Float = 1f,
    val evIndex: Int = 0,
    val evMinIndex: Int = 0,
    val evMaxIndex: Int = 0,
    val evStep: Float = 0.1f,
    val evValue: Float = 0f,
    val focusState: FocusUiState = FocusUiState.IDLE,
    val focusPointX: Float? = null,
    val focusPointY: Float? = null,
    val lastCaptureSuccess: Boolean? = null,
    val lastCaptureMessage: String? = null,
    val errorCode: CameraErrorCode? = null,
    val errorMessage: String? = null,
    val message: String? = null,
    val physicalCameraIds: List<String> = emptyList(),
    val physicalRouteResults: Map<String, PhysicalRouteResult> = emptyMap(),
    val physicalRouteTesting: Boolean = false,
    val aiState: AiViewState = AiUiReducer.initial(true),
    val aiGridEnabled: Boolean = false,
) {
    val isCapturing: Boolean get() = state == CameraState.CAPTURING
    val canCapture: Boolean get() = state == CameraState.PREVIEWING
    val zoomEnabled: Boolean get() = zoomMaxRatio > zoomMinRatio
    val evEnabled: Boolean get() = evMaxIndex > evMinIndex && evStep > 0f
}

class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val engine: CameraEngine = Camera2Engine(application)
    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    init {
        engine.setListener(object : CameraEngine.Listener {
            override fun onStateChanged(state: CameraState) {
                _uiState.update { current ->
                    current.copy(
                        state = state,
                        errorMessage = if (state == CameraState.ERROR) current.errorMessage else null,
                        errorCode = if (state == CameraState.ERROR) current.errorCode else null,
                        physicalRouteTesting = if (state == CameraState.RECOVERING) {
                            current.physicalRouteTesting
                        } else {
                            false
                        },
                    )
                }
            }

            override fun onCameraInfoChanged(cameraId: String?, facing: LensFacing, canSwitch: Boolean) {
                _uiState.update {
                    it.copy(
                        cameraId = cameraId,
                        lensFacing = facing,
                        canSwitchCamera = canSwitch,
                    )
                }
            }

            override fun onCapabilitiesChanged(capabilities: CameraCapabilities?) {
                _uiState.update { current ->
                    val physicalIds = capabilities?.physicalCameraIds ?: emptyList()
                    val retainedRoutes = current.physicalRouteResults.filterKeys { it in physicalIds }
                    current.copy(
                        capabilities = capabilities,
                        zoomMinRatio = capabilities?.zoomCapability?.minRatio ?: 1f,
                        zoomMaxRatio = capabilities?.zoomCapability?.maxRatio ?: 1f,
                        evMinIndex = capabilities?.evCapability?.minIndex ?: 0,
                        evMaxIndex = capabilities?.evCapability?.maxIndex ?: 0,
                        evStep = capabilities?.evCapability?.step ?: 0.1f,
                        physicalCameraIds = physicalIds,
                        physicalRouteResults = retainedRoutes,
                    )
                }
            }

            override fun onPreviewSizeChanged(size: SizeI?) {
                _uiState.update { it.copy(previewSize = size) }
            }

            override fun onCaptureFinished(outcome: CaptureOutcome) {
                _uiState.update { current ->
                    if (outcome.success) {
                        current.copy(
                            lastCaptureSuccess = true,
                            lastCaptureMessage = "已保存到相册：${outcome.fileName ?: "照片"}",
                        )
                    } else {
                        current.copy(
                            lastCaptureSuccess = false,
                            lastCaptureMessage = "拍照失败：${outcome.error ?: "未知错误"}",
                        )
                    }
                }
            }

            override fun onFocusStateChanged(state: FocusUiState) {
                _uiState.update { current ->
                    if (state == FocusUiState.IDLE) {
                        current.copy(focusState = state, focusPointX = null, focusPointY = null)
                    } else {
                        current.copy(focusState = state)
                    }
                }
            }

            override fun onZoomChanged(ratio: Float) {
                _uiState.update { it.copy(zoomRatio = ratio) }
            }

            override fun onExposureChanged(index: Int, ev: Float) {
                _uiState.update { it.copy(evIndex = index, evValue = ev) }
            }

            override fun onError(failure: CameraFailure) {
                _uiState.update {
                    it.copy(
                        state = CameraState.ERROR,
                        errorCode = failure.code,
                        errorMessage = failure.userMessage,
                        physicalRouteTesting = false,
                    )
                }
            }

            override fun onPhysicalRouteUpdated(result: PhysicalRouteResult) {
                _uiState.update { current ->
                    current.copy(
                        physicalRouteResults = current.physicalRouteResults + (result.physicalCameraId to result),
                    )
                }
            }

            override fun onMessage(message: String) {
                _uiState.update { it.copy(message = message) }
            }

            override fun onAiStateChanged(state: AiViewState) {
                _uiState.update { it.copy(aiState = state) }
            }
        })
    }

    fun onHostResume(hasPermission: Boolean) {
        _uiState.update { it.copy(hasPermission = hasPermission) }
        if (hasPermission) {
            engine.onPermissionGranted()
            engine.start()
        } else {
            engine.onPermissionDenied()
        }
    }

    fun onHostPause() {
        engine.stop()
    }

    fun onPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(hasPermission = granted) }
        if (granted) {
            engine.onPermissionGranted()
            engine.start()
        } else {
            engine.onPermissionDenied()
        }
    }

    fun onPreviewSurfaceAvailable(surfaceTexture: SurfaceTexture) {
        engine.attachPreviewSurface(surfaceTexture)
    }

    fun onPreviewSurfaceDestroyed() {
        engine.detachPreviewSurface()
    }

    fun onPreviewViewportChanged(width: Int, height: Int) {
        engine.updatePreviewViewport(width, height)
    }

    fun onPlatformTransformChanged(transform: PlatformTextureTransform?) {
        engine.updatePlatformTextureTransform(transform)
    }

    fun onDisplayRotationChanged(degrees: Int) {
        val normalized = PreviewTransformCalculator.normalizeDegrees(degrees)
        if (_uiState.value.displayRotationDegrees != normalized) {
            _uiState.update { it.copy(displayRotationDegrees = normalized) }
        }
        engine.updateDisplayRotation(normalized)
    }

    fun takePhoto() {
        engine.capture()
    }

    fun switchCamera() {
        engine.switchCamera()
    }

    fun focusAt(normalizedX: Float, normalizedY: Float) {
        _uiState.update {
            it.copy(
                focusPointX = normalizedX.coerceIn(0f, 1f),
                focusPointY = normalizedY.coerceIn(0f, 1f),
            )
        }
        engine.focusAt(normalizedX, normalizedY)
    }

    fun setZoomRatio(ratio: Float) {
        engine.setZoomRatio(ratio)
    }

    fun setExposureCompensation(index: Int) {
        engine.setExposureCompensation(index)
    }

    fun retry() {
        _uiState.update { it.copy(errorMessage = null, errorCode = null, message = null) }
        engine.retry()
    }

    fun testPhysicalRoute(physicalCameraId: String) {
        _uiState.update { it.copy(physicalRouteTesting = true) }
        engine.testPhysicalRoute(physicalCameraId)
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun toggleAiAssist() {
        val current = _uiState.value
        val enabled = !current.aiState.enabled
        val supported = current.capabilities?.analysisSizes?.isNotEmpty() != false
        _uiState.update { it.copy(aiState = AiUiReducer.onToggle(it.aiState, enabled, supported)) }
        engine.setAiAssistEnabled(enabled)
    }

    fun toggleAiGrid() {
        _uiState.update { it.copy(aiGridEnabled = !it.aiGridEnabled) }
    }

    override fun onCleared() {
        engine.close()
        super.onCleared()
    }
}
