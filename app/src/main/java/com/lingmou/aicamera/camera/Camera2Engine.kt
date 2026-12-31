package com.lingmou.aicamera.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.core.content.ContextCompat
import com.lingmou.aicamera.ai.AiAnalysisDispatcher
import com.lingmou.aicamera.ai.AiAnalysisRunner
import com.lingmou.aicamera.ai.AiCallbackExecutorCoordinator
import com.lingmou.aicamera.ai.AiFrameContext
import com.lingmou.aicamera.ai.AiFailurePolicy
import com.lingmou.aicamera.ai.AiFailurePolicyConfig
import com.lingmou.aicamera.ai.AiFrameFailureKind
import com.lingmou.aicamera.ai.AiFrameFailureLedger
import com.lingmou.aicamera.ai.AiFrameGate
import com.lingmou.aicamera.ai.AiFrameHandoff
import com.lingmou.aicamera.ai.AiFrameHandoffGuard
import com.lingmou.aicamera.ai.AiFrameHandoffPolicy
import com.lingmou.aicamera.ai.AiFrameInferenceException
import com.lingmou.aicamera.ai.AiFrameInputException
import com.lingmou.aicamera.ai.AiFrameJob
import com.lingmou.aicamera.ai.AiModelInitException
import com.lingmou.aicamera.ai.AiReaderRegistry
import com.lingmou.aicamera.ai.AiTaskCanceledException
import com.lingmou.aicamera.ai.AiTaskChainRunner
import com.lingmou.aicamera.ai.AiTimeoutSupervisor
import com.lingmou.aicamera.ai.AiResourceGuard
import com.lingmou.aicamera.ai.ScheduledWatchdogScheduler
import com.lingmou.aicamera.ai.AiSessionFallbackPolicy
import com.lingmou.aicamera.ai.AiUiReducer
import com.lingmou.aicamera.ai.AiViewState
import com.lingmou.aicamera.ai.MlKitAiAssistant
import com.lingmou.aicamera.ai.SessionOutputPlan
import com.lingmou.aicamera.media.PhotoSaver
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Camera2 implementation of [CameraEngine]. All Camera2 objects and state are confined to a
 * dedicated [CameraThread]; UI listeners are always invoked on the main thread. Every open,
 * session configuration, capture and focus request carries a generation token and a timeout so
 * late callbacks after switch/stop/recovery are closed instead of corrupting newer state.
 */
