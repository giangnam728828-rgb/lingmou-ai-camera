package com.lingmou.aicamera.camera

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.view.Surface
import com.lingmou.aicamera.media.PhotoSaver

/**
 * Runs one real physical-camera output route test against an already-opened logical camera ID:
 * opens the logical camera, configures preview + JPEG outputs with OutputConfiguration
 * .setPhysicalCameraId(physicalId), waits for a real preview CaptureResult, captures a JPEG, saves
 * it to app-private storage and checks TotalCaptureResult physical camera results.
 *
 * Failure classification is evidence based:
 * - API argument / unsupported-operation exceptions (IllegalArgumentException,
 *   UnsupportedOperationException) are recorded as explicit unsupported evidence (UNSUPPORTED).
 * - Session onConfigureFailed, open failures, timeouts and capture/save failures are FAILED, with
 *   the original failure stage, exception/error type and message preserved.
 * - SUCCESS requires session + preview frame + JPEG + saved file + physical CaptureResult evidence.
 */
class PhysicalRouteTester(
    private val manager: CameraManager,
    private val cameraThread: CameraThread,
    private val photoSaver: PhotoSaver,
    private val logicalCameraId: String,
    private val physicalId: String,
    private val previewSurface: Surface,
    private val jpegSize: SizeI,
    private val onResult: (PhysicalRouteResult) -> Unit,
) {
    private val handler = cameraThread.handler
    private var finished = false
    private var attempted = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var openGuard = ResourceRaceGuard<CameraDevice>()
    private var sessionGuard = ResourceRaceGuard<CameraCaptureSession>()
    private val timeouts = mutableListOf<Runnable>()

    private var sessionConfigured = false
    private var previewFrameObserved = false
    private var jpegCaptured = false
    private var jpegSaved = false
    private var jpegWidth: Int? = null
    private var jpegHeight: Int? = null
    private var jpegBytes: Long? = null
    private var savedPath: String? = null
    private var physicalResultPresent = false
    private var physicalResultIds: List<String> = emptyList()
    private var explicitUnsupported = false
    private var failureStage: String? = null
    private var failureType: String? = null
    private var error: String? = null

    private var stillRequested = false

    fun run() {
        attempted = true
        val overall = Runnable { fail("timeout", "Timeout", error ?: "physical route test timeout") }
        timeouts += overall
        handler.postDelayed(overall, OVERALL_TIMEOUT_MS)
        openCamera()
    }

    fun cancel() {
        fail("cancelled", "Cancelled", "physical route test cancelled")
    }

    private fun isExplicitUnsupported(t: Throwable): Boolean =
        t is IllegalArgumentException || t is UnsupportedOperationException

    private fun recordFailure(
        stage: String,
        type: String,
        message: String,
        unsupported: Boolean = false,
    ) {
        if (failureStage == null) {
            failureStage = stage
            failureType = type
        }
        if (message.isNotBlank()) error = message
        if (unsupported) explicitUnsupported = true
    }

    private fun fail(stage: String, type: String, message: String, unsupported: Boolean = false) {
        recordFailure(stage, type, message, unsupported)
        finish()
    }

    // Caller (Camera2Engine) verifies CAMERA permission before starting the test and cancels on revoke.
    @SuppressLint("MissingPermission")
    private fun openCamera() {
        val guard = ResourceRaceGuard<CameraDevice>()
        openGuard = guard
        val timeout = Runnable {
            if (finished) return@Runnable
            val late = guard.abandon()
            late?.close()
            fail("open", "Timeout", "openCamera timeout")
        }
        timeouts += timeout
        handler.postDelayed(timeout, OPEN_TIMEOUT_MS)
        try {
            manager.openCamera(logicalCameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    val closeNow = guard.deliver(camera)
                    if (closeNow) {
                        camera.close()
                        return
                    }
                    val accepted = guard.claim()
                    if (accepted == null) {
                        camera.close()
                        return
                    }
                    if (finished) {
                        accepted.close()
                        return
                    }
                    device = accepted
                    configureSession(accepted)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (!finished) fail("open", "CameraDisconnected", "camera disconnected")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (!finished) fail("open", "CameraDeviceError", "camera error=$error")
                }
            }, handler)
        } catch (t: Throwable) {
            val late = guard.abandon()
            late?.close()
            // A logical camera that already works being unable to open again is a runtime failure,
            // not evidence that the physical route is unsupported.
            fail(
                "open",
                t.javaClass.simpleName.ifBlank { "Throwable" },
                "openCamera error: ${t.javaClass.simpleName}: ${t.message}",
                unsupported = false,
            )
        }
    }

    private fun configureSession(camera: CameraDevice) {
        val imageReader = try {
            ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
        } catch (t: Throwable) {
            fail(
                "preview_setup",
                t.javaClass.simpleName.ifBlank { "Throwable" },
                "ImageReader error: ${t.javaClass.simpleName}: ${t.message}",
            )
            return
        }
        reader = imageReader
        val outputs = try {
            val previewConfig = OutputConfiguration(previewSurface)
            previewConfig.setPhysicalCameraId(physicalId)
            val jpegConfig = OutputConfiguration(imageReader.surface)
            jpegConfig.setPhysicalCameraId(physicalId)
            listOf(previewConfig, jpegConfig)
        } catch (t: Throwable) {
            fail(
                "output_configuration",
                t.javaClass.simpleName.ifBlank { "Throwable" },
                "physical OutputConfiguration rejected: ${t.javaClass.simpleName}: ${t.message}",
                unsupported = isExplicitUnsupported(t),
            )
            return
        }
        val guard = ResourceRaceGuard<CameraCaptureSession>()
        sessionGuard = guard
        val timeout = Runnable {
            if (finished) return@Runnable
            val late = guard.abandon()
            late?.close()
            fail("session_configure", "Timeout", "session configure timeout")
        }
        timeouts += timeout
        handler.postDelayed(timeout, SESSION_TIMEOUT_MS)
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                val closeNow = guard.deliver(session)
                if (closeNow) {
                    session.close()
                    return
                }
                val accepted = guard.claim()
                if (accepted == null) {
                    session.close()
                    return
                }
                if (finished) {
                    accepted.close()
                    return
                }
                this@PhysicalRouteTester.session = accepted
                sessionConfigured = true
                startPreview(camera, accepted, imageReader)
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                session.close()
                // onConfigureFailed alone is NOT proof that the device/HAL lacks physical route
                // support; record it as a normal session configuration failure (FAILED).
                fail(
                    "session_configure",
                    "SessionConfigureFailed",
                    "session configure failed (onConfigureFailed) for physical camera $physicalId",
                    unsupported = false,
                )
            }
        }
        try {
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                cameraThread.executor,
                callback,
            )
            camera.createCaptureSession(config)
        } catch (t: Throwable) {
            val late = guard.abandon()
            late?.close()
            fail(
                "session_create",
                t.javaClass.simpleName.ifBlank { "Throwable" },
                "createCaptureSession: ${t.javaClass.simpleName}: ${t.message}",
                unsupported = isExplicitUnsupported(t),
            )
        }
    }

    private fun startPreview(camera: CameraDevice, session: CameraCaptureSession, imageReader: ImageReader) {
        val builder = try {
            camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                try {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                } catch (_: Throwable) {
                }
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
        } catch (t: Throwable) {
            fail(
                "preview",
                t.javaClass.simpleName.ifBlank { "Throwable" },
                "preview request error: ${t.javaClass.simpleName}: ${t.message}",
            )
            return
        }
        val repeating = try {
            builder.build()
        } catch (t: Throwable) {
            fail(
                "preview",
                t.javaClass.simpleName.ifBlank { "Throwable" },
                "preview request build error: ${t.javaClass.simpleName}: ${t.message}",
            )
            return
        }
        imageReader.setOnImageAvailableListener({ reader ->
            val image = try {
                reader.acquireNextImage()
            } catch (_: Throwable) {
                null
            } ?: return@setOnImageAvailableListener
            try {
                if (finished) return@setOnImageAvailableListener
                val buffer = image.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                if (bytes.isEmpty()) {
                    fail("capture", "EmptyJpeg", "empty JPEG image")
                    return@setOnImageAvailableListener
                }
                jpegCaptured = true
                jpegWidth = image.width
                jpegHeight = image.height
                jpegBytes = bytes.size.toLong()
                val fileName = "physical_${physicalId}_${System.currentTimeMillis()}.jpg"
                Thread({
                    try {
                        val file = photoSaver.saveDebugJpeg(bytes, fileName)
                        cameraThread.post {
                            if (!finished) {
                                jpegSaved = true
                                savedPath = file.absolutePath
                                maybeFinishAfterEvidence()
                            }
                        }
                    } catch (t: Throwable) {
                        cameraThread.post {
                            if (!finished) {
                                fail(
                                    "save",
                                    t.javaClass.simpleName.ifBlank { "Throwable" },
                                    "jpeg save failed: ${t.javaClass.simpleName}: ${t.message}",
                                )
                            }
                        }
                    }
                }, "lingmou-route-save").start()
            } catch (t: Throwable) {
                fail(
                    "capture",
                    t.javaClass.simpleName.ifBlank { "Throwable" },
                    "jpeg read failed: ${t.javaClass.simpleName}: ${t.message}",
                )
            } finally {
                image.close()
            }
        }, handler)

        val previewCallback = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                if (!previewFrameObserved) {
                    previewFrameObserved = true
                    capturePhysicalEvidence(result)
                    postStillCapture(camera, session, imageReader)
                }
            }

            override fun onCaptureFailed(
                session: CameraCaptureSession,
                request: CaptureRequest,
                failure: CaptureFailure,
            ) {
                if (!finished && !previewFrameObserved) {
                    fail(
                        "preview",
                        "CaptureFailed",
                        "preview capture failed reason=${failure.reason} frame=${failure.frameNumber}",
                    )
                }
            }
        }
        try {
            session.setRepeatingRequest(repeating, previewCallback, handler)
        } catch (t: Throwable) {
            fail(
                "preview",
                t.javaClass.simpleName.ifBlank { "Throwable" },
                "setRepeatingRequest failed: ${t.javaClass.simpleName}: ${t.message}",
            )
            return
        }
        val frameTimeout = Runnable {
            if (!finished && !previewFrameObserved) {
                fail(
                    "preview",
                    "Timeout",
                    "no preview CaptureResult from physical output within timeout",
                )
            }
        }
        timeouts += frameTimeout
        handler.postDelayed(frameTimeout, FRAME_TIMEOUT_MS)
    }

    private fun postStillCapture(
        camera: CameraDevice,
        session: CameraCaptureSession,
        imageReader: ImageReader,
    ) {
        if (stillRequested || finished) return
        stillRequested = true
        val builder = try {
            camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(imageReader.surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                try {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                } catch (_: Throwable) {
                }
                set(CaptureRequest.JPEG_ORIENTATION, 0)
            }
        } catch (t: Throwable) {
            fail(
                "capture",
                t.javaClass.simpleName.ifBlank { "Throwable" },
                "still request error: ${t.javaClass.simpleName}: ${t.message}",
            )
            return
        }
        val callback = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                capturePhysicalEvidence(result)
                maybeFinishAfterEvidence()
            }

            override fun onCaptureFailed(
                session: CameraCaptureSession,
                request: CaptureRequest,
                failure: CaptureFailure,
            ) {
                fail(
                    "capture",
                    "CaptureFailed",
                    "still capture failed reason=${failure.reason} frame=${failure.frameNumber}",
                )
            }
        }
        val timeout = Runnable {
            if (!finished) {
                fail(
                    "capture",
                    "Timeout",
                    if (!jpegCaptured) "still capture timeout" else "missing physical camera CaptureResult",
                )
            }
        }
        timeouts += timeout
        handler.postDelayed(timeout, CAPTURE_TIMEOUT_MS)
        try {
            session.capture(builder.build(), callback, handler)
        } catch (t: Throwable) {
            fail(
                "capture",
                t.javaClass.simpleName.ifBlank { "Throwable" },
                "still capture error: ${t.javaClass.simpleName}: ${t.message}",
            )
        }
    }

    private fun capturePhysicalEvidence(result: TotalCaptureResult) {
        val ids: Set<String> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                result.physicalCameraTotalResults?.keys ?: emptySet()
            } else {
                result.physicalCameraResults?.keys ?: emptySet()
            }
        } catch (_: Throwable) {
            emptySet()
        }
        val collected = linkedSetOf<String>()
        collected.addAll(ids)
        val activePhysicalId = try {
            result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)
        } catch (_: Throwable) {
            null
        }
        if (!activePhysicalId.isNullOrBlank()) collected.add("active:$activePhysicalId")
        if (collected.isNotEmpty()) physicalResultIds = collected.toList().sorted()
        if (ids.contains(physicalId) || activePhysicalId == physicalId) {
            physicalResultPresent = true
        }
    }

    private fun maybeFinishAfterEvidence() {
        if (!finished && jpegSaved && physicalResultPresent) {
            finish()
        }
    }

    private fun finish() {
        if (finished) return
        finished = true
        timeouts.forEach { handler.removeCallbacks(it) }
        timeouts.clear()
        // Any not-yet-delivered or unclaimed resources are closed exactly once here.
        openGuard.abandon()?.close()
        sessionGuard.abandon()?.close()
        try {
            session?.stopRepeating()
        } catch (_: Throwable) {
        }
        try {
            session?.close()
        } catch (_: Throwable) {
        }
        session = null
        try {
            reader?.setOnImageAvailableListener(null, null)
            reader?.close()
        } catch (_: Throwable) {
        }
        reader = null
        try {
            device?.close()
        } catch (_: Throwable) {
        }
        device = null

        val status = PhysicalRouteDecider.decide(
            PhysicalRouteEvidence(
                attempted = attempted,
                sessionConfigured = sessionConfigured,
                previewFrameObserved = previewFrameObserved,
                jpegCaptured = jpegCaptured,
                jpegSaved = jpegSaved,
                physicalResultPresent = physicalResultPresent,
                explicitUnsupported = explicitUnsupported,
                error = error,
            ),
        )
        val result = PhysicalRouteResult(
            physicalCameraId = physicalId,
            status = status,
            attempted = attempted,
            sessionConfigured = sessionConfigured,
            previewFrameObserved = previewFrameObserved,
            jpegCaptured = jpegCaptured,
            jpegSaved = jpegSaved,
            jpegWidth = jpegWidth,
            jpegHeight = jpegHeight,
            jpegBytes = jpegBytes,
            savedPath = savedPath,
            physicalResultPresent = physicalResultPresent,
            physicalResultIds = physicalResultIds,
            failureStage = failureStage,
            failureType = failureType,
            explicitUnsupported = explicitUnsupported,
            error = error,
        )
        onResult(result)
    }

    companion object {
        private const val OVERALL_TIMEOUT_MS = 15_000L
        private const val OPEN_TIMEOUT_MS = 4_000L
        private const val SESSION_TIMEOUT_MS = 4_000L
        private const val FRAME_TIMEOUT_MS = 3_000L
        private const val CAPTURE_TIMEOUT_MS = 5_000L
    }
}
