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
import android.view.Surface
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.time.Instant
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
 * releases session/device/ImageReader in finally blocks.
 *
 * Key availability is always compared using the canonical Camera2 metadata key names returned by
 * Key.getName() (for example "android.sensor.sensitivity"), never Java constant field names such
 * as "SENSOR_SENSITIVITY". Unknown availability is treated as unavailable.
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

    private data class KeySetOutcome(
        val applied: Boolean,
        val reason: String,
    )

    /**
     * Tracks request key applications. values only receives keys that were truly set on a builder;
     * status records applied / not_set / set_failed outcomes, and request rejection is recorded as
     * operation:* entries.
     */
    private inner class RequestTracker(private val notes: MutableList<String>) {
        val values = linkedMapOf<String, Any?>()
        val status = linkedMapOf<String, String>()

        fun <T> apply(
            builder: CaptureRequest.Builder,
            keys: Set<String>?,
            key: CaptureRequest.Key<T>,
            value: T,
            displayValue: Any? = null,
        ): Boolean {
            val name = key.name
            val outcome = trySetKey(builder, keys, key, value)
            if (outcome.applied) {
                values[name] = displayValue ?: value
                status[name] = "applied"
                return true
            }
            if (outcome.reason.startsWith("set_failed")) {
                status[name] = outcome.reason
                notes += "requestSetFailed: $name (${outcome.reason})"
            } else {
                status[name] = "not_set (${outcome.reason})"
                notes += "requestNotSet: $name (${outcome.reason})"
            }
            return false
        }

        fun notSet(name: String, reason: String) {
            status[name] = "not_set ($reason)"
            notes += "requestNotSet: $name ($reason)"
        }

        fun markRejected(operation: String, error: Throwable) {
            markRejectedMessage(operation, "${error.javaClass.simpleName}: ${error.message}")
        }

        fun markRejectedMessage(operation: String, detail: String) {
            status["operation:$operation"] = "request_rejected ($detail)"
            notes += "requestRejected: $operation ($detail)"
        }
    }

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
        val tracker = RequestTracker(notes)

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
            requestValues = tracker.values.ifEmpty { null },
            requestStatus = tracker.status.ifEmpty { null },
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
        val previewReported = previewSizes(chars).orEmpty()
        val jpegReported = jpegSizes(chars).orEmpty()
        if (previewReported.isEmpty() || jpegReported.isEmpty()) {
            notes += "reportedPreviewSizes=${formatSizes(previewReported)}; reportedJpegSizes=${formatSizes(jpegReported)}"
            return finish("unsupported", "No preview or JPEG output sizes reported by device", errorType = "NoOutputSize")
        }
        val previewSize = CapabilityMapper.selectPreviewTestSize(previewReported)
        val jpegSize = CapabilityMapper.selectJpegTestSize(jpegReported)
        if (previewSize == null || jpegSize == null) {
            val reasons = mutableListOf<String>()
            if (previewSize == null) reasons += "all reported preview sizes exceed the 2.5MP cap (${formatSizes(previewReported)})"
            if (jpegSize == null) reasons += "all reported JPEG sizes exceed the 12MP cap (${formatSizes(jpegReported)})"
            notes += "reportedPreviewSizes=${formatSizes(previewReported)}; reportedJpegSizes=${formatSizes(jpegReported)}"
            return finish("not_executed", "Test not executed: ${reasons.joinToString("; ")}", errorType = "SizeCapExceeded")
        }
        if (!applyPreviewSize(target, previewSize.width, previewSize.height)) {
            return finish("failed", "Could not apply preview buffer size", errorType = "PreviewSurfaceUnavailable")
        }
        notes += "previewSize=${previewSize.width}x${previewSize.height}; jpegTestSize=${jpegSize.width}x${jpegSize.height} (selected from device-reported sizes within safety caps)"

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
            tracker.apply(previewBuilder, keys, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO, "AUTO")
            if (previewAf != null) applyAfMode(tracker, previewBuilder, keys, previewAf)
            tracker.apply(previewBuilder, keys, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF, "OFF")
            val previewRequest = previewBuilder.build()

            val previewLatch = CountDownLatch(1)
            val previewCallback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    previewLatch.countDown()
                }
            }
            try {
                session.setRepeatingRequest(previewRequest, previewCallback, callbackHandler)
            } catch (t: Throwable) {
                tracker.markRejected("setRepeatingRequest(preview)", t)
                return finish("failed", "Preview repeating request was rejected", errorType = "RequestRejected", errorMessage = "${t.javaClass.simpleName}: ${t.message}")
            }
            val previewResultReceived = previewLatch.await(2500L, TimeUnit.MILLISECONDS)
            notes += "previewRepeatingStarted=true; previewCaptureResultReceived=$previewResultReceived"
            if (!previewResultReceived) {
                return finish("timeout", "Preview produced no CaptureResult within 2500ms", errorType = "PreviewTimeout", timedOut = true)
            }

            val stillBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            stillBuilder.addTarget(reader.surface)
            if (previewAf != null) applyAfMode(tracker, stillBuilder, keys, previewAf)
            tracker.apply(stillBuilder, keys, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF, "OFF")
            val stillRequest = stillBuilder.build()

            val outcome = captureStill(session, stillRequest, reader)
            outcomeImage = outcome.image
            val captureResult = captureResultMap(outcome.result)
            if (outcome.result == null || outcome.image == null) {
                if (outcome.errorType == "RequestRejected") tracker.markRejectedMessage("capture(still)", outcome.errorMessage ?: "rejected")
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
            safeCloseSession(session)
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
        val tracker = RequestTracker(notes)
        val afFailureInfo = AtomicReference<CaptureFailureInfo?>()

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
            requestValues = tracker.values.ifEmpty { null },
            requestStatus = tracker.status.ifEmpty { null },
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
            notes += "deviceAfModes=${afModes ?: "not_reported"}"
            return finish("unsupported", "No trigger-capable AF mode reported", errorType = "AfUnsupported")
        }
        val chosenAf = chooseAfModeForTrigger(afModes)
            ?: return finish("unsupported", "No AF mode available for trigger", errorType = "AfUnsupported")

        val keys = availableKeys(chars)
        val afModeKeyName = CaptureRequest.CONTROL_AF_MODE.name
        val afTriggerKeyName = CaptureRequest.CONTROL_AF_TRIGGER.name
        val missingRequiredKeys = mutableListOf<String>()
        if (!CapabilityMapper.isRequestKeyAvailable(keys, afModeKeyName)) {
            tracker.notSet(afModeKeyName, if (keys == null) "available_keys_unavailable" else "not_in_available_keys")
            missingRequiredKeys += afModeKeyName
        }
        if (!CapabilityMapper.isRequestKeyAvailable(keys, afTriggerKeyName)) {
            tracker.notSet(afTriggerKeyName, if (keys == null) "available_keys_unavailable" else "not_in_available_keys")
            missingRequiredKeys += afTriggerKeyName
        }
        notes += "deviceAfModes=$afModes; selectedAfMode=$chosenAf; continuousOnlyDevice=${CapabilityMapper.isContinuousOnlyAf(afModes)}"
        if (missingRequiredKeys.isNotEmpty()) {
            return finish(
                "unsupported",
                "AF test not executed: required canonical request keys unavailable: ${missingRequiredKeys.joinToString(", ")}",
                errorType = "AfRequestKeysUnavailable",
                errorMessage = "missingOrUnknownKeys=${missingRequiredKeys.joinToString(", ")}",
            )
        }

        val previewReported = previewSizes(chars).orEmpty()
        if (previewReported.isEmpty()) {
            notes += "reportedPreviewSizes=none"
            return finish("unsupported", "No preview output sizes reported by device", errorType = "NoOutputSize")
        }
        val previewSize = CapabilityMapper.selectPreviewTestSize(previewReported)
        if (previewSize == null) {
            notes += "reportedPreviewSizes=${formatSizes(previewReported)}"
            return finish(
                "not_executed",
                "AF test not executed: all reported preview sizes exceed the 2.5MP cap (${formatSizes(previewReported)})",
                errorType = "SizeCapExceeded",
            )
        }
        if (!applyPreviewSize(target, previewSize.width, previewSize.height)) {
            return finish("failed", "Could not apply preview buffer size", errorType = "PreviewSurfaceUnavailable")
        }
        notes += "previewSize=${previewSize.width}x${previewSize.height}"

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

            val afTracker = AfFrameBoundaryTracker()
            val terminalResult = AtomicReference<TotalCaptureResult?>()
            val lastResult = AtomicReference<TotalCaptureResult?>()
            val firstResultLatch = CountDownLatch(1)
            val completionLatch = CountDownLatch(1)

            fun recordResult(origin: AfFrameBoundaryTracker.ResultOrigin, result: TotalCaptureResult) {
                lastResult.set(result)
                firstResultLatch.countDown()
                val stateName = result.get(CaptureResult.CONTROL_AF_STATE)?.let { CapabilityMapper.afState(it) }
                val frameNumber = result.frameNumber.takeIf { it >= 0L }
                // Only frames at or after the trigger frame boundary can produce a terminal verdict.
                val accepted = afTracker.onCaptureResult(origin, frameNumber, stateName)
                if (accepted) {
                    terminalResult.set(result)
                    completionLatch.countDown()
                }
            }

            val previewCallback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    recordResult(AfFrameBoundaryTracker.ResultOrigin.PREVIEW, result)
                }
            }
            // Dedicated callback for the single trigger request: its onCaptureStarted() frameNumber is
            // the authoritative AF trigger frame boundary; its CaptureResult belongs to the trigger.
            val triggerCallback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
                    afTracker.onTriggerCaptureStarted(frameNumber.takeIf { it >= 0L })
                }

                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    recordResult(AfFrameBoundaryTracker.ResultOrigin.TRIGGER, result)
                }

                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    // Read the full public CaptureFailure diagnostics before marking the failure.
                    val failureInfo = CaptureFailureMapper.fromRaw(
                        reasonCode = failure.reason,
                        frameNumber = failure.frameNumber,
                        sequenceId = failure.sequenceId,
                        imageCaptured = failure.wasImageCaptured(),
                    )
                    afFailureInfo.set(failureInfo)
                    // Failure is authoritative in the tracker: later preview results cannot override it.
                    afTracker.onTriggerCaptureFailed()
                    completionLatch.countDown()
                }
            }

            // Repeating preview request: AF mode only, NO CONTROL_AF_TRIGGER value (normal IDLE semantics).
            val previewBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            previewBuilder.addTarget(target.surface)
            tracker.apply(previewBuilder, keys, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO, "AUTO")
            if (!applyAfMode(tracker, previewBuilder, keys, chosenAf)) {
                return finish("failed", "CONTROL_AF_MODE could not be applied to preview request", errorType = "AfRequestKeyNotApplied")
            }
            tracker.apply(previewBuilder, keys, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF, "OFF")
            try {
                session.setRepeatingRequest(previewBuilder.build(), previewCallback, callbackHandler)
            } catch (t: Throwable) {
                tracker.markRejected("setRepeatingRequest(preview)", t)
                return finish("failed", "Preview repeating request was rejected", errorType = "RequestRejected", errorMessage = "${t.javaClass.simpleName}: ${t.message}")
            }
            notes += "previewRepeatingRequestContainsAfTrigger=false"
            val previewResultBeforeTrigger = firstResultLatch.await(1500L, TimeUnit.MILLISECONDS)
            notes += "previewCaptureResultBeforeTrigger=$previewResultBeforeTrigger"

            // One-shot trigger: START is sent exactly once as a single capture request, never repeating.
            val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            triggerBuilder.addTarget(target.surface)
            tracker.apply(triggerBuilder, keys, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO, "AUTO")
            if (!applyAfMode(tracker, triggerBuilder, keys, chosenAf)) {
                return finish("failed", "CONTROL_AF_MODE could not be applied to trigger request", errorType = "AfRequestKeyNotApplied")
            }
            val triggerApplied = tracker.apply(
                triggerBuilder, keys,
                CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START, "START",
            )
            tracker.apply(triggerBuilder, keys, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF, "OFF")
            if (!triggerApplied) {
                return finish(
                    "failed", "CONTROL_AF_TRIGGER=START could not be applied; AF test not valid",
                    errorType = "AfTriggerKeyNotApplied",
                )
            }
            val triggerRequest = triggerBuilder.build()
            try {
                // One-shot capture with its own callback. The still-running repeating preview request keeps
                // delivering CaptureResult frames so CONTINUOUS AF and lock transitions are observed over time.
                session.capture(triggerRequest, triggerCallback, callbackHandler)
            } catch (t: Throwable) {
                tracker.markRejected("capture(afTrigger)", t)
                return finish("failed", "AF trigger capture request was rejected", errorType = "RequestRejected", errorMessage = "${t.javaClass.simpleName}: ${t.message}")
            }
            notes += "afTriggerIssuedAsSingleCapture=true; afTriggerUsedInRepeatingRequest=false; triggerIssuedOnce=true; " +
                "terminalStateAcceptedOnlyFromFramesAtOrAfterTriggerBoundary=true"

            val completed = completionLatch.await(4500L, TimeUnit.MILLISECONDS)
            val observedText = afTracker.observedStates().joinToString(" -> ").ifEmpty { "none" }
            val postTriggerText = afTracker.postTriggerStates().joinToString(" -> ").ifEmpty { "none" }
            val boundaryFrame = afTracker.triggerFrameBoundary()
            notes += "observedAfStates=$observedText"
            notes += "postTriggerAfStates=$postTriggerText"
            notes += "afTriggerFrameBoundary=${boundaryFrame ?: "not_observed"}; boundarySource=${afTracker.boundarySource()}; " +
                "triggerStartFrame=${afTracker.triggerStartFrameNumber() ?: "not_observed"}; " +
                "triggerResultFrame=${afTracker.triggerResultFrameNumber() ?: "not_observed"}; " +
                "triggerResultFrameMismatch=${afTracker.triggerResultFrameMismatch()}"
            notes += "terminalAfState=${afTracker.terminalAfState() ?: "none"}; terminalFrame=${afTracker.terminalFrameNumber() ?: "none"}; " +
                "terminalOrigin=${afTracker.terminalOrigin() ?: "none"}; " +
                "triggerCaptureFailed=${afTracker.isTriggerCaptureFailed()}; " +
                "ignoredAfterTriggerFailure=${afTracker.ignoredAfterTriggerFailureCount()}; " +
                "ignoredBeforeBoundary=${afTracker.ignoredBeforeBoundaryCount()}; " +
                "ignoredMissingFrameNumber=${afTracker.ignoredMissingFrameNumberCount()}; " +
                "ignoredBeforeBoundaryEstablished=${afTracker.ignoredBeforeBoundaryEstablishedCount()}"
            val failureInfo = afFailureInfo.get()
            notes += if (failureInfo != null) {
                "captureFailure=${failureInfo.toNoteText()}"
            } else {
                "captureFailure=none"
            }
            val captureResult = captureResultMap(terminalResult.get() ?: lastResult.get())
            return when (afTracker.classify(chosenAf)) {
                AfFrameBoundaryTracker.Outcome.SUCCESS -> finish(
                    "success",
                    "AF trigger completed with FOCUSED_LOCKED on frame ${afTracker.terminalFrameNumber()} " +
                        "(frame >= trigger boundary $boundaryFrame)",
                    captureResult = captureResult,
                )
                AfFrameBoundaryTracker.Outcome.FAILED -> if (afTracker.isTriggerCaptureFailed()) finish(
                    "failed",
                    "AF trigger capture failed (onCaptureFailed, reason=${failureInfo?.reason ?: "not_observed"}); " +
                        "failure is authoritative and later results are ignored",
                    captureResult = null,
                    errorType = "AfCaptureFailed",
                    errorMessage = "triggerCaptureFailed=true; " +
                        (failureInfo?.toErrorMessageText() ?: "captureFailure=not_observed") + "; " +
                        "triggerFrameBoundary=${boundaryFrame ?: "not_observed"}; " +
                        "terminalAfState=${afTracker.terminalAfState() ?: "none"}; observedAfStates=$observedText; " +
                        "postTriggerAfStates=$postTriggerText",
                ) else finish(
                    "failed",
                    "AF trigger completed with NOT_FOCUSED_LOCKED on frame ${afTracker.terminalFrameNumber()} " +
                        "(frame >= trigger boundary $boundaryFrame)",
                    captureResult = captureResult, errorType = "AfNotFocused",
                    errorMessage = "terminalAfState=NOT_FOCUSED_LOCKED; terminalFrame=${afTracker.terminalFrameNumber()}; " +
                        "triggerFrameBoundary=$boundaryFrame; observedAfStates=$observedText; postTriggerAfStates=$postTriggerText",
                )
                AfFrameBoundaryTracker.Outcome.CONTINUOUS_SCANNING -> finish(
                    "continuous_scanning",
                    "No FOCUSED_LOCKED/NOT_FOCUSED_LOCKED observed within 4500ms on frames at/after trigger boundary " +
                        "$boundaryFrame; continuous AF states observed: $postTriggerText (no lock claimed)",
                    captureResult = captureResult,
                    errorType = "AfNoLockObserved",
                    errorMessage = "selectedAfMode=$chosenAf; triggerFrameBoundary=$boundaryFrame; " +
                        "observedAfStates=$observedText; postTriggerAfStates=$postTriggerText; " +
                        "continuousOnlyDevice=${CapabilityMapper.isContinuousOnlyAf(afModes)}",
                    timedOut = true,
                )
                AfFrameBoundaryTracker.Outcome.TIMEOUT -> finish(
                    "timeout",
                    "AF trigger produced no terminal lock state within 4500ms at/after trigger boundary " +
                        "$boundaryFrame; states after boundary: $postTriggerText",
                    captureResult = captureResult,
                    errorType = "AfTimeout",
                    errorMessage = "selectedAfMode=$chosenAf; triggerFrameBoundary=$boundaryFrame; " +
                        "observedAfStates=$observedText; postTriggerAfStates=$postTriggerText",
                    timedOut = true,
                )
                AfFrameBoundaryTracker.Outcome.TRIGGER_NOT_OBSERVED -> finish(
                    "failed",
                    "AF trigger request produced no frame boundary within 4500ms " +
                        "(no trigger onCaptureStarted or trigger CaptureResult); AF result unverified",
                    captureResult = null,
                    errorType = "AfTriggerNotObserved",
                    errorMessage = "triggerStartFrame=not_observed; triggerResultFrame=not_observed; " +
                        "observedAfStates=$observedText",
                    timedOut = true,
                )
            }
        } catch (t: Throwable) {
            return finish("failed", "Unexpected failure during AF test", errorType = t.javaClass.simpleName, errorMessage = t.message)
        } finally {
            try {
                session?.stopRepeating()
            } catch (_: Throwable) {
            }
            safeCloseSession(session)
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
        val tracker = RequestTracker(notes)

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
            requestValues = tracker.values.ifEmpty { null },
            requestStatus = tracker.status.ifEmpty { null },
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
        val requestKeys: List<String>? = try {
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
        notes += "preconditions: MANUAL_SENSOR=$manualSensor; AE_OFF=$aeOff; canonicalRequestKeysAvailable=$requestKeyOk; " +
            "sensitivityRange=${sensitivityRange}; exposureRange=${exposureRange}"
        if (!manualSensor || !aeOff || !requestKeyOk || settings == null) {
            val requiredKeys = listOf(
                CaptureRequest.SENSOR_SENSITIVITY.name,
                CaptureRequest.SENSOR_EXPOSURE_TIME.name,
                CaptureRequest.CONTROL_AE_MODE.name,
            )
            for (keyName in requiredKeys) {
                if (!CapabilityMapper.isRequestKeyAvailable(requestKeys?.toSet(), keyName)) {
                    tracker.notSet(keyName, if (requestKeys == null) "available_keys_unavailable" else "not_in_available_keys")
                }
            }
            return finish(
                "unsupported",
                "Manual exposure/ISO preconditions are not met; test not executed",
                errorType = "ManualExposureUnsupported",
                errorMessage = "MANUAL_SENSOR=$manualSensor, AE_OFF=$aeOff, requestKeys=$requestKeyOk, settings=$settings",
            )
        }
        val previewReported = previewSizes(chars).orEmpty()
        val jpegReported = jpegSizes(chars).orEmpty()
        if (previewReported.isEmpty() || jpegReported.isEmpty()) {
            notes += "reportedPreviewSizes=${formatSizes(previewReported)}; reportedJpegSizes=${formatSizes(jpegReported)}"
            return finish("unsupported", "No preview or JPEG output sizes reported by device", errorType = "NoOutputSize")
        }
        val previewSize = CapabilityMapper.selectPreviewTestSize(previewReported)
        val jpegSize = CapabilityMapper.selectJpegTestSize(jpegReported)
        if (previewSize == null || jpegSize == null) {
            val reasons = mutableListOf<String>()
            if (previewSize == null) reasons += "all reported preview sizes exceed the 2.5MP cap (${formatSizes(previewReported)})"
            if (jpegSize == null) reasons += "all reported JPEG sizes exceed the 12MP cap (${formatSizes(jpegReported)})"
            notes += "reportedPreviewSizes=${formatSizes(previewReported)}; reportedJpegSizes=${formatSizes(jpegReported)}"
            return finish("not_executed", "Test not executed: ${reasons.joinToString("; ")}", errorType = "SizeCapExceeded")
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
            val previewBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            previewBuilder.addTarget(target.surface)
            tracker.apply(previewBuilder, keys, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO, "AUTO")
            val previewAeOffApplied = tracker.apply(
                previewBuilder, keys, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF, "OFF",
            )
            val previewIsoApplied = tracker.apply(
                previewBuilder, keys, CaptureRequest.SENSOR_SENSITIVITY, settings.iso, settings.iso,
            )
            val previewExposureApplied = tracker.apply(
                previewBuilder, keys, CaptureRequest.SENSOR_EXPOSURE_TIME, settings.exposureTimeNs, settings.exposureTimeNs,
            )
            tracker.apply(previewBuilder, keys, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF, "OFF")
            if (!previewAeOffApplied || !previewIsoApplied || !previewExposureApplied) {
                return finish(
                    "failed",
                    "Required manual request keys could not be applied to preview request",
                    errorType = "ManualRequestNotApplied",
                    errorMessage = "aeModeApplied=$previewAeOffApplied, sensitivityApplied=$previewIsoApplied, exposureApplied=$previewExposureApplied",
                )
            }
            notes += "precondition: AE disabled via ${CaptureRequest.CONTROL_AE_MODE.name}=OFF before capture (applied=true)"

            val previewLatch = CountDownLatch(1)
            val previewCallback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    previewLatch.countDown()
                }
            }
            try {
                session.setRepeatingRequest(previewBuilder.build(), previewCallback, callbackHandler)
            } catch (t: Throwable) {
                tracker.markRejected("setRepeatingRequest(preview)", t)
                return finish("failed", "Manual preview request was rejected", errorType = "RequestRejected", errorMessage = "${t.javaClass.simpleName}: ${t.message}")
            }
            val previewResult = previewLatch.await(2500L, TimeUnit.MILLISECONDS)
            notes += "previewCaptureResultBeforeManualCapture=$previewResult"

            val stillBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            stillBuilder.addTarget(reader.surface)
            tracker.apply(stillBuilder, keys, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO, "AUTO")
            val stillAeOffApplied = tracker.apply(
                stillBuilder, keys, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF, "OFF",
            )
            val stillIsoApplied = tracker.apply(
                stillBuilder, keys, CaptureRequest.SENSOR_SENSITIVITY, settings.iso, settings.iso,
            )
            val stillExposureApplied = tracker.apply(
                stillBuilder, keys, CaptureRequest.SENSOR_EXPOSURE_TIME, settings.exposureTimeNs, settings.exposureTimeNs,
            )
            tracker.apply(stillBuilder, keys, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF, "OFF")
            if (!stillAeOffApplied || !stillIsoApplied || !stillExposureApplied) {
                return finish(
                    "failed",
                    "Required manual request keys could not be applied to still capture request",
                    errorType = "ManualRequestNotApplied",
                    errorMessage = "aeModeApplied=$stillAeOffApplied, sensitivityApplied=$stillIsoApplied, exposureApplied=$stillExposureApplied",
                )
            }

            val outcome = captureStill(session, stillBuilder.build(), reader)
            outcomeImage = outcome.image
            val captureResult = captureResultMap(outcome.result)
            if (outcome.result == null || outcome.image == null) {
                if (outcome.errorType == "RequestRejected") tracker.markRejectedMessage("capture(still)", outcome.errorMessage ?: "rejected")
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
            val actualAeModeName = outcome.result.get(CaptureResult.CONTROL_AE_MODE)?.let { CapabilityMapper.aeMode(it) }
            val isoMatched = actualIso == settings.iso
            val exposureMatched = actualExposure == settings.exposureTimeNs
            notes += "actualIso=$actualIso (requested=${settings.iso}, matched=$isoMatched); " +
                "actualExposureTimeNs=$actualExposure (requested=${settings.exposureTimeNs}, matched=$exposureMatched); " +
                "actualAeMode=$actualAeModeName"

            val output = saveJpegImage(outcome.image, outputDir, "manual_exposure_${safeName(cameraId)}")

            // Restore AE after the manual capture, recording both request application and actual result.
            val restoreBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            restoreBuilder.addTarget(target.surface)
            val restoreControlMode = trySetKey(restoreBuilder, keys, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            val restoreAe = trySetKey(restoreBuilder, keys, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            trySetKey(restoreBuilder, keys, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            notes += "aeRestoreRequest: ${CaptureRequest.CONTROL_AE_MODE.name}=ON (status=${restoreAe.reason}); " +
                "${CaptureRequest.CONTROL_MODE.name}=AUTO (status=${restoreControlMode.reason})"
            tracker.status["restoreRequest:${CaptureRequest.CONTROL_AE_MODE.name}"] =
                if (restoreAe.applied) "applied" else if (restoreAe.reason.startsWith("set_failed")) restoreAe.reason else "not_set (${restoreAe.reason})"
            val restoreObservedMode = AtomicReference<String?>()
            var restoreAcknowledged = false
            if (restoreAe.applied) {
                try {
                    val restoreLatch = CountDownLatch(1)
                    val restoreCallback = object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                            restoreObservedMode.set(result.get(CaptureResult.CONTROL_AE_MODE)?.let { CapabilityMapper.aeMode(it) })
                            restoreLatch.countDown()
                        }
                    }
                    session.setRepeatingRequest(restoreBuilder.build(), restoreCallback, callbackHandler)
                    val gotResult = restoreLatch.await(1500L, TimeUnit.MILLISECONDS)
                    restoreAcknowledged = gotResult && restoreObservedMode.get() == "ON"
                } catch (t: Throwable) {
                    notes += "aeRestoreRejected: ${t.javaClass.simpleName}: ${t.message}"
                }
            }
            notes += "aeRestoreResult: actualControlAeMode=${restoreObservedMode.get() ?: "null"}; acknowledged=$restoreAcknowledged"
            tracker.status["restoreResult:${CaptureResult.CONTROL_AE_MODE.name}"] =
                "actualControlAeMode=${restoreObservedMode.get() ?: "null"}; acknowledged=$restoreAcknowledged"

            if (output == null) {
                return finish("failed", "Manual exposure capture occurred but JPEG could not be saved", captureResult = captureResult, errorType = "OutputWriteFailed")
            }
            val verified = actualIso != null && actualExposure != null && actualAeModeName == "OFF" && isoMatched && exposureMatched
            if (verified) {
                return finish(
                    "success",
                    "Manual ISO/exposure request applied; CaptureResult confirms AE_MODE=OFF with matching ISO and exposure time",
                    captureResult = captureResult,
                    output = output,
                )
            }
            val failureType = when {
                actualAeModeName != "OFF" -> "ManualAeModeNotOff"
                actualIso == null || actualExposure == null -> "ManualResultMissing"
                !isoMatched || !exposureMatched -> "ManualExposureMismatch"
                else -> "ManualExposureNotVerified"
            }
            val failureMessage = when {
                actualAeModeName != "OFF" -> "CaptureResult CONTROL_AE_MODE is not OFF"
                actualIso == null || actualExposure == null -> "CaptureResult missing ISO or exposure time"
                else -> "CaptureResult values do not match requested manual ISO/exposure"
            }
            return finish(
                "failed",
                failureMessage,
                captureResult = captureResult,
                output = output,
                errorType = failureType,
                errorMessage = "requestedIso=${settings.iso}, actualIso=$actualIso, requestedExposureNs=${settings.exposureTimeNs}, " +
                    "actualExposureNs=$actualExposure, actualAeMode=$actualAeModeName",
            )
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
            safeCloseSession(session)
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
        val tracker = RequestTracker(notes)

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
            requestValues = tracker.values.ifEmpty { null },
            requestStatus = tracker.status.ifEmpty { null },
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
        val rawReported = rawSizes(chars).orEmpty()
        notes += "RAW capability=$rawCap; RAW_SENSOR sizes=${formatSizes(rawReported)}"
        if (!rawCap || rawReported.isEmpty()) {
            return finish("unsupported", "RAW capability or RAW_SENSOR output format not reported", errorType = "RawUnsupported")
        }
        val selected = CapabilityMapper.selectRawTestSize(rawReported)
        if (selected == null) {
            val smallest = CapabilityMapper.smallestSize(rawReported)
            return finish(
                "not_executed",
                "Smallest RAW_SENSOR size ${smallest?.width}x${smallest?.height} exceeds the conservative 32MP probe limit; skipped to avoid OOM",
                errorType = "RawSizeTooLargeForSafeProbe",
                errorMessage = "rawSizes=${formatSizes(rawReported)}",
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
            tracker.apply(stillBuilder, keys, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO, "AUTO")
            tracker.apply(stillBuilder, keys, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF, "OFF")

            val outcome = captureStill(session, stillBuilder.build(), reader)
            outcomeImage = outcome.image
            val captureResult = captureResultMap(outcome.result)
            if (outcome.result == null || outcome.image == null) {
                if (outcome.errorType == "RequestRejected") tracker.markRejectedMessage("capture(still)", outcome.errorMessage ?: "rejected")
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
            safeCloseSession(session)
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
        val guard = TimeoutRaceGuard<CameraDevice>()
        val openedLatch = CountDownLatch(1)
        val closedLatch = CountDownLatch(1)
        val errorType = AtomicReference<String?>()
        val errorMessage = AtomicReference<String?>()
        val callback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                val closeNow = guard.deliver(camera) { openedLatch.countDown() }
                if (closeNow) safeCloseCamera(camera)
            }

            override fun onDisconnected(camera: CameraDevice) {
                safeCloseCamera(camera)
                errorType.compareAndSet(null, "CameraDisconnected")
                openedLatch.countDown()
            }

            override fun onError(camera: CameraDevice, error: Int) {
                safeCloseCamera(camera)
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
                // Abandon the wait; a late onOpened() either closes the device itself or returns it here to close.
                val lateDevice = guard.abandon()
                if (lateDevice != null) {
                    safeCloseCamera(lateDevice)
                    try {
                        closedLatch.await(600L, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
                OpenHandle(null, null, "Timeout", "openCamera timed out after ${timeoutMs}ms", true)
            } else {
                val device = guard.claim()
                if (device != null) {
                    OpenHandle(device, closedLatch, null, null, false)
                } else {
                    // onError/onDisconnected or a concurrent abandon: mark abandoned so any late onOpened closes.
                    safeCloseCamera(guard.abandon())
                    OpenHandle(null, null, errorType.get() ?: "OpenFailed", errorMessage.get(), false)
                }
            }
        } catch (t: Throwable) {
            safeCloseCamera(guard.abandon())
            OpenHandle(null, null, t.javaClass.simpleName, t.message, false)
        }
    }

    private fun closeHandle(handle: OpenHandle) {
        safeCloseCamera(handle.device)
        try {
            handle.closedLatch?.await(800L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun createSession(device: CameraDevice, surfaces: List<Surface>, timeoutMs: Long = 4000L): SessionHandle {
        val guard = TimeoutRaceGuard<CameraCaptureSession>()
        val latch = CountDownLatch(1)
        val errorType = AtomicReference<String?>()
        val errorMessage = AtomicReference<String?>()
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                val closeNow = guard.deliver(session) { latch.countDown() }
                if (closeNow) safeCloseSession(session)
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                safeCloseSession(session)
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
                // Abandon the wait; a late onConfigured() either closes the session itself or returns it here to close.
                safeCloseSession(guard.abandon())
                SessionHandle(null, "Timeout", "createCaptureSession timed out after ${timeoutMs}ms", true)
            } else {
                val session = guard.claim()
                if (session != null) {
                    SessionHandle(session, null, null, false)
                } else {
                    safeCloseSession(guard.abandon())
                    SessionHandle(null, errorType.get() ?: "SessionConfigureFailed", errorMessage.get(), false)
                }
            }
        } catch (t: Throwable) {
            safeCloseSession(guard.abandon())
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
            try {
                session.capture(request, callback, callbackHandler)
            } catch (t: Throwable) {
                closeIfPresent(imageRef.getAndSet(null))
                return CaptureOutcome(null, null, "RequestRejected", "session.capture rejected: ${t.javaClass.simpleName}: ${t.message}", false)
            }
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

    private fun applyAfMode(
        tracker: RequestTracker,
        builder: CaptureRequest.Builder,
        keys: Set<String>?,
        afMode: String?,
    ): Boolean = when (afMode) {
        "CONTINUOUS_PICTURE" -> tracker.apply(
            builder, keys, CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, "CONTINUOUS_PICTURE",
        )
        "CONTINUOUS_VIDEO" -> tracker.apply(
            builder, keys, CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO, "CONTINUOUS_VIDEO",
        )
        "AUTO" -> tracker.apply(
            builder, keys, CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO, "AUTO",
        )
        "MACRO" -> tracker.apply(
            builder, keys, CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_MACRO, "MACRO",
        )
        else -> false
    }

    /**
     * Sets a key only when the key object's canonical name is present in the device-reported available
     * request keys. Unknown availability (null) is never treated as available.
     */
    private fun <T> trySetKey(
        builder: CaptureRequest.Builder,
        keys: Set<String>?,
        key: CaptureRequest.Key<T>,
        value: T,
    ): KeySetOutcome {
        val name = key.name
        if (keys == null) return KeySetOutcome(false, "available_keys_unavailable")
        if (!keys.contains(name)) return KeySetOutcome(false, "not_in_available_keys")
        return try {
            builder.set(key, value)
            KeySetOutcome(true, "applied")
        } catch (t: Throwable) {
            KeySetOutcome(false, "set_failed (${t.javaClass.simpleName}: ${t.message})")
        }
    }

    /** CaptureResult values keyed by canonical Camera2 key names (Key.getName()). */
    private fun captureResultMap(result: CaptureResult?): Map<String, Any?>? {
        if (result == null) return null
        return linkedMapOf(
            "source" to "CaptureResult via CameraCaptureSession.CaptureCallback.onCaptureCompleted",
            CaptureResult.SENSOR_EXPOSURE_TIME.name to result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
            CaptureResult.SENSOR_SENSITIVITY.name to result.get(CaptureResult.SENSOR_SENSITIVITY),
            CaptureResult.CONTROL_MODE.name to result.get(CaptureResult.CONTROL_MODE)?.let { CapabilityMapper.controlMode(it) },
            CaptureResult.CONTROL_AE_MODE.name to result.get(CaptureResult.CONTROL_AE_MODE)?.let { CapabilityMapper.aeMode(it) },
            CaptureResult.CONTROL_AE_STATE.name to result.get(CaptureResult.CONTROL_AE_STATE)?.let { CapabilityMapper.aeState(it) },
            CaptureResult.CONTROL_AF_MODE.name to result.get(CaptureResult.CONTROL_AF_MODE)?.let { CapabilityMapper.afMode(it) },
            CaptureResult.CONTROL_AF_STATE.name to result.get(CaptureResult.CONTROL_AF_STATE)?.let { CapabilityMapper.afState(it) },
            CaptureResult.LENS_STATE.name to result.get(CaptureResult.LENS_STATE)?.let { CapabilityMapper.lensState(it) },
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

    private fun safeCloseCamera(camera: CameraDevice?) {
        try {
            camera?.close()
        } catch (_: Throwable) {
        }
    }

    private fun safeCloseSession(session: CameraCaptureSession?) {
        try {
            session?.close()
        } catch (_: Throwable) {
        }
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