class Camera2Engine(
    context: Context,
    private val photoSaver: PhotoSaver = PhotoSaver(context),
) : CameraEngine {
    private val appContext = context.applicationContext
    private val manager: CameraManager = appContext.getSystemService(CameraManager::class.java)
    private val cameraThread = CameraThread("lingmou-camera2")
    private val handler: Handler = cameraThread.handler
    private val mainHandler = Handler(Looper.getMainLooper())
    private val saverExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lingmou-photo-save").apply { isDaemon = true }
    }
    private val aiCallbackCoordinator = AiCallbackExecutorCoordinator(
        onCallbackError = { error -> Log.e("LingmouAi", "AI callback failed", error) },
    )
    private val aiAssistant = MlKitAiAssistant()
    private val aiRunner = AiAnalysisRunner()
    private val aiGate = AiFrameGate()
    // Dedicated serial background executor for frame analysis; never main thread or CameraThread.
    private val aiAnalysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lingmou-ai-analysis").apply { isDaemon = true }
    }
    private val aiAnalysisDispatcher = AiAnalysisDispatcher(
        computeExecutor = aiAnalysisExecutor,
        uiExecutor = Executor { runnable -> mainHandler.post(runnable) },
        isCurrentGeneration = { frameGeneration -> aiGate.isCurrent(frameGeneration) },
        onError = { error ->
            Log.w("LingmouAi", "AI analysis computation failed; frame result dropped", error)
        },
    )
    private val aiTaskChainRunner = AiTaskChainRunner(
        gate = aiGate,
        watchdogTimeoutMs = MlKitAiAssistant.WATCHDOG_TIMEOUT_MS,
        watchdogScheduler = ScheduledWatchdogScheduler,
        callbackExecutor = aiCallbackCoordinator,
    )
    private val aiFailurePolicy = AiFailurePolicy()
    private val aiFailureLedger = AiFrameFailureLedger(aiFailurePolicy) { aiGate.currentGeneration() }
    private val aiReaderRegistry = AiReaderRegistry<ImageReader>()
    private val aiTimeoutSupervisor = AiTimeoutSupervisor(
        timeoutMs = MlKitAiAssistant.WATCHDOG_TIMEOUT_MS,
        degradeThreshold = AiFailurePolicyConfig.DEFAULT.watchdogExpiredThreshold,
        scheduler = ScheduledWatchdogScheduler,
        onDegraded = { handler.post { onAiTimeoutDegraded() } },
    )

    @Volatile
    private var listener: CameraEngine.Listener? = null

    private val machine = CameraStateMachine(CameraState.NO_PERMISSION)
    private val closeInvoked = AtomicBoolean(false)

    private var permissionGranted = false
    private var started = false
    private var previewSurfaceTexture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private var previewViewportWidth = 0
    private var previewViewportHeight = 0
    private var displayRotationOverride: Int? = null
    private var platformTextureTransform: PlatformTextureTransform? = null
    private var lastCropRegion: SensorRect? = null
    private var catalog: CameraCatalog = CameraCatalog(null, null, emptyList())
    private var capabilities: CameraCapabilities? = null
    private var currentFacing: LensFacing = LensFacing.BACK
    private var currentCameraId: String? = null
    private var generation = 0
    private var previewSize: SizeI? = null
    private var jpegSize: SizeI? = null
    private var analysisSize: SizeI? = null

    private var aiEnabled = true
    private var aiPlan: SessionOutputPlan = AiSessionFallbackPolicy.initial(true, false)
    private var aiSessionIncludesAnalysis = false
    private var aiAnalysisReader: ImageReader? = null
    private var aiUiState: AiViewState = AiUiReducer.initial(true)
    private var aiReconfigurePending = false
    @Volatile
    private var aiRunnerGeneration = -1L

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var previewCallback: CameraCaptureSession.CaptureCallback? = null

    private var pendingOpen: PendingOpen? = null
    private var pendingSession: PendingSession? = null

    private var captureInFlight = false
    private var captureTimeout: Runnable? = null

    private var currentZoomRatio = 1f
    private var currentEvIndex = 0

    private var focusSequence = 0
    private var activeFocus: FocusSession? = null
    private var focusResetToken = 0

    private var routeCameraId: String? = null
    private val routeResults = linkedMapOf<String, PhysicalRouteResult>()
    private var routeTester: PhysicalRouteTester? = null
    private var physicalRouteRunning = false

    private data class PendingOpen(
        val generation: Int,
        val guard: ResourceRaceGuard<CameraDevice>,
        val timeout: Runnable,
    )

    private data class PendingSession(
        val generation: Int,
        val guard: ResourceRaceGuard<CameraCaptureSession>,
        val timeout: Runnable,
    )

    private class FocusSession(
        val id: Int,
        val generation: Int,
        val afMode: String,
        val tracker: CameraAfTracker,
    ) {
        var finished = false
        var timeout: Runnable? = null
    }

    override fun setListener(listener: CameraEngine.Listener?) {
        this.listener = listener
    }

    override fun onPermissionGranted() = runOnCamera {
        permissionGranted = true
        when (machine.state) {
            CameraState.NO_PERMISSION, CameraState.ERROR -> machine.onEvent(CameraEvent.PERMISSION_GRANTED)
            CameraState.CLOSED -> machine.forceState(CameraState.IDLE)
            else -> {}
        }
        notifyState()
        if (started) maybeOpenCamera() else if (machine.state == CameraState.NO_PERMISSION) {
            machine.forceState(CameraState.IDLE)
            notifyState()
        }
    }

    override fun onPermissionDenied() = runOnCamera {
        permissionGranted = false
        cancelRouteTest()
        closeCameraResources(releasePreviewSurface = true)
        machine.forceState(CameraState.NO_PERMISSION)
        notifyState()
        notifyCapabilities(null)
        notifyPreviewSize(null)
        notifyCameraInfo(null, LensFacing.BACK, false)
    }

    override fun start() = runOnCamera {
        started = true
        if (!permissionGranted) {
            machine.forceState(CameraState.NO_PERMISSION)
            notifyState()
            return@runOnCamera
        }
        if (machine.state == CameraState.NO_PERMISSION) machine.onEvent(CameraEvent.PERMISSION_GRANTED)
        if (machine.state == CameraState.CLOSED) machine.forceState(CameraState.IDLE)
        maybeOpenCamera()
    }

    override fun stop() = runOnCamera {
        started = false
        cancelRouteTest()
        closeCameraResources(releasePreviewSurface = true)
        if (!permissionGranted) {
            machine.forceState(CameraState.NO_PERMISSION)
        } else {
            machine.forceState(CameraState.CLOSED)
        }
        notifyState()
        notifyFocusState(FocusUiState.IDLE)
    }

    override fun attachPreviewSurface(surfaceTexture: SurfaceTexture?) = runOnCamera {
        previewSurfaceTexture = surfaceTexture
        if (!physicalRouteRunning && permissionGranted && started) maybeOpenCamera()
    }

    override fun detachPreviewSurface() = runOnCamera {
        previewSurfaceTexture = null
        cancelRouteTest()
        closeCameraResources(releasePreviewSurface = true)
        if (permissionGranted && started && machine.state != CameraState.ERROR) {
            machine.forceState(CameraState.IDLE)
            notifyState()
        }
    }

    override fun updateDisplayRotation(degrees: Int) = runOnCamera {
        displayRotationOverride = PreviewTransformCalculator.normalizeDegrees(degrees)
    }

    override fun updatePreviewViewport(width: Int, height: Int) = runOnCamera {
        if (width > 0 && height > 0) {
            previewViewportWidth = width
            previewViewportHeight = height
        }
    }

    override fun updatePlatformTextureTransform(transform: PlatformTextureTransform?) = runOnCamera {
        platformTextureTransform = transform
    }

    override fun switchCamera() = runOnCamera {
        if (physicalRouteRunning) {
            postMessage("物理摄像头路由测试进行中，请稍后再切换摄像头")
            return@runOnCamera
        }
        if (machine.state != CameraState.PREVIEWING) return@runOnCamera
        if (!catalog.canSwitch) {
            postMessage("当前设备没有可切换的前后摄像头")
            return@runOnCamera
        }
        machine.onEvent(CameraEvent.SWITCH_REQUESTED)
        notifyState()
        currentFacing = catalog.opposite(currentFacing)
        closeCameraResources(releasePreviewSurface = true)
        // State stays SWITCHING; reopen the target facing using normal open flow.
        maybeOpenCamera()
    }

    override fun capture() = runOnCamera {
        if (machine.state != CameraState.PREVIEWING || captureInFlight) return@runOnCamera
        val device = cameraDevice
        val session = captureSession
        val reader = imageReader
        val surface = previewSurface
        val caps = capabilities
        val size = jpegSize
        if (device == null || session == null || reader == null || surface == null || caps == null || size == null) {
            return@runOnCamera
        }
        captureInFlight = true
        machine.onEvent(CameraEvent.CAPTURE_REQUESTED)
        notifyState()
        val g = generation
        val timeout = Runnable {
            if (g == generation && captureInFlight) {
                finishCaptureFailure(CameraFailure(CameraErrorCode.CAPTURE_TIMEOUT, "capture timeout"))
            }
        }
        captureTimeout = timeout
        handler.postDelayed(timeout, CAPTURE_TIMEOUT_MS)
        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            builder.addTarget(reader.surface)
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            builder.set(
                CaptureRequest.CONTROL_AF_MODE,
                afModeCode(caps.preferredAfMode),
            )
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            builder.set(CaptureRequest.JPEG_ORIENTATION, computeJpegOrientation(caps))
            applyControlsToBuilder(builder, caps)
            session.capture(
                builder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: CaptureFailure,
                    ) {
                        if (g == generation) {
                            finishCaptureFailure(
                                CameraFailure(
                                    CameraErrorCode.CAPTURE_FAILED,
                                    "onCaptureFailed reason=${failure.reason} frame=${failure.frameNumber}",
                                ),
                            )
                        }
                    }

                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult,
                    ) {
                        // The JPEG arrives through ImageReader; nothing else to do here.
                    }
                },
                handler,
            )
        } catch (t: Throwable) {
            finishCaptureFailure(CameraFailure(CameraErrorCode.CAPTURE_FAILED, "${t.javaClass.simpleName}: ${t.message}"))
        }
    }

    override fun focusAt(normalizedX: Float, normalizedY: Float) = runOnCamera {
        if (machine.state != CameraState.PREVIEWING) return@runOnCamera
        if (physicalRouteRunning) return@runOnCamera
        val caps = capabilities ?: return@runOnCamera
        if (!caps.supportsAfTrigger) {
            notifyFocusState(FocusUiState.FAILED)
            postMessage("当前摄像头不支持自动对焦")
            scheduleFocusReset()
            return@runOnCamera
        }
        val session = captureSession ?: return@runOnCamera
        val device = cameraDevice ?: return@runOnCamera
        val surface = previewSurface ?: return@runOnCamera
        val afMode = caps.preferredAfMode ?: return@runOnCamera
        cancelActiveFocus()
        val builder = try {
            device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        } catch (_: Throwable) {
            return@runOnCamera
        }
        builder.addTarget(surface)
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
        builder.set(CaptureRequest.CONTROL_AF_MODE, afModeCode(afMode))
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
        builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
        applyControlsToBuilder(builder, caps)

        val active = caps.activeArray
        val preview = previewSize
        if (active != null && caps.supportsTouchFocusRegions && preview != null) {
            // Use the same display transform as CameraPreview; invert it (including the platform
            // front-camera mirror in bufferToSource) to get raw buffer / sensor coordinates.
            val front = caps.lensFacing == LensFacing.FRONT
            val transform = PreviewTransformCalculator.compute(
                viewWidth = previewViewportWidth,
                viewHeight = previewViewportHeight,
                bufferWidth = preview.width,
                bufferHeight = preview.height,
                sensorOrientation = caps.sensorOrientation,
                displayRotationDegrees = displayRotationDegrees(),
                frontFacing = front,
                platformTransform = platformTextureTransform,
                assumePlatformFrontMirror = PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(
                    Build.VERSION.SDK_INT,
                    front,
                ),
            )
            val sensorPoint = transform?.viewToSensor(
                Point2D(
                    normalizedX.coerceIn(0f, 1f) * previewViewportWidth,
                    normalizedY.coerceIn(0f, 1f) * previewViewportHeight,
                ),
                active,
                cropRegion = lastCropRegion,
            )
            if (sensorPoint != null) {
                val rect = TouchFocusMapper.focusRect(sensorPoint, active)
                val metering = MeteringRectangle(
                    Rect(rect.left, rect.top, rect.right, rect.bottom),
                    MeteringRectangle.METERING_WEIGHT_MAX,
                )
                if (caps.maxAfRegions > 0 && caps.availableRequestKeys.contains(CaptureRequest.CONTROL_AF_REGIONS.name)) {
                    try {
                        builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(metering))
                    } catch (_: Throwable) {
                    }
                }
                if (caps.maxAeRegions > 0 && caps.availableRequestKeys.contains(CaptureRequest.CONTROL_AE_REGIONS.name)) {
                    try {
                        builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(metering))
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        val fs = FocusSession(++focusSequence, generation, afMode, CameraAfTracker())
        activeFocus = fs
        notifyFocusState(FocusUiState.FOCUSING)
        val g = generation
        val timeout = Runnable {
            if (g == generation && activeFocus === fs && !fs.finished) finishFocusSession(fs, timedOut = true)
        }
        fs.timeout = timeout
        handler.postDelayed(timeout, FOCUS_TIMEOUT_MS)
        val triggerCallback = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureStarted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                timestamp: Long,
                frameNumber: Long,
            ) {
                fs.tracker.onTriggerStarted(frameNumber.takeIf { it >= 0L })
            }

            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                val stateName = CameraMetadataMaps.afStateName(result.get(CaptureResult.CONTROL_AF_STATE))
                val accepted = fs.tracker.onResult(
                    CameraAfTracker.Origin.TRIGGER,
                    result.frameNumber.takeIf { it >= 0L },
                    stateName,
                )
                if (accepted) finishFocusSession(fs)
            }

            override fun onCaptureFailed(
                session: CameraCaptureSession,
                request: CaptureRequest,
                failure: CaptureFailure,
            ) {
                val info = AfFailureMapper.fromRaw(
                    failure.reason,
                    failure.frameNumber,
                    failure.sequenceId,
                    failure.wasImageCaptured(),
                )
                fs.tracker.onCaptureFailed(info)
                finishFocusSession(fs)
            }
        }
        try {
            session.capture(builder.build(), triggerCallback, handler)
        } catch (_: Throwable) {
            fs.tracker.onCaptureFailed(null)
            finishFocusSession(fs)
        }
    }

    override fun setZoomRatio(ratio: Float) = runOnCamera {
        val caps = capabilities ?: return@runOnCamera
        val zoom = caps.zoomCapability
        if (zoom == null || !zoom.supportsZoom) {
            postMessage("当前摄像头不支持变焦")
            return@runOnCamera
        }
        currentZoomRatio = ZoomMath.clampRatio(ratio, zoom.minRatio, zoom.maxRatio)
        applyControlsToPreviewRequest()
        notifyZoom(currentZoomRatio)
    }

    override fun setExposureCompensation(index: Int) = runOnCamera {
        val caps = capabilities ?: return@runOnCamera
        val ev = caps.evCapability
        if (ev == null || !ev.supportsCompensation) {
            postMessage("当前摄像头不支持曝光补偿")
            return@runOnCamera
        }
        currentEvIndex = ev.clampIndex(index)
        applyControlsToPreviewRequest()
        notifyExposure(currentEvIndex, ev.evFor(currentEvIndex))
    }

    override fun retry() = runOnCamera {
        if (!permissionGranted) {
            machine.forceState(CameraState.NO_PERMISSION)
            notifyState()
            return@runOnCamera
        }
        if (!started || physicalRouteRunning) return@runOnCamera
        when (machine.state) {
            CameraState.ERROR -> {
                machine.onEvent(CameraEvent.RECOVERY_STARTED)
                notifyState()
                closeCameraResources(releasePreviewSurface = true)
                maybeOpenCamera()
            }
            CameraState.IDLE, CameraState.CLOSED -> {
                machine.forceState(CameraState.IDLE)
                maybeOpenCamera()
            }
            else -> {}
        }
    }

    override fun testPhysicalRoute(physicalCameraId: String) = runOnCamera {
        if (physicalRouteRunning) return@runOnCamera
        val caps = capabilities
        if (caps == null || !caps.logicalMultiCamera || !caps.physicalCameraIds.contains(physicalCameraId)) {
            val result = PhysicalRouteResult(
                physicalCameraId = physicalCameraId,
                status = PhysicalRouteStatus.UNSUPPORTED,
                failureStage = "validation",
                failureType = "PhysicalCameraIdNotDeclared",
                explicitUnsupported = true,
                error = "physical camera id not declared by the current logical camera",
            )
            updateRouteResult(result)
            return@runOnCamera
        }
        if (machine.state != CameraState.PREVIEWING) return@runOnCamera
        val surface = previewSurface
        val jpeg = jpegSize
        val logicalId = currentCameraId
        val texture = previewSurfaceTexture
        if (surface == null || jpeg == null || logicalId == null || texture == null) return@runOnCamera
        physicalRouteRunning = true
        cancelActiveFocus()
        cancelCapture()
        closeCameraResources(releasePreviewSurface = false)
        machine.forceState(CameraState.RECOVERING)
        notifyState()
        val tester = PhysicalRouteTester(
            manager = manager,
            cameraThread = cameraThread,
            photoSaver = photoSaver,
            logicalCameraId = logicalId,
            physicalId = physicalCameraId,
            previewSurface = surface,
            jpegSize = jpeg,
        ) { result -> completePhysicalRouteTest(result) }
        routeTester = tester
        tester.run()
    }

    override fun setAiAssistEnabled(enabled: Boolean) = runOnCamera {
        if (aiEnabled == enabled) return@runOnCamera
        aiEnabled = enabled
        aiGate.newGeneration()
        if (!enabled) {
            aiPlan = AiSessionFallbackPolicy.onUserDisable(aiPlan)
            aiUiState = AiUiReducer.onToggle(aiUiState, enabled = false, analysisSupported = true)
            notifyAiState()
            if (aiSessionIncludesAnalysis) requestAiReconfigure()
            return@runOnCamera
        }
        // Do not pretend recovery while a degraded hung task still owns the single-flight permit
        // or its timeout watch has not seen the real Task terminal state.
        if (aiTimeoutSupervisor.isDegraded) {
            if (!aiTimeoutSupervisor.canReset() || aiGate.busy()) {
                aiPlan = AiSessionFallbackPolicy.onWatchdogTimeout(aiPlan)
                aiUiState = AiUiReducer.onWatchdogTimeoutDegraded(
                    AiUiReducer.onToggle(aiUiState, enabled = true, analysisSupported = true),
                )
                notifyAiState()
                return@runOnCamera
            }
            aiTimeoutSupervisor.reset()
            aiFailurePolicy.reset()
        }
        if (analysisSize == null) {
            val caps = capabilities
            val preview = previewSize
            if (caps != null && preview != null) {
                analysisSize = AiAnalysisSizeSelector.selectAnalysisSize(
                    caps.analysisSizes,
                    preview.width,
                    preview.height,
                )
            }
        }
        val supported = analysisSize != null
        aiPlan = AiSessionFallbackPolicy.onUserEnable(supported)
        aiUiState = AiUiReducer.onToggle(aiUiState, enabled = true, analysisSupported = supported)
        notifyAiState()
        if (supported) requestAiReconfigure()
    }

    private fun requestAiReconfigure() {
        val device = cameraDevice
        if (device == null || physicalRouteRunning) return
        if (pendingOpen != null || pendingSession != null) {
            aiReconfigurePending = true
            return
        }
        if (machine.state == CameraState.PREVIEWING && captureSession != null) {
            configureSession(device, generation)
        } else if (machine.state == CameraState.CAPTURING) {
            aiReconfigurePending = true
        }
    }

    override fun close() {
        // Idempotent: repeated close calls must not race camera thread teardown or AI executor state.
        if (!closeInvoked.compareAndSet(false, true)) return
        listener = null
        val latch = CountDownLatch(1)
        cameraThread.post {
            started = false
            permissionGranted = false
            cancelRouteTest()
            closeCameraResources(releasePreviewSurface = true)
            machine.forceState(CameraState.CLOSED)
            latch.countDown()
        }
        try {
            latch.await(1500L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        cameraThread.close()
        saverExecutor.shutdown()
        // Request model-client close on the callback executor (non-blocking), then stop admitting
        // new AI Task chains. Existing Task leases keep the callback executor alive until their
        // real success/failure/cancel callbacks finish cleanup; the executor shuts down only then.
        try {
            aiCallbackCoordinator.execute(Runnable { aiAssistant.requestClose() })
        } catch (_: Throwable) {
            aiAssistant.requestClose()
        }
        aiCallbackCoordinator.requestShutdown()
        aiTimeoutSupervisor.close()
        aiAnalysisDispatcher.close()
    }

    // ---------------------------------------------------------------------------------------------
    // Open camera / configure session
    // ---------------------------------------------------------------------------------------------

    private fun maybeOpenCamera() {
        if (!permissionGranted || !started || physicalRouteRunning) return
        if (previewSurfaceTexture == null) {
            if (machine.state != CameraState.IDLE) {
                machine.forceState(CameraState.IDLE)
                notifyState()
            }
            return
        }
        if (pendingOpen != null || pendingSession != null || cameraDevice != null) return
        if (catalog.candidates.isEmpty()) {
            catalog = CameraHardwareReader.readCatalog(manager)
        }
        if (catalog.candidates.isEmpty()) {
            handleFailure(CameraFailure(CameraErrorCode.NO_CAMERA))
            return
        }
        val candidate = catalog.primaryFor(currentFacing) ?: catalog.back ?: catalog.front
        if (candidate == null) {
            handleFailure(CameraFailure(CameraErrorCode.NO_CAMERA))
            return
        }
        currentFacing = candidate.facing
        currentCameraId = candidate.cameraId
        val caps = try {
            CameraHardwareReader.readCapabilities(manager, candidate.cameraId)
        } catch (t: Throwable) {
            handleFailure(CameraFailure(CameraErrorCode.UNKNOWN, "${t.javaClass.simpleName}: ${t.message}"))
            return
        }
        val pSize = CameraSizeSelector.selectPreviewSize(caps.previewSizes)
        val jSize = CameraSizeSelector.selectJpegSize(caps.jpegSizes)
        if (pSize == null || jSize == null) {
            handleFailure(CameraFailure(CameraErrorCode.UNKNOWN, "no supported preview or JPEG size"))
            return
        }
        capabilities = caps
        previewSize = pSize
        jpegSize = jSize
        analysisSize = AiAnalysisSizeSelector.selectAnalysisSize(caps.analysisSizes, pSize.width, pSize.height)
        aiPlan = AiSessionFallbackPolicy.initial(aiEnabled, analysisSize != null)
        aiFailurePolicy.reset()
        aiUiState = when {
            !aiEnabled -> AiUiReducer.onToggle(aiUiState, enabled = false, analysisSupported = true)
            analysisSize == null -> AiUiReducer.onToggle(aiUiState, enabled = true, analysisSupported = false)
            else -> AiUiReducer.onToggle(aiUiState, enabled = true, analysisSupported = true)
        }
        notifyAiState()

        val zoom = caps.zoomCapability
        currentZoomRatio = if (zoom != null) ZoomMath.clampRatio(1f, zoom.minRatio, zoom.maxRatio) else 1f
        val ev = caps.evCapability
        currentEvIndex = if (ev != null && ev.supportsCompensation) ev.clampIndex(0) else 0

        teardownPreviewSurface()
        val texture = previewSurfaceTexture ?: return
        try {
            texture.setDefaultBufferSize(pSize.width, pSize.height)
        } catch (_: Throwable) {
        }
        previewSurface = try {
            Surface(texture)
        } catch (t: Throwable) {
            handleFailure(CameraFailure(CameraErrorCode.UNKNOWN, "Surface creation failed: ${t.message}"))
            return
        }

        when (machine.state) {
            CameraState.IDLE, CameraState.ERROR, CameraState.CLOSED ->
                machine.onEvent(CameraEvent.OPEN_REQUESTED)
            CameraState.NO_PERMISSION -> {
                machine.forceState(CameraState.IDLE)
                machine.onEvent(CameraEvent.OPEN_REQUESTED)
            }
            else -> {}
        }
        notifyState()
        notifyCapabilities(caps)
        notifyPreviewSize(pSize)
        notifyCameraInfo(currentCameraId, currentFacing, catalog.canSwitch)
        notifyZoom(currentZoomRatio)
        notifyExposure(currentEvIndex, ev?.evFor(currentEvIndex) ?: 0f)
        resetRouteResults(caps)

        openCamera(candidate.cameraId)
    }

    @SuppressLint("MissingPermission")
    private fun openCamera(cameraId: String) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            handleFailure(CameraFailure(CameraErrorCode.PERMISSION_DENIED))
            return
        }
        val g = generation + 1
        generation = g
        val guard = ResourceRaceGuard<CameraDevice>()
        val timeout = Runnable {
            val pending = pendingOpen
            if (pending != null && pending.generation == g && !physicalRouteRunning) {
                pendingOpen = null
                val late = pending.guard.abandon()
                late?.close()
                if (g == generation) handleFailure(CameraFailure(CameraErrorCode.OPEN_TIMEOUT))
            }
        }
        val pending = PendingOpen(g, guard, timeout)
        pendingOpen = pending
        handler.postDelayed(timeout, OPEN_TIMEOUT_MS)
        try {
            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        val current = pendingOpen
                        if (current == null || current.generation != g || g != generation) {
                            camera.close()
                            return
                        }
                        pendingOpen = null
                        handler.removeCallbacks(current.timeout)
                        val closeNow = current.guard.deliver(camera)
                        if (closeNow) {
                            camera.close()
                            return
                        }
                        val accepted = current.guard.claim()
                        if (accepted == null) {
                            camera.close()
                            return
                        }
                        if (!started || !permissionGranted || previewSurface == null) {
                            accepted.close()
                            return
                        }
                        cameraDevice = accepted
                        machine.onEvent(CameraEvent.DEVICE_OPENED)
                        notifyState()
                        configureSession(accepted, g)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (g == generation) {
                            if (cameraDevice === camera) cameraDevice = null
                            handleFailure(CameraFailure(CameraErrorCode.CAMERA_DISCONNECTED))
                        }
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (g == generation) {
                            if (cameraDevice === camera) cameraDevice = null
                            handleFailure(CameraErrorMapper.deviceError(error))
                        }
                    }
                },
                handler,
            )
        } catch (t: Throwable) {
            pendingOpen = null
            handler.removeCallbacks(timeout)
            guard.abandon()?.close()
            val failure = when (t) {
                is SecurityException -> CameraFailure(CameraErrorCode.PERMISSION_DENIED, t.message)
                is IllegalArgumentException -> CameraFailure(CameraErrorCode.CAMERA_DISCONNECTED, t.message)
                else -> CameraFailure(CameraErrorCode.UNKNOWN, "${t.javaClass.simpleName}: ${t.message}")
            }
            handleFailure(failure)
        }
    }

    private fun configureSession(device: CameraDevice, g: Int) {
        val textureSize = previewSize ?: return
        val jpeg = jpegSize ?: return
        val surface = previewSurface ?: return
        closeSessionAndReader()
        val reader = try {
            ImageReader.newInstance(jpeg.width, jpeg.height, ImageFormat.JPEG, 2)
        } catch (t: Throwable) {
            handleFailure(CameraFailure(CameraErrorCode.UNKNOWN, "ImageReader failed: ${t.message}"))
            return
        }
        imageReader = reader
        reader.setOnImageAvailableListener({ r -> onJpegAvailable(r, g) }, handler)

        // Optional AI YUV analysis output. Any failure to create this reader falls back to the
        // traditional preview + JPEG session instead of failing the whole camera.
        var includeAnalysis = aiPlan.includeAnalysis && analysisSize != null
        var analysisReader: ImageReader? = null
        if (includeAnalysis) {
            val size = analysisSize
            if (size == null || !size.isValid) {
                includeAnalysis = false
                aiPlan = AiSessionFallbackPolicy.onAnalysisOutputFailed(aiPlan)
                aiUiState = AiUiReducer.onSessionFallback(aiUiState)
                notifyAiState()
            } else {
                try {
                    val aiReader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
                    aiReaderRegistry.register(aiReader) {
                        try {
                            aiReader.setOnImageAvailableListener(null, null)
                        } catch (_: Throwable) {
                        }
                    }
                    aiReader.setOnImageAvailableListener({ r -> onAnalysisImageAvailable(r, g) }, handler)
                    analysisReader = aiReader
                } catch (_: Throwable) {
                    includeAnalysis = false
                    aiPlan = AiSessionFallbackPolicy.onAnalysisOutputFailed(aiPlan)
                    aiUiState = AiUiReducer.onSessionFallback(aiUiState)
                    notifyAiState()
                }
            }
        }
        aiAnalysisReader = analysisReader
        aiSessionIncludesAnalysis = includeAnalysis

        // Preview mirror strategy (minSdk 30):
        // - API 33+: the public MIRROR_MODE API exists; set MIRROR_MODE_AUTO explicitly so the
        //   front preview is mirrored horizontally once by the platform camera transform
        //   (TextureView/SurfaceTexture). PreviewTransformCalculator models that mirror in
        //   buffer -> source and never mirrors again.
        // - API 30-32: OutputConfiguration has no public mirror-mode API. No hidden API/reflection
        //   is used; we keep the platform's default front-preview behavior for TextureView (the
        //   MIRROR_MODE_AUTO default that API 33 later exposed for override). No app-side mirror is
        //   added, and this path is documented as not device-verified on API 30-32.
        // JPEG ImageReader output is never affected by preview mirror mode on any API level.
        val previewOutput = OutputConfiguration(surface)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            previewOutput.setMirrorMode(OutputConfiguration.MIRROR_MODE_AUTO)
        }
        val outputs = mutableListOf(
            previewOutput,
            OutputConfiguration(reader.surface),
        )
        if (includeAnalysis && analysisReader != null) {
            outputs += OutputConfiguration(analysisReader.surface)
        }
        val guard = ResourceRaceGuard<CameraCaptureSession>()
        val timeout = Runnable {
            val pending = pendingSession
            if (pending != null && pending.generation == g && g == generation) {
                pendingSession = null
                val late = pending.guard.abandon()
                late?.close()
                if (aiSessionIncludesAnalysis) {
                    aiSessionIncludesAnalysis = false
                    aiPlan = AiSessionFallbackPolicy.onSessionConfigureFailed(aiPlan)
                    aiUiState = AiUiReducer.onSessionFallback(aiUiState)
                    notifyAiState()
                    configureSession(device, g)
                } else {
                    handleFailure(CameraFailure(CameraErrorCode.SESSION_TIMEOUT))
                }
            }
        }
        val pending = PendingSession(g, guard, timeout)
        pendingSession = pending
        handler.postDelayed(timeout, SESSION_TIMEOUT_MS)
        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                val current = pendingSession
                if (current == null || current.generation != g || g != generation) {
                    session.close()
                    return
                }
                pendingSession = null
                handler.removeCallbacks(current.timeout)
                val closeNow = current.guard.deliver(session)
                if (closeNow) {
                    session.close()
                    return
                }
                val accepted = current.guard.claim()
                if (accepted == null) {
                    session.close()
                    return
                }
                if (!started || !permissionGranted || previewSurface == null || cameraDevice !== device) {
                    accepted.close()
                    return
                }
                captureSession = accepted
                startPreview(device, accepted, g)
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                session.close()
                val current = pendingSession
                if (current != null && current.generation == g && g == generation) {
                    pendingSession = null
                    handler.removeCallbacks(current.timeout)
                    current.guard.abandon()?.close()
                    if (aiSessionIncludesAnalysis) {
                        // P0 fallback: AI YUV output made the session fail. Drop AI output and
                        // retry preview + JPEG only; traditional camera remains usable.
                        aiSessionIncludesAnalysis = false
                        aiPlan = AiSessionFallbackPolicy.onSessionConfigureFailed(aiPlan)
                        aiUiState = AiUiReducer.onSessionFallback(aiUiState)
                        notifyAiState()
                        configureSession(device, g)
                    } else {
                        handleFailure(CameraFailure(CameraErrorCode.SESSION_CONFIGURE_FAILED))
                    }
                }
            }
        }
        try {
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                cameraThread.executor,
                stateCallback,
            )
            device.createCaptureSession(config)
        } catch (t: Throwable) {
            pendingSession = null
            handler.removeCallbacks(timeout)
            guard.abandon()?.close()
            if (aiSessionIncludesAnalysis) {
                aiSessionIncludesAnalysis = false
                aiPlan = AiSessionFallbackPolicy.onSessionConfigureFailed(aiPlan)
                aiUiState = AiUiReducer.onSessionFallback(aiUiState)
                notifyAiState()
                configureSession(device, g)
            } else {
                handleFailure(CameraFailure(CameraErrorCode.SESSION_CONFIGURE_FAILED, "${t.javaClass.simpleName}: ${t.message}"))
            }
        }
    }

    private fun startPreview(device: CameraDevice, session: CameraCaptureSession, g: Int) {
        val caps = capabilities ?: return
        val surface = previewSurface ?: return
        val builder = try {
            device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        } catch (t: Throwable) {
            handleFailure(CameraFailure(CameraErrorCode.UNKNOWN, "preview request failed: ${t.message}"))
            return
        }
        builder.addTarget(surface)
        if (aiSessionIncludesAnalysis) {
            aiAnalysisReader?.surface?.let { builder.addTarget(it) }
        }
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
        builder.set(CaptureRequest.CONTROL_AF_MODE, afModeCode(caps.preferredAfMode))
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
        applyControlsToBuilder(builder, caps)
        previewRequestBuilder = builder
        val callback = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                onPreviewCaptureCompleted(result)
            }

            override fun onCaptureFailed(
                session: CameraCaptureSession,
                request: CaptureRequest,
                failure: CaptureFailure,
            ) {
                if (g == generation && machine.state == CameraState.PREVIEWING) {
                    postMessage("预览帧处理失败（reason=${failure.reason}），可尝试重试")
                }
            }
        }
        previewCallback = callback
        try {
            session.setRepeatingRequest(builder.build(), callback, handler)
        } catch (t: Throwable) {
            handleFailure(CameraFailure(CameraErrorCode.SESSION_CONFIGURE_FAILED, "setRepeatingRequest: ${t.message}"))
            return
        }
        machine.onEvent(CameraEvent.SESSION_CONFIGURED)
        notifyState()
        maybeApplyPendingAiReconfigure()
    }

    // ---------------------------------------------------------------------------------------------
    // Capture / preview callbacks / focus
    // ---------------------------------------------------------------------------------------------

    private fun onPreviewCaptureCompleted(result: TotalCaptureResult) {
        // Track the actual capture crop (digital zoom / SCALER_CROP_REGION) so touch focus maps into
        // the displayed crop instead of assuming the full active array.
        val crop = result.get(CaptureResult.SCALER_CROP_REGION)
        if (crop != null && crop.width() > 0 && crop.height() > 0) {
            lastCropRegion = SensorRect(crop.left, crop.top, crop.right, crop.bottom)
        }
        val fs = activeFocus ?: return
        if (fs.generation != generation || fs.finished) return
        val stateName = CameraMetadataMaps.afStateName(result.get(CaptureResult.CONTROL_AF_STATE))
        val accepted = fs.tracker.onResult(
            CameraAfTracker.Origin.PREVIEW,
            result.frameNumber.takeIf { it >= 0L },
            stateName,
        )
        if (accepted) finishFocusSession(fs)
    }

    private fun onAnalysisImageAvailable(reader: ImageReader, g: Int) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Throwable) {
            null
        } ?: return
        val guard = AiFrameHandoffGuard(
            closeImage = { AiResourceGuard.use(image) { } },
            releaseReaderLease = { aiReaderRegistry.finishFrame(reader) },
            releasePermit = { permit -> aiGate.complete(permit) },
        )
        AiFrameHandoffPolicy.guarded(
            guard = guard,
            onNonFatal = { postMessage("AI 帧处理异常，已跳过该帧") },
        ) {
            if (!aiEnabled || !aiPlan.aiAvailable || !aiSessionIncludesAnalysis) return@guarded
            if (aiTimeoutSupervisor.isDegraded) return@guarded
            if (!aiAssistant.isAcceptingNewFrames) return@guarded
            if (g != generation || aiAnalysisReader !== reader) return@guarded
            val caps = capabilities ?: return@guarded
            val size = analysisSize ?: return@guarded
            if (previewViewportWidth <= 0 || previewViewportHeight <= 0) return@guarded
            // Retain this reader for one frame; the handoff guard or frame job releases it once.
            if (!guard.acquireReaderLease { aiReaderRegistry.beginFrame(reader) }) return@guarded
            val frameGeneration = aiGate.currentGeneration()
            val context = AiFrameContext(
                viewWidth = previewViewportWidth,
                viewHeight = previewViewportHeight,
                analysisWidth = size.width,
                analysisHeight = size.height,
                sensorOrientation = caps.sensorOrientation,
                displayRotationDegrees = displayRotationDegrees(),
                frontFacing = caps.lensFacing == LensFacing.FRONT,
            )
            val sensorOrientation = caps.sensorOrientation
            val permit = guard.acquirePermit { aiGate.tryAcquire(frameGeneration) } ?: return@guarded
            var watchToken = -1L
            var callbackLease: AiCallbackExecutorCoordinator.TaskLease? = null
            val sourceImage = image
            val job = AiFrameJob(
                resource = sourceImage,
                permit = permit,
                gate = aiGate,
                terminalCallbackAction = { callbackLease?.release() },
                releaseAction = {
                    finishAiReaderAfterFrame(reader)
                    if (watchToken >= 0L) aiTimeoutSupervisor.onFrameFinished(watchToken)
                },
            )
            watchToken = aiTimeoutSupervisor.startWatch(frameGeneration) { job.isFinished() }
            if (watchToken < 0L) {
                // Degraded/closed supervisor: do not submit; finally releases lease, permit, image.
                return@guarded
            }
            val lease = aiCallbackCoordinator.tryAcquireTaskLease()
            if (lease == null) {
                // Engine shutdown already requested: reject this new AI task chain and let the
                // handoff guard release Reader lease/permit/image exactly once.
                aiTimeoutSupervisor.onFrameFinished(watchToken)
                return@guarded
            }
            callbackLease = lease
            // From here the job owns exactly-once release of image + permit + reader lease +
            // callback-executor lease, including stale generation, watchdog expiry, inference
            // failure, callback exceptions and executor rejection.
            guard.markHandedOff()
            val submitted = try {
                AiFrameHandoff.trySubmit(aiCallbackCoordinator, job) {
                    try {
                        if (!aiGate.isCurrent(frameGeneration)) {
                            // Stale generation: no UI update, but resources are still released once.
                            job.finish(success = false, error = null, expired = false)
                            job.onTerminalCallbackComplete()
                            return@trySubmit
                        }
                        aiAssistant.analyzeAsync(
                            job = job,
                            image = sourceImage,
                            rotationDegrees = sensorOrientation,
                            chainRunner = aiTaskChainRunner,
                            onCompleted = { raw, expired ->
                                aiFailureLedger.onFrameSuccess(frameGeneration, expired)
                                if (expired || !aiGate.isCurrent(frameGeneration)) return@analyzeAsync
                                aiAnalysisDispatcher.submit(
                                    generation = frameGeneration,
                                    compute = {
                                        if (aiRunnerGeneration != frameGeneration) {
                                            aiRunner.reset()
                                            aiRunnerGeneration = frameGeneration
                                        }
                                        aiRunner.analyze(
                                            labels = raw.labels,
                                            facesSource = raw.facesSource,
                                            lumaSource = raw.lumaSource,
                                            sourceWidth = raw.sourceWidth,
                                            sourceHeight = raw.sourceHeight,
                                            context = context,
                                        )
                                    },
                                    onUi = { analysis ->
                                        // Delivered on the main thread; camera state is applied on CameraThread.
                                        handler.post {
                                            if (g == generation && aiEnabled && aiPlan.aiAvailable &&
                                                aiGate.isCurrent(frameGeneration)
                                            ) {
                                                aiUiState = AiUiReducer.onAnalysis(aiUiState, analysis)
                                                notifyAiState()
                                            }
                                        }
                                    },
                                )
                            },
                            onFailure = { failure, expired ->
                                onAiFrameFailure(g, frameGeneration, failure, expired)
                            },
                        )
                    } catch (t: Throwable) {
                        job.finish(success = false, error = t, expired = false)
                        job.onTerminalCallbackComplete()
                        if (t is Error) throw t
                        Log.w("LingmouAi", "AI analyzeAsync launch failed; frame dropped", t)
                    }
                }
            } catch (t: Throwable) {
                // AiFrameHandoff cleaned the job before rethrowing an Error.
                job.onTerminalCallbackComplete()
                throw t
            }
            if (!submitted) {
                // Executor rejection: AiFrameHandoff already finished the job; release callback lease.
                job.onTerminalCallbackComplete()
            }
        }
    }

    private fun onAiFrameFailure(
        g: Int,
        frameGeneration: Long,
        failure: Throwable,
        expired: Boolean,
    ) {
        val kind = when (failure) {
            is AiModelInitException -> AiFrameFailureKind.MODEL_INIT
            is AiFrameInputException -> AiFrameFailureKind.FRAME_INPUT
            is AiFrameInferenceException -> AiFrameFailureKind.FRAME_INFERENCE
            is AiTaskCanceledException -> AiFrameFailureKind.TASK_CANCELED
            else -> AiFrameFailureKind.UNKNOWN
        }
        val degrade = aiFailureLedger.onFrameFailure(frameGeneration, expired, kind)
        if (!degrade) return
        val reason = when (failure) {
            is AiModelInitException -> "AI 模型初始化失败：${failure.message}"
            is AiFrameInputException -> "AI 输入帧连续异常：${failure.message}"
            is AiFrameInferenceException -> "AI 推理连续失败（${failure.stage}）：${failure.message}"
            is AiTaskCanceledException -> "AI 推理任务被取消"
            else -> "AI 推理连续失败：${failure.message}"
        }
        handler.post {
            if (g == generation) onAiModelUnavailable(g, reason)
        }
    }

    /**
     * Independent timeout degradation (F-P4-07). The hung Task's Image, Reader lease, FramePermit
     * and Model Client lease are NOT touched here: they remain owned by the job / reader registry /
     * model coordinator until the underlying Task reaches its real terminal state. Only the AI
     * feature state is degraded and the CaptureSession is reconfigured to drop the AI output, so
     * preview and JPEG capture keep working.
     */
    private fun onAiTimeoutDegraded() {
        aiPlan = AiSessionFallbackPolicy.onWatchdogTimeout(aiPlan)
        aiFailurePolicy.reset()
        aiGate.newGeneration()
        if (!aiEnabled) return
        aiUiState = AiUiReducer.onWatchdogTimeoutDegraded(aiUiState)
        notifyAiState()
        if (aiSessionIncludesAnalysis) requestAiReconfigure()
    }

    /**
     * Frame terminal callback. Normal completion returns on the camera thread and must not close
     * the current ACTIVE reader; only a reader explicitly deferred by session rebuild is closed.
     * If the engine/camera thread is already gone, the registry still closes exactly once so the
     * reader cannot leak.
     */
    private fun finishAiReaderAfterFrame(reader: ImageReader) {
        val posted = cameraThread.post {
            aiReaderRegistry.finishFrame(reader)
        }
        if (!posted) aiReaderRegistry.finishFrame(reader)
    }

    private fun onAiModelUnavailable(g: Int, message: String) {
        if (g != generation) return
        aiPlan = AiSessionFallbackPolicy.onModelUnavailable(aiPlan)
        aiGate.newGeneration()
        aiUiState = AiUiReducer.onSessionFallback(aiUiState)
        notifyAiState()
        aiFailurePolicy.reset()
        val device = cameraDevice
        if (device != null && captureSession != null && pendingSession == null && pendingOpen == null) {
            if (machine.state == CameraState.PREVIEWING) {
                configureSession(device, g)
            } else if (machine.state == CameraState.CAPTURING) {
                aiReconfigurePending = true
            }
        }
    }

    private fun onJpegAvailable(reader: ImageReader, g: Int) {
        val image = try {
            reader.acquireNextImage()
        } catch (_: Throwable) {
            null
        } ?: return
        try {
            if (!captureInFlight || g != generation) return
            val buffer = image.planes[0].buffer
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            val width = image.width
            val height = image.height
            if (bytes.isEmpty()) {
                finishCaptureFailure(CameraFailure(CameraErrorCode.CAPTURE_FAILED, "empty JPEG buffer"))
                return
            }
            captureTimeout?.let { handler.removeCallbacks(it) }
            captureTimeout = null
            saverExecutor.execute {
                val outcome = try {
                    val saved = photoSaver.saveToGallery(bytes)
                    CaptureOutcome(
                        success = true,
                        uri = saved.uri,
                        fileName = saved.displayName,
                        width = width,
                        height = height,
                        bytes = saved.bytes,
                    )
                } catch (t: Throwable) {
                    CaptureOutcome(
                        success = false,
                        width = width,
                        height = height,
                        bytes = bytes.size.toLong(),
                        error = "保存失败: ${t.message}",
                    )
                }
                cameraThread.post {
                    if (g == generation) {
                        captureInFlight = false
                        captureTimeout?.let { handler.removeCallbacks(it) }
                        captureTimeout = null
                        if (machine.state == CameraState.CAPTURING) {
                            machine.onEvent(CameraEvent.CAPTURE_FINISHED)
                            notifyState()
                        }
                        maybeApplyPendingAiReconfigure()
                    }
                    mainHandler.post { listener?.onCaptureFinished(outcome) }
                }
            }
        } catch (t: Throwable) {
            finishCaptureFailure(CameraFailure(CameraErrorCode.CAPTURE_FAILED, "${t.javaClass.simpleName}: ${t.message}"))
        } finally {
            image.close()
        }
    }

    private fun finishCaptureFailure(failure: CameraFailure) {
        if (!captureInFlight) return
        captureInFlight = false
        captureTimeout?.let { handler.removeCallbacks(it) }
        captureTimeout = null
        if (machine.state == CameraState.CAPTURING) {
            machine.onEvent(CameraEvent.CAPTURE_FINISHED)
            notifyState()
        }
        maybeApplyPendingAiReconfigure()
        val outcome = CaptureOutcome(success = false, error = failure.userMessage)
        mainHandler.post { listener?.onCaptureFinished(outcome) }
    }

    private fun maybeApplyPendingAiReconfigure() {
        if (!aiReconfigurePending) return
        aiReconfigurePending = false
        val device = cameraDevice ?: return
        if (pendingSession == null && pendingOpen == null && machine.state == CameraState.PREVIEWING &&
            captureSession != null
        ) {
            configureSession(device, generation)
        }
    }

    private fun finishFocusSession(fs: FocusSession, timedOut: Boolean = false) {
        if (fs.finished) return
        fs.finished = true
        fs.timeout?.let { handler.removeCallbacks(it) }
        if (activeFocus === fs) activeFocus = null
        val verdict = fs.tracker.verdict(fs.afMode)
        val ui = when (verdict) {
            AfVerdict.SUCCESS -> FocusUiState.FOCUSED
            AfVerdict.FAILED -> FocusUiState.FAILED
            else -> FocusUiState.FAILED
        }
        notifyFocusState(ui)
        if (timedOut && verdict != AfVerdict.SUCCESS) postMessage("对焦超时或未锁定，可再次点击画面对焦")
        scheduleFocusReset()
    }

    private fun scheduleFocusReset() {
        val token = ++focusResetToken
        handler.postDelayed(
            Runnable {
                if (token == focusResetToken && activeFocus == null && machine.state == CameraState.PREVIEWING) {
                    notifyFocusState(FocusUiState.IDLE)
                }
            },
            1600L,
        )
    }

    private fun cancelActiveFocus() {
        focusResetToken++
        activeFocus?.let { fs ->
            fs.finished = true
            fs.timeout?.let { handler.removeCallbacks(it) }
        }
        activeFocus = null
    }

    private fun cancelCapture() {
        captureInFlight = false
        captureTimeout?.let { handler.removeCallbacks(it) }
        captureTimeout = null
    }

    // ---------------------------------------------------------------------------------------------
    // Controls / helpers
    // ---------------------------------------------------------------------------------------------

    private fun applyControlsToBuilder(builder: CaptureRequest.Builder, caps: CameraCapabilities) {
        val ev = caps.evCapability
        if (ev != null && ev.supportsCompensation) {
            if (caps.availableRequestKeys.contains(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION.name)) {
                try {
                    builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, currentEvIndex)
                } catch (_: Throwable) {
                }
            }
        }
        val zoom = caps.zoomCapability ?: return
        if (zoom.useZoomRatioKey && caps.availableRequestKeys.contains(CaptureRequest.CONTROL_ZOOM_RATIO.name)) {
            try {
                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, currentZoomRatio)
            } catch (_: Throwable) {
            }
        } else {
            val active = zoom.activeArray
            if (active != null && caps.availableRequestKeys.contains(CaptureRequest.SCALER_CROP_REGION.name)) {
                val crop = ZoomMath.cropRectForZoom(active, currentZoomRatio, zoom.maxDigitalZoom)
                try {
                    builder.set(
                        CaptureRequest.SCALER_CROP_REGION,
                        Rect(crop.left, crop.top, crop.right, crop.bottom),
                    )
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun applyControlsToPreviewRequest() {
        val caps = capabilities ?: return
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        val callback = previewCallback ?: return
        applyControlsToBuilder(builder, caps)
        try {
            session.setRepeatingRequest(builder.build(), callback, handler)
        } catch (_: Throwable) {
            postMessage("更新相机参数失败")
        }
    }

    private fun afModeCode(mode: String?): Int = when (mode) {
        "CONTINUOUS_PICTURE" -> CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        "CONTINUOUS_VIDEO" -> CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
        "AUTO" -> CaptureRequest.CONTROL_AF_MODE_AUTO
        "MACRO" -> CaptureRequest.CONTROL_AF_MODE_MACRO
        else -> CaptureRequest.CONTROL_AF_MODE_OFF
    }

    private fun displayRotationDegrees(): Int {
        displayRotationOverride?.let { return it }
        val rotation = try {
            val dm = appContext.getSystemService(DisplayManager::class.java)
            dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        } catch (_: Throwable) {
            Surface.ROTATION_0
        }
        return when (rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    private fun computeJpegOrientation(caps: CameraCapabilities): Int {
        val sensor = caps.sensorOrientation
        val device = displayRotationDegrees()
        return if (caps.lensFacing == LensFacing.FRONT) {
            PreviewTransformCalculator.normalizeDegrees(sensor + device)
        } else {
            PreviewTransformCalculator.normalizeDegrees(sensor - device)
        }
    }

    private fun closeSessionAndReader() {
        // A new session may use a new camera/surface; discard the previous platform texture matrix
        // and crop until fresh preview frames are observed.
        platformTextureTransform = null
        lastCropRegion = null
        try {
            captureSession?.stopRepeating()
        } catch (_: Throwable) {
        }
        try {
            captureSession?.close()
        } catch (_: Throwable) {
        }
        captureSession = null
        previewCallback = null
        previewRequestBuilder = null
        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Throwable) {
        }
        imageReader = null
        aiGate.newGeneration()
        aiSessionIncludesAnalysis = false
        val aiReader = aiAnalysisReader
        aiAnalysisReader = null
        if (aiReader != null) {
            // Registry owns the exact state transition: close immediately when idle, defer when an
            // ML Kit chain still owns an acquired Image. Deferred readers are matched by identity
            // and closed once by finishAiReaderAfterFrame after the last associated frame ends.
            aiReaderRegistry.deactivate(aiReader)
        }
        aiReaderRegistry.closeAllDeferred()
    }

    private fun teardownPreviewSurface() {
        try {
            previewSurface?.release()
        } catch (_: Throwable) {
        }
        previewSurface = null
    }

    private fun closeCameraResources(releasePreviewSurface: Boolean) {
        generation++
        cancelActiveFocus()
        cancelCapture()
        pendingOpen?.let {
            handler.removeCallbacks(it.timeout)
            it.guard.abandon()?.close()
        }
        pendingOpen = null
        pendingSession?.let {
            handler.removeCallbacks(it.timeout)
            it.guard.abandon()?.close()
        }
        pendingSession = null
        closeSessionAndReader()
        try {
            cameraDevice?.close()
        } catch (_: Throwable) {
        }
        cameraDevice = null
        if (releasePreviewSurface) teardownPreviewSurface()
        notifyFocusState(FocusUiState.IDLE)
    }

    private fun handleFailure(failure: CameraFailure) {
        closeCameraResources(releasePreviewSurface = true)
        machine.onEvent(CameraEvent.FAILURE)
        notifyState()
        notifyFocusState(FocusUiState.IDLE)
        mainHandler.post { listener?.onError(failure) }
    }

    // ---------------------------------------------------------------------------------------------
    // Physical camera route diagnostics
    // ---------------------------------------------------------------------------------------------

    private fun resetRouteResults(caps: CameraCapabilities) {
        val declared = caps.physicalCameraIds
        if (routeCameraId != caps.cameraId) {
            routeCameraId = caps.cameraId
            routeResults.clear()
        }
        val keep = declared.toSet()
        routeResults.keys.retainAll(keep)
        declared.forEach { id ->
            if (!routeResults.containsKey(id)) routeResults[id] = PhysicalRouteResult(physicalCameraId = id)
        }
        routeResults.values.forEach { notifyPhysicalRoute(it) }
    }

    private fun updateRouteResult(result: PhysicalRouteResult) {
        routeResults[result.physicalCameraId] = result
        writeRouteReport()
        notifyPhysicalRoute(result)
    }

    private fun completePhysicalRouteTest(result: PhysicalRouteResult) {
        routeTester = null
        physicalRouteRunning = false
        updateRouteResult(result)
        if (started && permissionGranted && previewSurfaceTexture != null) {
            machine.forceState(CameraState.RECOVERING)
            notifyState()
            maybeOpenCamera()
        } else if (permissionGranted) {
            machine.forceState(CameraState.IDLE)
            notifyState()
        }
    }

    private fun cancelRouteTest() {
        val tester = routeTester
        routeTester = null
        physicalRouteRunning = false
        if (tester != null) tester.cancel()
    }

    private fun writeRouteReport() {
        try {
            val dir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
            val file = File(dir, PhysicalRouteReport.fileName())
            file.writeText(PhysicalRouteReport.toJson(routeResults.values.toList(), PhysicalRouteReport.utcNow()))
            routeReportPath = file.absolutePath
        } catch (_: Throwable) {
        }
    }

    private var routeReportPath: String? = null

    // ---------------------------------------------------------------------------------------------
    // Listener dispatch (always main thread)
    // ---------------------------------------------------------------------------------------------

    private fun notifyState() {
        val state = machine.state
        mainHandler.post { listener?.onStateChanged(state) }
    }

    private fun notifyCapabilities(caps: CameraCapabilities?) {
        mainHandler.post { listener?.onCapabilitiesChanged(caps) }
    }

    private fun notifyPreviewSize(size: SizeI?) {
        mainHandler.post { listener?.onPreviewSizeChanged(size) }
    }

    private fun notifyAiState() {
        val state = aiUiState
        mainHandler.post { listener?.onAiStateChanged(state) }
    }

    private fun notifyCameraInfo(cameraId: String?, facing: LensFacing, canSwitch: Boolean) {
        mainHandler.post { listener?.onCameraInfoChanged(cameraId, facing, canSwitch) }
    }

    private fun notifyFocusState(state: FocusUiState) {
        mainHandler.post { listener?.onFocusStateChanged(state) }
    }

    private fun notifyZoom(ratio: Float) {
        mainHandler.post { listener?.onZoomChanged(ratio) }
    }

    private fun notifyExposure(index: Int, ev: Float) {
        mainHandler.post { listener?.onExposureChanged(index, ev) }
    }

    private fun notifyPhysicalRoute(result: PhysicalRouteResult) {
        mainHandler.post { listener?.onPhysicalRouteUpdated(result) }
    }

    private fun postMessage(message: String) {
        mainHandler.post { listener?.onMessage(message) }
    }

    private fun runOnCamera(block: () -> Unit) {
        handler.post(block)
    }

    companion object {
        private const val OPEN_TIMEOUT_MS = 4_000L
        private const val SESSION_TIMEOUT_MS = 4_000L
        private const val CAPTURE_TIMEOUT_MS = 6_000L
        private const val FOCUS_TIMEOUT_MS = 2_800L
    }
}
