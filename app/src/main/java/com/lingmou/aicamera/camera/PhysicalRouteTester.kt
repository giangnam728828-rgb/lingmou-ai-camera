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
 * Every step has a timeout; finish() is idempotent and releases all resources on the camera thread.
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
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var openGuard = ResourceRaceGuard<CameraDevice>()
    private var sessionGuard = ResourceRaceGuard<CameraCaptureSession>()
    private val timeouts = mutableListOf<Runnable>()

    private var sessionConfigured = false
    private var configureFailed = false
    private var previewFrameObserved = false
    private var jpegCaptured = false
    private var jpegSaved = false
    private var jpegWidth: Int? = null
    private var jpegHeight: Int? = null
    private var jpegBytes: Long? = null
    private var savedPath: String? = null
    private var physicalResultPresent = false
    private var physicalResultIds: List<String> = emptyList()
    private var error: String? = null

    private var stillRequested = false

    fun run() {
        val overall = Runnable { finish(error ?: "physical route test timeout") }
        timeouts += overall
        handler.postDelayed(overall, OVERALL_TIMEOUT_MS)
        openCamera()
    }

    fun cancel() {
        finish(error = "physical route test cancelled")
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
            finish(error = "openCamera timeout")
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
                    if (!finished) finish(error = "camera disconnected")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (!finished) finish(error = "camera error=$error")
                }
            }, handler)
        } catch (t: Throwable) {
            val late = guard.abandon()
            late?.close()
            finish(error = "openCamera error: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun configureSession(camera: CameraDevice) {
        val imageReader = try {
            ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
        } catch (t: Throwable) {
            finish(error = "ImageReader error: ${t.javaClass.simpleName}: ${t.message}")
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
            configureFailed = true
            finish(error = "physical OutputConfiguration rejected: ${t.javaClass.simpleName}: ${t.message}")
            return
        }
        val guard = ResourceRaceGuard<CameraCaptureSession>()
        sessionGuard = guard
        val timeout = Runnable {
            if (finished) return@Runnable
            val late = guard.abandon()
            late?.close()
            configureFailed = true
            finish(error = "session configure timeout")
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
                configureFailed = true
                finish(error = "session configure failed for physical camera $physicalId")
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
            configureFailed = t is IllegalArgumentException || t is UnsupportedOperationException
            finish(error = "createCaptureSession: ${t.javaClass.simpleName}: ${t.message}")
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
            finish(error = "preview request error: ${t.javaClass.simpleName}: ${t.message}")
            return
        }
        val repeating = try {
            builder.build()
        } catch (t: Throwable) {
            finish(error = "preview request build error: ${t.message}")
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
                    finish(error = "empty JPEG image")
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
                            jpegSaved = true
                            savedPath = file.absolutePath
                            maybeFinishAfterEvidence()
                        }
                    } catch (t: Throwable) {
                        cameraThread.post { finish(error = "jpeg save failed: ${t.message}") }
                    }
                }, "lingmou-route-save").start()
            } catch (t: Throwable) {
                finish(error = "jpeg read failed: ${t.message}")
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
                    finish(error = "preview capture failed reason=${failure.reason}")
                }
            }
        }
        try {
            session.setRepeatingRequest(repeating, previewCallback, handler)
        } catch (t: Throwable) {
            finish(error = "setRepeatingRequest failed: ${t.javaClass.simpleName}: ${t.message}")
            return
        }
        val frameTimeout = Runnable {
            if (!finished && !previewFrameObserved) {
                finish(error = "no preview CaptureResult from physical output within timeout")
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
            finish(error = "still request error: ${t.javaClass.simpleName}: ${t.message}")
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
                finish(error = "still capture failed reason=${failure.reason}")
            }
        }
        val timeout = Runnable {
            if (!finished) {
                finish(error = error ?: if (!jpegCaptured) "still capture timeout" else "missing physical camera CaptureResult")
            }
        }
        timeouts += timeout
        handler.postDelayed(timeout, CAPTURE_TIMEOUT_MS)
        try {
            session.capture(builder.build(), callback, handler)
        } catch (t: Throwable) {
            finish(error = "still capture error: ${t.javaClass.simpleName}: ${t.message}")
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

    private fun finish(error: String? = null) {
        if (finished) return
        finished = true
        if (error != null) this.error = error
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
            sessionConfigured = sessionConfigured,
            previewFrameObserved = previewFrameObserved,
            jpegCaptured = jpegCaptured,
            jpegSaved = jpegSaved,
            physicalResultPresent = physicalResultPresent,
            configureFailed = configureFailed,
            error = this.error,
        )
        val result = PhysicalRouteResult(
            physicalCameraId = physicalId,
            status = status,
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
            error = this.error,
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
