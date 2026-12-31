package com.lingmou.aicamera.probe

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class PreviewTarget(
    val surface: Surface,
    val surfaceTexture: SurfaceTexture,
)

/**
 * Executes runtime Camera2 probes one camera at a time. Every test opens its own camera device,
 * waits with bounded timeouts, reads actual values from CaptureResult (never from requests) and
 * releases session/device/ImageReader/surfaces in finally blocks.
 */
class CameraRuntimeTester(private val context: Context) : AutoCloseable {
    private val manager: CameraManager = context.getSystemService(CameraManager::class.java)
    private val callbackThread = HandlerThread("probe-camera-callbacks").apply { start() }
    private val callbackHandler = Handler(callbackThread.looper)
    private val callbackExecutor = Executor { command -> callbackHandler.post(command) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private data class OpenHandle(
        val device: CameraDevice?,
        val closedLatch: CountDownLatch?,
        val errorType: String?,
        val errorMessage: String?,
        val timedOut: Boolean,
    )

    private data class SessionHandle(
        val session: CameraCaptureSession?,
        val errorType: String?,
        val errorMessage: String?,
        val timedOut: Boolean,
    )

    private data class CaptureOutcome(
        val result: TotalCaptureResult?,
        val image: Image?,
        val errorType: String?,
        val errorMessage: String?,
        val timedOut: Boolean,
    )

    override fun close() {
        try {
            callbackThread.quitSafely()
        } catch (_: Throwable) {
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 1. Preview + JPEG capture
    // ---------------------------------------------------------------------------------------------
    fun runPreviewAndJpegTest(cameraId: String, target: PreviewTarget?, outputDir: File): RuntimeTestResult {
        val startedAt = utcNow()
        val startNs = System.nanoTime()
        val notes = mutableListOf<String>()
        val requestValues = linkedMapOf<String, Any?>()

        fun finish(
            status: String,
            message: String?,
            captureResult: Map<String, Any?>? = null,
            output: RuntimeOutput? = null,
            errorType: String? = null,
            errorMessage: String? = null,
            timedOut: Boolean = false,
        ): RuntimeTestResult = RuntimeTestResult(
            cameraId = cameraId,
            test = "preview_jpeg",
            status = status,
            startedAtUtc = startedAt,
            durationMs = elapsedMs(startNs),
            message = message,
            requestValues = requestValues.ifEmpty { null },
            captureResult = captureResult,
            output = output,
            errorType = errorType,
            errorMessage = errorMessage,
            timedOut = timedOut,
            notes = notes.toList(),
        )

        if (target == null) {
            return finish(
                "failed", "Preview surface is not available",
                errorType = "PreviewSurfaceUnavailable",
                errorMessage = "TextureView surface is not ready",
            )
        }
        val chars = try {
            manager.getCameraCharacteristics(cameraId)
        } catch (t: Throwable) {
            return finish("failed", "getCameraCharacteristics failed", errorType = t.javaClass.simpleName, errorMessage = t.message)
        }
        val previewSize = CapabilityMapper.selectPreviewTestSize(previewSizes(chars).orEmpty())
        val jpegSize = CapabilityMapper.selectJpegTestSize(jpegSizes(chars).orEmpty())
        if (previewSize == null || jpegSize == null) {
            notes += "previewSizes=${formatSizes(previewSizes(chars))}; jpegSizes=${formatSizes(jpegSizes(chars))}"
            return finish("unsupported", "No supported preview or JPEG output size reported", errorType = "NoOutputSize")
        }
        val previewApplied = applyPreviewSize(target, previewSize.width, previewSize.height)
        if (!previewApplied) {
            return finish("failed", "Could not apply preview buffer size", errorType = "PreviewSurfaceUnavailable")
        }
        notes += "previewSize=${previewSize.width}x${previewSize.height}; jpegTestSize=${jpegSize.width}x${jpegSize.height} (selected from device-reported sizes)"

        val open = openCamera(cameraId)
        val device = open.device
        if (device == null) {
            return finish(
                if (open.timedOut) "timeout" else "failed",
                "openCamera failed: ${open.errorType}",
                errorType = open.errorType,
                errorMessage = open.errorMessage,
                timedOut = open.timedOut,
            )
        }
        var reader: ImageReader? = null
        var session: CameraCaptureSession? = null
        var outcomeImage: Image? = null
        try {
            reader = try {
                ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
            } catch (t: Throwable) {
                return finish("failed", "ImageReader creation failed", errorType = t.javaClass.simpleName, errorMessage = t.message)
            }
            val sessionHandle = createSession(device, listOf(target.surface, reader.surface))
            session = sessionHandle.session
            if (session == null) {
                return finish(
                    if (sessionHandle.timedOut) "timeout" else "failed",
                    "createCaptureSession failed: ${sessionHandle.errorType}",
                    errorType = sessionHandle.errorType,
                    errorMessage = sessionHandle.errorMessage,
                    timedOut = sessionHandle.timedOut,
                )
            }

            val keys = availableKeys(chars)
            val afModes = CapabilityMapper.afModes(getCharacteristic(chars, CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES))
            val previewAf = choosePreviewAfMode(afModes)

            val previewBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            previewBuilder.addTarget(target.surface)
            previewBuilder.setIfAvailable(keys, "CONTROL_MODE", CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            applyAfMode(previewBuilder, keys, previewAf)
            previewBuilder.setIfAvailable(keys, "FLASH_MODE", CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            val previewRequest = previewBuilder.build()
            requestValues["preview.CONTROL_MODE"] = "AUTO"
            if (previewAf != null) requestValues["preview.CONTROL_AF_MODE"] = previewAf
            if (keys == null || keys.contains("FLASH_MODE")) requestValues["preview.FLASH_MODE"] = "OFF"

            val previewLatch = CountDownLatch(1)
            val previewCallback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    previewLatch.countDown()
                }
            }
            val repeatingStarted = try {
                session.setRepeatingRequest(previewRequest, previewCallback, callbackHandler)
                true
            } catch (t: Throwable) {
                notes += "setRepeatingRequest error: ${t.javaClass.simpleName}: ${t.message}"
                false
            }
            val previewResultReceived = repeatingStarted && previewLatch.await(2500L, TimeUnit.MILLISECONDS)
            notes += "previewRepeatingStarted=$repeatingStarted; previewCaptureResultReceived=$previewResultReceived"
            if (!repeatingStarted) {
                return finish("failed", "Preview repeating request was rejected", errorType = "PreviewRepeatingFailed")
            }
            if (!previewResultReceived) {
                return finish("timeout", "Preview produced no CaptureResult within 2500ms", errorType = "PreviewTimeout", timedOut = true)
            }

            val stillBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            stillBuilder.addTarget(reader.surface)
            applyAfMode(stillBuilder, keys, previewAf)
            stillBuilder.setIfAvailable(keys, "FLASH_MODE", CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            requestValues["still.CONTROL_AF_MODE"] = previewAf ?: "not_set"
            requestValues["still.FLASH_MODE"] = if (keys == null || keys.contains("FLASH_MODE")) "OFF" else "not_set"
            requestValues["still.outputFormat"] = "JPEG"
            requestValues["still.outputSize"] = "${jpegSize.width}x${jpegSize.height}"
            val stillRequest = stillBuilder.build()

            val outcome = captureStill(session, stillRequest, reader)
            outcomeImage = outcome.image
            val captureResult = captureResultMap(outcome.result)
            if (outcome.result == null || outcome.image == null) {
                notes += "captureStatus=result:${outcome.result != null}, image:${outcome.image != null}"
                return finish(
                    if (outcome.timedOut) "timeout" else "failed",
                    "JPEG capture failed: ${outcome.errorType}",
                    captureResult = captureResult,
                    errorType = outcome.errorType,
                    errorMessage = outcome.errorMessage,
                    timedOut = outcome.timedOut,
                )
            }
            val output = saveJpegImage(outcome.image, outputDir, "preview_jpeg_${safeName(cameraId)}")
            if (output == null) {
                return finish("failed", "JPEG image was captured but could not be saved", captureResult = captureResult, errorType = "OutputWriteFailed")
            }
            notes += "jpegSavedInAppPrivateDir=true"
            return finish(
                "success",
                "Preview frames observed and one JPEG captured",
                captureResult = captureResult,
                output = output,
            )
        } catch (t: Throwable) {
            return finish("failed", "Unexpected failure during preview/JPEG test", errorType = t.javaClass.simpleName, errorMessage = t.message)
        } finally {
            try {
                outcomeImage?.close()
            } catch (_: Throwable) {
            }
            try {
                session?.stopRepeating()
            } catch (_: Throwable) {
            }
            try {
                session?.close()
            } catch (_: Throwable) {
            }
            try {
                reader?.close()
            } catch (_: Throwable) {
            }
            closeHandle(open)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 2. AF trigger test
    // ---------------------------------------------------------------------------------------------
    fun runAfTest(cameraId: String, target: PreviewTarget?): RuntimeTestResult {
        val startedAt = utcNow()
        val startNs = System.nanoTime()
        val notes = mutableListOf<String>()
        val requestValues = linkedMapOf<String, Any?>()

        fun finish(
            status: String,
            message: String?,
            captureResult: Map<String, Any?>? = null,
            errorType: String? = null,
            errorMessage: String? = null,
            timedOut: Boolean = false,
        ): RuntimeTestResult = RuntimeTestResult(
            cameraId = cameraId,
            test = "af_trigger",
            status = status,
            startedAtUtc = startedAt,
            durationMs = elapsedMs(startNs),
            message = message,
            requestValues = requestValues.ifEmpty { null },
            captureResult = captureResult,
            output = null,
            errorType = errorType,
            errorMessage = errorMessage,
            timedOut = timedOut,
            notes = notes.toList(),
        )

        if (target == null) {
            return finish("failed", "Preview surface is not available", errorType = "PreviewSurfaceUnavailable")
        }
        val chars = try {
            manager.getCameraCharacteristics(cameraId)
        } catch (t: Throwable) {
            return finish("failed", "getCameraCharacteristics failed", errorType = t.javaClass.simpleName, errorMessage = t.message)
        }
        val afModes = CapabilityMapper.afModes(getCharacteristic(chars, CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES))
        if (!CapabilityMapper.isAfTriggerSupported(afModes)) {
            notes += "afModes=${afModes ?: "not_reported"}"
            return finish("unsupported", "No trigger-capable AF mode reported", errorType = "AfUnsupported")
        }
        val chosenAf = chooseAfModeForTrigger(afModes) ?: return finish("unsupported", "No AF mode available", errorType = "AfUnsupported")
        val previewSize = CapabilityMapper.selectPreviewTestSize(previewSizes(chars).orEmpty())
        if (previewSize == null) {
            return finish("unsupported", "No supported preview size reported", errorType = "NoOutputSize")
        }
        if (!applyPreviewSize(target, previewSize.width, previewSize.height)) {
            return finish("failed", "Could not apply preview buffer size", errorType = "PreviewSurfaceUnavailable")
        }
        notes += "previewSize=${previewSize.width}x${previewSize.height}; afModes=${afModes}"

        val open = openCamera(cameraId)
        val device = open.device
        if (device == null) {
            return finish(
                if (open.timedOut) "timeout" else "failed",
                "openCamera failed: ${open.errorType}",
                errorType = open.errorType,
                errorMessage = open.errorMessage,
                timedOut = open.timedOut,
            )
        }
        var session: CameraCaptureSession? = null
        try {
            val sessionHandle = createSession(device, listOf(target.surface))
            session = sessionHandle.session
            if (session == null) {
                return finish(
                    if (sessionHandle.timedOut) "timeout" else "failed",
                    "createCaptureSession failed: ${sessionHandle.errorType}",
                    errorType = sessionHandle.errorType,
                    errorMessage = sessionHandle.errorMessage,
                    timedOut = sessionHandle.timedOut,
                )
            }
            val keys = availableKeys(chars)
            val previewBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            previewBuilder.addTarget(target.surface)
            previewBuilder.setIfAvailable(keys, "CONTROL_MODE", CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            applyAfMode(previewBuilder, keys, chosenAf)
            previewBuilder.setIfAvailable(keys, "FLASH_MODE", CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            val previewLatch = CountDownLatch(1)
            val previewCallback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    previewLatch.countDown()
                }
            }
            try {
                session.setRepeatingRequest(previewBuilder.build(), previewCallback, callbackHandler)
            } catch (t: Throwable) {
                return finish("failed", "Preview repeating request was rejected", errorType = t.javaClass.simpleName, errorMessage = t.message)
            }
            previewLatch.await(2000L, TimeUnit.MILLISECONDS)

            val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            triggerBuilder.addTarget(target.surface)
            triggerBuilder.setIfAvailable(keys, "CONTROL_MODE", CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            applyAfMode(triggerBuilder, keys, chosenAf)
            triggerBuilder.setIfAvailable(keys, "CONTROL_AF_TRIGGER", CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
            triggerBuilder.setIfAvailable(keys, "FLASH_MODE", CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            requestValues["CONTROL_AF_MODE"] = chosenAf
            requestValues["CONTROL_AF_TRIGGER"] = "START"
            if (keys == null || keys.contains("FLASH_MODE")) requestValues["FLASH_MODE"] = "OFF"

            val completionLatch = CountDownLatch(1)
            val terminalState = AtomicReference<String?>()
            val terminalResult = AtomicReference<TotalCaptureResult?>()
            val observed = Collections.synchronizedList(mutableListOf<String>())
            val callback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    terminalResult.set(result)
                    val state = result.get(CaptureResult.CONTROL_AF_STATE)
                    val stateName = state?.let { CapabilityMapper.afState(it) }
                    if (stateName != null) {
                        synchronized(observed) {
                            if (observed.isEmpty() || observed.last() != stateName) observed.add(stateName)
                        }
                        if (stateName == "FOCUSED_LOCKED" || stateName == "NOT_FOCUSED_LOCKED") {
                            terminalState.set(stateName)
                            completionLatch.countDown()
                        }
                    }
                }
            }
            try {
                session.capture(triggerBuilder.build(), callback, callbackHandler)
            } catch (t: Throwable) {
                return finish("failed", "AF trigger capture request failed", errorType = t.javaClass.simpleName, errorMessage = t.message)
            }
            val completed = completionLatch.await(4500L, TimeUnit.MILLISECONDS)
            val terminal = terminalState.get()
            val observedText = synchronized(observed) { observed.joinToString(" -> ") }.ifEmpty { "none" }
            notes += "observedAfStates=$observedText"
            val captureResult = captureResultMap(terminalResult.get())
            return when {
                !completed -> finish(
                    "timeout", "AF trigger did not reach FOCUSED_LOCKED/NOT_FOCUSED_LOCKED within 4500ms",
                    captureResult = captureResult, errorType = "AfTimeout", errorMessage = "observedAfStates=$observedText", timedOut = true,
                )
                terminal == "FOCUSED_LOCKED" -> finish(
                    "success", "AF trigger completed with FOCUSED_LOCKED",
                    captureResult = captureResult,
                )
                else -> finish(
                    "failed", "AF trigger completed with ${terminal ?: "unknown"}",
                    captureResult = captureResult, errorType = "AfNotFocused", errorMessage = "terminalAfState=${terminal ?: "null"}",
                )
            }
        } catch (t: Throwable) {
            return finish("failed", "Unexpected failure during AF test", errorType = t.javaClass.simpleName, errorMessage = t.message)
        } finally {
            try {
                session?.stopRepeating()
            } catch (_: Throwable) {
            }
            try {
                session?.close()
            } catch (_: Throwable) {
            }
            closeHandle(open)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 3. Manual exposure / ISO test
    // ---------------------------------------------------------------------------------------------
    fun runManualExposureTest(cameraId: String, target: PreviewTarget?, outputDir: File): RuntimeTestResult {
        val startedAt = utcNow()
        val startNs = System.nanoTime()
        val notes = mutableListOf<String>()
        val requestValues = linkedMapOf<String, Any?>()

        fun finish(
            status: String,
            message: String?,
            captureResult: Map<String, Any?>? = null,
            output: RuntimeOutput? = null,
            errorType: String? = null,
            errorMessage: String? = null,
            timedOut: Boolean = false,
        ): RuntimeTestResult = RuntimeTestResult(
            cameraId = cameraId,
            test = "manual_exposure",
            status = status,
            startedAtUtc = startedAt,
            durationMs = elapsedMs(startNs),
            message = message,
            requestValues = requestValues.ifEmpty { null },
            captureResult = captureResult,
            output = output,
            errorType = errorType,
            errorMessage = errorMessage,
            timedOut = timedOut,
            notes = notes.toList(),
        )

        if (target == null) {
            return finish("failed", "Preview surface is not available", errorType = "PreviewSurfaceUnavailable")
        }
        val chars = try {
            manager.getCameraCharacteristics(cameraId)
        } catch (t: Throwable) {
            return finish("failed", "getCameraCharacteristics failed", errorType = t.javaClass.simpleName, errorMessage = t.message)
        }
        val caps = CapabilityMapper.capabilities(getCharacteristic(chars, CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES))
        val aeModes = CapabilityMapper.aeModes(getCharacteristic(chars, CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES))
        val requestKeys = try {
            chars.availableCaptureRequestKeys.map { it.name }
        } catch (_: Throwable) {
            null
        }
        val exposureRange = getCharacteristic(chars, CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?.let { LongRangePayload(it.lower, it.upper) }
        val sensitivityRange = getCharacteristic(chars, CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            ?.let { IntRangePayload(it.lower, it.upper) }
        val manualSensor = CapabilityMapper.supportsManualSensor(caps)
        val aeOff = CapabilityMapper.supportsAeOff(aeModes)
        val requestKeyOk = CapabilityMapper.hasManualExposureRequestKeys(requestKeys)
        val settings = CapabilityMapper.selectManualTestSettings(sensitivityRange, exposureRange)
        notes += "preconditions: MANUAL_SENSOR=$manualSensor; AE_OFF=$aeOff; requestKeysAvailable=$requestKeyOk; " +
            "sensitivityRange=${sensitivityRange}; exposureRange=$exposureRange"
        if (!manualSensor || !aeOff || !requestKeyOk || settings == null) {
            return finish(
                "unsupported",
                "Manual exposure/ISO preconditions are not met; test not executed",
                errorType = "ManualExposureUnsupported",
                errorMessage = "MANUAL_SENSOR=$manualSensor, AE_OFF=$aeOff, requestKeys=$requestKeyOk, settings=$settings",
            )
        }
        val previewSize = CapabilityMapper.selectPreviewTestSize(previewSizes(chars).orEmpty())
        val jpegSize = CapabilityMapper.selectJpegTestSize(jpegSizes(chars).orEmpty())
        if (previewSize == null || jpegSize == null) {
            return finish("unsupported", "No supported preview or JPEG output size reported", errorType = "NoOutputSize")
        }
        if (!applyPreviewSize(target, previewSize.width, previewSize.height)) {
            return finish("failed", "Could not apply preview buffer size", errorType = "PreviewSurfaceUnavailable")
        }

        val open = openCamera(cameraId)
        val device = open.device
        if (device == null) {
            return finish(
                if (open.timedOut) "timeout" else "failed",
                "openCamera failed: ${open.errorType}",
                errorType = open.errorType,
                errorMessage = open.errorMessage,
                timedOut = open.timedOut,
            )
        }
        var reader: ImageReader? = null
        var session: CameraCaptureSession? = null
        var outcomeImage: Image? = null
        try {
            reader = try {
                ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
            } catch (t: Throwable) {
                return finish("failed", "ImageReader creation failed", errorType = t.javaClass.simpleName, errorMessage = t.message)
            }
            val sessionHandle = createSession(device, listOf(target.surface, reader.surface))
            session = sessionHandle.session
            if (session == null) {
                return finish(
                    if (sessionHandle.timedOut) "timeout" else "failed",
                    "createCaptureSession failed: ${sessionHandle.errorType}",
                    errorType = sessionHandle.errorType,
                    errorMessage = sessionHandle.errorMessage,
                    timedOut = sessionHandle.timedOut,
                )
            }
            val keys = availableKeys(chars)
            val flashOffSupported = keys == null || keys.contains("FLASH_MODE")
            val previewBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            previewBuilder.addTarget(target.surface)
            previewBuilder.setIfAvailable(keys, "CONTROL_MODE", CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            previewBuilder.setIfAvailable(keys, "CONTROL_AE_MODE", CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            previewBuilder.setIfAvailable(keys, "SENSOR_SENSITIVITY", CaptureRequest.SENSOR_SENSITIVITY, settings.iso)
            previewBuilder.setIfAvailable(keys, "SENSOR_EXPOSURE_TIME", CaptureRequest.SENSOR_EXPOSURE_TIME, settings.exposureTimeNs)
            if (flashOffSupported) {
                previewBuilder.setIfAvailable(keys, "FLASH_MODE", CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
            val previewLatch = CountDownLatch(1)
            val previewCallback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    previewLatch.countDown()
                }
            }
            try {
                session.setRepeatingRequest(previewBuilder.build(), previewCallback, callbackHandler)
            } catch (t: Throwable) {
                return finish("failed", "Manual preview request was rejected", errorType = t.javaClass.simpleName, errorMessage = t.message)
            }
            previewLatch.await(2500L, TimeUnit.MILLISECONDS)

            val stillBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            stillBuilder.addTarget(reader.surface)
            stillBuilder.setIfAvailable(keys, "CONTROL_MODE", CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            stillBuilder.setIfAvailable(keys, "CONTROL_AE_MODE", CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            stillBuilder.setIfAvailable(keys, "SENSOR_SENSITIVITY", CaptureRequest.SENSOR_SENSITIVITY, settings.iso)
            stillBuilder.setIfAvailable(keys, "SENSOR_EXPOSURE_TIME", CaptureRequest.SENSOR_EXPOSURE_TIME, settings.exposureTimeNs)
            if (flashOffSupported) {
                stillBuilder.setIfAvailable(keys, "FLASH_MODE", CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
            requestValues["precondition"] = "CONTROL_AE_MODE set to OFF before capture"
            requestValues["CONTROL_MODE"] = "AUTO"
            requestValues["CONTROL_AE_MODE"] = "OFF"
            requestValues["SENSOR_SENSITIVITY"] = settings.iso
            requestValues["SENSOR_EXPOSURE_TIME"] = settings.exposureTimeNs
            requestValues["FLASH_MODE"] = if (flashOffSupported) "OFF" else "not_set"
            requestValues["still.outputFormat"] = "JPEG"
            requestValues["still.outputSize"] = "${jpegSize.width}x${jpegSize.height}"

            val outcome = captureStill(session, stillBuilder.build(), reader)
            outcomeImage = outcome.image
            val captureResult = captureResultMap(outcome.result)
            if (outcome.result == null || outcome.image == null) {
                return finish(
                    if (outcome.timedOut) "timeout" else "failed",
                    "Manual capture failed: ${outcome.errorType}",
                    captureResult = captureResult,
                    errorType = outcome.errorType,
                    errorMessage = outcome.errorMessage,
                    timedOut = outcome.timedOut,
                )
            }
            val actualIso = outcome.result.get(CaptureResult.SENSOR_SENSITIVITY)
            val actualExposure = outcome.result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val actualAeMode = outcome.result.get(CaptureResult.CONTROL_AE_MODE)?.let { CapabilityMapper.aeMode(it) }
            val isoMatched = actualIso == settings.iso
            val exposureMatched = actualExposure == settings.exposureTimeNs
            notes += "actualIso=$actualIso (requested ${settings.iso}, matched=$isoMatched); " +
                "actualExposureTimeNs=$actualExposure (requested ${settings.exposureTimeNs}, matched=$exposureMatched); " +
                "actualAeMode=$actualAeMode"

            val output = saveJpegImage(outcome.image, outputDir, "manual_exposure_${safeName(cameraId)}")

            var aeRestoreAcknowledged = false
            try {
                val restoreBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                restoreBuilder.addTarget(target.surface)
                restoreBuilder.setIfAvailable(keys, "CONTROL_MODE", CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                restoreBuilder.setIfAvailable(keys, "CONTROL_AE_MODE", CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                if (flashOffSupported) {
                    restoreBuilder.setIfAvailable(keys, "FLASH_MODE", CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                val restoreLatch = CountDownLatch(1)
                val restoreAck = AtomicBoolean(false)
                val restoreCallback = object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                        val mode = result.get(CaptureResult.CONTROL_AE_MODE)
                        if (mode != null && mode == CaptureRequest.CONTROL_AE_MODE_ON) {
                            restoreAck.set(true)
                        }
                        restoreLatch.countDown()
                    }
                }
                session.setRepeatingRequest(restoreBuilder.build(), restoreCallback, callbackHandler)
                aeRestoreAcknowledged = restoreLatch.await(1500L, TimeUnit.MILLISECONDS) && restoreAck.get()
            } catch (_: Throwable) {
                aeRestoreAcknowledged = false
            }
            notes += "aeRestoreAttempted=true; aeRestoreAcknowledgedWithAeModeOn=$aeRestoreAcknowledged"

            if (output == null) {
                return finish("failed", "Manual exposure capture occurred but JPEG could not be saved", captureResult = captureResult, errorType = "OutputWriteFailed")
            }
            val verified = actualIso != null && actualExposure != null && isoMatched && exposureMatched
            return if (verified) {
                finish(
                    "success",
                    "Manual ISO/exposure request applied and verified through CaptureResult",
                    captureResult = captureResult,
                    output = output,
                )
            } else {
                finish(
                    "failed",
                    "CaptureResult values do not match requested manual ISO/exposure",
                    captureResult = captureResult,
                    output = output,
                    errorType = "ManualExposureMismatch",
                    errorMessage = "requestedIso=${settings.iso}, actualIso=$actualIso, requestedExposureNs=${settings.exposureTimeNs}, actualExposureNs=$actualExposure",
                )
            }
        } catch (t: Throwable) {
            return finish("failed", "Unexpected failure during manual exposure test", errorType = t.javaClass.simpleName, errorMessage = t.message)
        } finally {
            try {
                outcomeImage?.close()
            } catch (_: Throwable) {
            }
            try {
                session?.stopRepeating()
            } catch (_: Throwable) {
            }
            try {
                session?.close()
            } catch (_: Throwable) {
            }
            try {
                reader?.close()
            } catch (_: Throwable) {
            }
            closeHandle(open)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 4. RAW / DNG test
    // ---------------------------------------------------------------------------------------------
    fun runRawTest(cameraId: String, outputDir: File): RuntimeTestResult {
        val startedAt = utcNow()
        val startNs = System.nanoTime()
        val notes = mutableListOf<String>()
        val requestValues = linkedMapOf<String, Any?>()

        fun finish(
            status: String,
            message: String?,
            captureResult: Map<String, Any?>? = null,
            output: RuntimeOutput? = null,
            errorType: String? = null,
            errorMessage: String? = null,
            timedOut: Boolean = false,
        ): RuntimeTestResult = RuntimeTestResult(
            cameraId = cameraId,
            test = "raw_dng",
            status = status,
            startedAtUtc = startedAt,
            durationMs = elapsedMs(startNs),
            message = message,
            requestValues = requestValues.ifEmpty { null },
            captureResult = captureResult,
            output = output,
            errorType = errorType,
            errorMessage = errorMessage,
            timedOut = timedOut,
            notes = notes.toList(),
        )

        val chars = try {
            manager.getCameraCharacteristics(cameraId)
        } catch (t: Throwable) {
            return finish("failed", "getCameraCharacteristics failed", errorType = t.javaClass.simpleName, errorMessage = t.message)
        }
        val caps = CapabilityMapper.capabilities(getCharacteristic(chars, CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES))
        val rawCap = CapabilityMapper.supportsRawCapability(caps)
        val rawSizeList = rawSizes(chars).orEmpty()
        notes += "RAW capability=$rawCap; RAW_SENSOR sizes=${formatSizes(rawSizeList)}"
        if (!rawCap || rawSizeList.isEmpty()) {
            return finish("unsupported", "RAW capability or RAW_SENSOR output format not reported", errorType = "RawUnsupported")
        }
        val selected = CapabilityMapper.selectRawTestSize(rawSizeList)
        if (selected == null) {
            val smallest = CapabilityMapper.smallestSize(rawSizeList)
            return finish(
                "not_executed",
                "Smallest RAW_SENSOR size ${smallest?.width}x${smallest?.height} exceeds the conservative 32MP probe limit; skipped to avoid OOM",
                errorType = "RawSizeTooLargeForSafeProbe",
                errorMessage = "rawSizes=${formatSizes(rawSizeList)}",
            )
        }
        notes += "rawTestSize=${selected.width}x${selected.height}"

        val open = openCamera(cameraId)
        val device = open.device
        if (device == null) {
            return finish(
                if (open.timedOut) "timeout" else "failed",
                "openCamera failed: ${open.errorType}",
                errorType = open.errorType,
                errorMessage = open.errorMessage,
                timedOut = open.timedOut,
            )
        }
        var reader: ImageReader? = null
        var session: CameraCaptureSession? = null
        var outcomeImage: Image? = null
        try {
            reader = try {
                ImageReader.newInstance(selected.width, selected.height, ImageFormat.RAW_SENSOR, 1)
            } catch (t: Throwable) {
                return finish("failed", "RAW ImageReader creation failed", errorType = t.javaClass.simpleName, errorMessage = t.message)
            }
            val sessionHandle = createSession(device, listOf(reader.surface))
            session = sessionHandle.session
            if (session == null) {
                return finish(
                    if (sessionHandle.timedOut) "timeout" else "failed",
                    "createCaptureSession (RAW) failed: ${sessionHandle.errorType}",
                    errorType = sessionHandle.errorType,
                    errorMessage = sessionHandle.errorMessage,
                    timedOut = sessionHandle.timedOut,
                )
            }
            val keys = availableKeys(chars)
            val stillBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            stillBuilder.addTarget(reader.surface)
            stillBuilder.setIfAvailable(keys, "CONTROL_MODE", CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            stillBuilder.setIfAvailable(keys, "FLASH_MODE", CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            requestValues["CONTROL_MODE"] = "AUTO"
            requestValues["FLASH_MODE"] = if (keys == null || keys.contains("FLASH_MODE")) "OFF" else "not_set"
            requestValues["outputFormat"] = "RAW_SENSOR"
            requestValues["outputSize"] = "${selected.width}x${selected.height}"

            val outcome = captureStill(session, stillBuilder.build(), reader)
            outcomeImage = outcome.image
            val captureResult = captureResultMap(outcome.result)
            if (outcome.result == null || outcome.image == null) {
                return finish(
                    if (outcome.timedOut) "timeout" else "failed",
                    "RAW capture failed: ${outcome.errorType}",
                    captureResult = captureResult,
                    errorType = outcome.errorType,
                    errorMessage = outcome.errorMessage,
                    timedOut = outcome.timedOut,
                )
            }
            outputDir.mkdirs()
            val file = File(outputDir, "raw_dng_${safeName(cameraId)}_${System.currentTimeMillis()}.dng")
            try {
                FileOutputStream(file).use { out ->
                    DngCreator(chars, outcome.result).use { creator -> creator.writeImage(out, outcome.image) }
                }
            } catch (t: Throwable) {
                return finish(
                    "failed",
                    "DNG write failed",
                    captureResult = captureResult,
                    errorType = t.javaClass.simpleName,
                    errorMessage = t.message,
                )
            }
            val bytes = readFileBytes(file)
            if (bytes == null || bytes.isEmpty()) {
                return finish(
                    "failed",
                    "DNG file is empty",
                    captureResult = captureResult,
                    output = RuntimeOutput("DNG", outcome.image.width, outcome.image.height, file.length(), file.name, null, true),
                    errorType = "DngEmpty",
                )
            }
            val output = RuntimeOutput(
                format = "DNG (RAW_SENSOR)",
                width = outcome.image.width,
                height = outcome.image.height,
                byteCount = bytes.size.toLong(),
                savedFileName = file.name,
                sha256 = sha256Hex(bytes),
                savedInAppPrivateDir = true,
            )
            notes += "single DngCreator.writeImage capture; saved in app private directory; photo content not embedded in report"
            return finish("success", "Single DNG capture written successfully", captureResult = captureResult, output = output)
        } catch (t: Throwable) {
            return finish("failed", "Unexpected failure during RAW/DNG test", errorType = t.javaClass.simpleName, errorMessage = t.message)
        } finally {
            try {
                outcomeImage?.close()
            } catch (_: Throwable) {
            }
            try {
                session?.close()
            } catch (_: Throwable) {
            }
            try {
                reader?.close()
            } catch (_: Throwable) {
            }
            closeHandle(open)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Camera helpers
    // ---------------------------------------------------------------------------------------------
    private fun openCamera(cameraId: String, timeoutMs: Long = 4000L): OpenHandle {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return OpenHandle(null, null, "PermissionDenied", "CAMERA permission not granted", false)
        }
        val openedLatch = CountDownLatch(1)
        val deviceRef = AtomicReference<CameraDevice?>()
        val errorType = AtomicReference<String?>()
        val errorMessage = AtomicReference<String?>()
        val closedLatch = CountDownLatch(1)
        val callback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                deviceRef.set(camera)
                openedLatch.countDown()
            }

            override fun onDisconnected(camera: CameraDevice) {
                try {
                    camera.close()
                } catch (_: Throwable) {
                }
                errorType.compareAndSet(null, "CameraDisconnected")
                openedLatch.countDown()
            }

            override fun onError(camera: CameraDevice, error: Int) {
                try {
                    camera.close()
                } catch (_: Throwable) {
                }
                errorType.compareAndSet(null, "CameraDeviceError")
                errorMessage.compareAndSet(null, CapabilityMapper.cameraErrorName(error))
                openedLatch.countDown()
            }

            override fun onClosed(camera: CameraDevice) {
                closedLatch.countDown()
            }
        }
        return try {
            manager.openCamera(cameraId, callbackExecutor, callback)
            val completed = openedLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
            if (!completed) {
                try {
                    deviceRef.get()?.close()
                } catch (_: Throwable) {
                }
                OpenHandle(null, null, "Timeout", "openCamera timed out after ${timeoutMs}ms", true)
            } else if (deviceRef.get() != null) {
                OpenHandle(deviceRef.get(), closedLatch, null, null, false)
            } else {
                OpenHandle(null, null, errorType.get() ?: "OpenFailed", errorMessage.get(), false)
            }
        } catch (t: Throwable) {
            OpenHandle(null, null, t.javaClass.simpleName, t.message, false)
        }
    }

    private fun closeHandle(handle: OpenHandle) {
        try {
            handle.device?.close()
        } catch (_: Throwable) {
        }
        try {
            handle.closedLatch?.await(800L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun createSession(device: CameraDevice, surfaces: List<Surface>, timeoutMs: Long = 4000L): SessionHandle {
        val latch = CountDownLatch(1)
        val sessionRef = AtomicReference<CameraCaptureSession?>()
        val errorType = AtomicReference<String?>()
        val errorMessage = AtomicReference<String?>()
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                sessionRef.set(session)
                latch.countDown()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                errorType.compareAndSet(null, "SessionConfigureFailed")
                errorMessage.compareAndSet(null, "onConfigureFailed")
                latch.countDown()
            }
        }
        return try {
            val outputs = surfaces.map { OutputConfiguration(it) }
            val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, callbackExecutor, callback)
            device.createCaptureSession(config)
            val completed = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            if (!completed) {
                SessionHandle(null, "Timeout", "createCaptureSession timed out after ${timeoutMs}ms", true)
            } else if (sessionRef.get() != null) {
                SessionHandle(sessionRef.get(), null, null, false)
            } else {
                SessionHandle(null, errorType.get() ?: "SessionConfigureFailed", errorMessage.get(), false)
            }
        } catch (t: Throwable) {
            SessionHandle(null, t.javaClass.simpleName, t.message, false)
        }
    }

    private fun captureStill(
        session: CameraCaptureSession,
        request: CaptureRequest,
        reader: ImageReader,
        timeoutMs: Long = 6000L,
    ): CaptureOutcome {
        val resultLatch = CountDownLatch(1)
        val imageLatch = CountDownLatch(1)
        val resultRef = AtomicReference<TotalCaptureResult?>()
        val imageRef = AtomicReference<Image?>()
        val errorType = AtomicReference<String?>()
        val errorMessage = AtomicReference<String?>()

        reader.setOnImageAvailableListener({ r ->
            try {
                val image = r.acquireNextImage()
                if (image != null) {
                    if (!imageRef.compareAndSet(null, image)) {
                        image.close()
                    } else {
                        imageLatch.countDown()
                    }
                }
            } catch (_: Throwable) {
            }
        }, callbackHandler)

        val callback = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                resultRef.set(result)
                resultLatch.countDown()
            }

            override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                errorType.compareAndSet(null, "CaptureFailed")
                errorMessage.compareAndSet(null, "reason=${failure.reason}, sequenceId=${failure.sequenceId}, frameNumber=${failure.frameNumber}")
                resultLatch.countDown()
            }
        }

        return try {
            session.capture(request, callback, callbackHandler)
            val completed = resultLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
            if (!completed) {
                closeIfPresent(imageRef.getAndSet(null))
                CaptureOutcome(null, null, "Timeout", "capture timed out after ${timeoutMs}ms", true)
            } else if (resultRef.get() == null) {
                closeIfPresent(imageRef.getAndSet(null))
                CaptureOutcome(null, null, errorType.get() ?: "CaptureFailed", errorMessage.get(), false)
            } else {
                val imageOk = imageLatch.await(2500L, TimeUnit.MILLISECONDS)
                if (!imageOk) {
                    closeIfPresent(imageRef.getAndSet(null))
                    CaptureOutcome(resultRef.get(), null, "ImageUnavailable", "no image acquired after capture result", false)
                } else {
                    CaptureOutcome(resultRef.get(), imageRef.getAndSet(null), null, null, false)
                }
            }
        } catch (t: Throwable) {
            closeIfPresent(imageRef.getAndSet(null))
            CaptureOutcome(null, null, t.javaClass.simpleName, t.message, false)
        } finally {
            try {
                reader.setOnImageAvailableListener(null, null)
            } catch (_: Throwable) {
            }
        }
    }

    private fun applyPreviewSize(target: PreviewTarget, width: Int, height: Int): Boolean {
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        mainHandler.post {
            try {
                target.surfaceTexture.setDefaultBufferSize(width, height)
                ok.set(true)
            } catch (_: Throwable) {
            } finally {
                latch.countDown()
            }
        }
        return try {
            latch.await(800L, TimeUnit.MILLISECONDS) && ok.get()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun <T> getCharacteristic(chars: CameraCharacteristics, key: CameraCharacteristics.Key<T>): T? = try {
        chars.get(key)
    } catch (_: Throwable) {
        null
    }

    private fun availableKeys(chars: CameraCharacteristics): Set<String>? = try {
        chars.availableCaptureRequestKeys.map { it.name }.toSet()
    } catch (_: Throwable) {
        null
    }

    private fun previewSizes(chars: CameraCharacteristics): List<SizePayload>? = try {
        chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(SurfaceTexture::class.java)
            ?.map { SizePayload(it.width, it.height) }
    } catch (_: Throwable) {
        null
    }

    private fun jpegSizes(chars: CameraCharacteristics): List<SizePayload>? = try {
        chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.JPEG)
            ?.map { SizePayload(it.width, it.height) }
    } catch (_: Throwable) {
        null
    }

    private fun rawSizes(chars: CameraCharacteristics): List<SizePayload>? = try {
        chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.RAW_SENSOR)
            ?.map { SizePayload(it.width, it.height) }
    } catch (_: Throwable) {
        null
    }

    private fun formatSizes(sizes: List<SizePayload>?): String {
        if (sizes == null || sizes.isEmpty()) return "none"
        return sizes.joinToString(", ") { "${it.width}x${it.height}" }
    }

    private fun choosePreviewAfMode(afModes: List<String>?): String? = when {
        afModes == null -> null
        afModes.contains("CONTINUOUS_PICTURE") -> "CONTINUOUS_PICTURE"
        afModes.contains("CONTINUOUS_VIDEO") -> "CONTINUOUS_VIDEO"
        afModes.contains("AUTO") -> "AUTO"
        else -> null
    }

    private fun chooseAfModeForTrigger(afModes: List<String>?): String? = when {
        afModes == null -> null
        afModes.contains("AUTO") -> "AUTO"
        afModes.contains("MACRO") -> "MACRO"
        afModes.contains("CONTINUOUS_PICTURE") -> "CONTINUOUS_PICTURE"
        afModes.contains("CONTINUOUS_VIDEO") -> "CONTINUOUS_VIDEO"
        else -> null
    }

    private fun applyAfMode(builder: CaptureRequest.Builder, keys: Set<String>?, afMode: String?) {
        when (afMode) {
            "CONTINUOUS_PICTURE" -> builder.setIfAvailable(keys, "CONTROL_AF_MODE", CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            "CONTINUOUS_VIDEO" -> builder.setIfAvailable(keys, "CONTROL_AF_MODE", CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            "AUTO" -> builder.setIfAvailable(keys, "CONTROL_AF_MODE", CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            "MACRO" -> builder.setIfAvailable(keys, "CONTROL_AF_MODE", CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_MACRO)
        }
    }

    private fun <T> CaptureRequest.Builder.setIfAvailable(
        keys: Set<String>?,
        name: String,
        key: CaptureRequest.Key<T>,
        value: T,
    ) {
        if (keys == null || keys.contains(name)) {
            try {
                set(key, value)
            } catch (_: Throwable) {
            }
        }
    }

    private fun captureResultMap(result: CaptureResult?): Map<String, Any?>? {
        if (result == null) return null
        return linkedMapOf(
            "source" to "CaptureResult via CameraCaptureSession.CaptureCallback.onCaptureCompleted",
            "SENSOR_EXPOSURE_TIME" to result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
            "SENSOR_SENSITIVITY" to result.get(CaptureResult.SENSOR_SENSITIVITY),
            "CONTROL_MODE" to result.get(CaptureResult.CONTROL_MODE)?.let { CapabilityMapper.controlMode(it) },
            "CONTROL_AE_MODE" to result.get(CaptureResult.CONTROL_AE_MODE)?.let { CapabilityMapper.aeMode(it) },
            "CONTROL_AE_STATE" to result.get(CaptureResult.CONTROL_AE_STATE)?.let { CapabilityMapper.aeState(it) },
            "CONTROL_AF_STATE" to result.get(CaptureResult.CONTROL_AF_STATE)?.let { CapabilityMapper.afState(it) },
            "LENS_STATE" to result.get(CaptureResult.LENS_STATE)?.let { CapabilityMapper.lensState(it) },
        )
    }

    private fun saveJpegImage(image: Image, outputDir: File, prefix: String): RuntimeOutput? = try {
        val buffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        outputDir.mkdirs()
        val file = File(outputDir, "${safeName(prefix)}_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { it.write(bytes) }
        RuntimeOutput(
            format = "JPEG",
            width = image.width,
            height = image.height,
            byteCount = bytes.size.toLong(),
            savedFileName = file.name,
            sha256 = sha256Hex(bytes),
            savedInAppPrivateDir = true,
        )
    } catch (_: Throwable) {
        null
    }

    private fun readFileBytes(file: File): ByteArray? = try {
        if (!file.exists()) null else file.readBytes()
    } catch (_: Throwable) {
        null
    }

    private fun closeIfPresent(image: Image?) {
        try {
            image?.close()
        } catch (_: Throwable) {
        }
    }

    private fun safeName(value: String): String = value.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun sha256Hex(bytes: ByteArray): String = try {
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    } catch (_: Throwable) {
        ""
    }

    private fun utcNow(): String = Instant.now().toString()

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L
}
