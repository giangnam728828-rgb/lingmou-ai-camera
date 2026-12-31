package com.lingmou.aicamera.ai

import android.media.Image
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabel
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions

data class MlKitFrameRaw(
    val labels: List<RawLabel>,
    val facesSource: List<NormalizedRect>,
    val lumaSource: LumaFrame,
    val sourceWidth: Int,
    val sourceHeight: Int,
)

data class MlKitPreparedFrame(
    val input: InputImage,
    val lumaSource: LumaFrame,
    val sourceWidth: Int,
    val sourceHeight: Int,
)

/**
 * Bundled ML Kit adapter: image labeling (generic object/scene labels) and face detection only.
 * No face recognition/identity/emotion classification is used, no remote/Firebase model is used.
 *
 * The image labeling Task and face detection Task are chained asynchronously on the SAME
 * InputImage; the caller-owned media.Image is released by [AiFrameJob] only after the underlying
 * final task actually succeeds, fails, or is canceled. A watchdog may invalidate the result but
 * never closes an Image that ML Kit may still be reading.
 */
class MlKitAiAssistant : AutoCloseable {
    private var labeler: ImageLabeler? = null
    private var faceDetector: FaceDetector? = null
    private val modelClients = AiModelClientCoordinator { closeModelClients() }

    val isAcceptingNewFrames: Boolean
        get() = modelClients.isAcceptingNewUses

    private fun ensureInitialized() {
        if (modelClients.isClosed()) throw AiModelInitException("AI analyzer already closed")
        if (labeler != null && faceDetector != null) return
        try {
            val labelerOptions = ImageLabelerOptions.Builder()
                .setConfidenceThreshold(0.35f)
                .build()
            labeler = ImageLabeling.getClient(labelerOptions)
            val faceOptions = FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .setMinFaceSize(0.12f)
                .build()
            faceDetector = FaceDetection.getClient(faceOptions)
        } catch (t: Throwable) {
            closeModelClients()
            throw AiModelInitException("ML Kit init failed: ${t.javaClass.simpleName}: ${t.message}", t)
        }
    }

    /**
     * Builds InputImage with the correct clockwise rotation and extracts the small luma grid while
     * the Image is still open. Failures here are frame-specific, not model failures.
     */
    fun prepareFrame(image: Image, rotationDegrees: Int): MlKitPreparedFrame {
        val input = try {
            InputImage.fromMediaImage(image, rotationDegrees)
        } catch (t: Throwable) {
            throw AiFrameInputException("InputImage creation failed: ${t.message}", t)
        }
        val swap = PreviewTransformCalculatorBridge.normalize(rotationDegrees) % 180 != 0
        val sourceW = if (swap) image.height else image.width
        val sourceH = if (swap) image.width else image.height
        val plane = image.planes[0]
        val luma = try {
            LumaExtractor.extractOriented(
                buffer = plane.buffer,
                width = image.width,
                height = image.height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
                sensorOrientation = rotationDegrees,
            )
        } catch (t: Throwable) {
            throw AiFrameInputException("Luma extraction failed: ${t.javaClass.simpleName}: ${t.message}", t)
        }
        return MlKitPreparedFrame(input, luma, sourceW, sourceH)
    }

    private fun mapLabels(result: List<ImageLabel>): List<RawLabel> =
        result.map { RawLabel(it.text, it.confidence) }

    private fun mapFaces(result: List<Face>, sourceWidth: Int, sourceHeight: Int): List<NormalizedRect> =
        result.mapNotNull { face ->
            val box = face.boundingBox
            if (box.width() <= 0 || box.height() <= 0) return@mapNotNull null
            if (sourceWidth <= 0 || sourceHeight <= 0) return@mapNotNull null
            val rect = NormalizedRect(
                left = box.left.toFloat() / sourceWidth,
                top = box.top.toFloat() / sourceHeight,
                right = box.right.toFloat() / sourceWidth,
                bottom = box.bottom.toFloat() / sourceHeight,
            ).clamped()
            rect.takeIf { it.isValid && it.width > 0.01f && it.height > 0.01f }
        }

    /**
     * Starts the async label -> face chain. The supplied [job] owns exactly-once release of the
     * media.Image and its FramePermit; the model use lease is released only when the underlying
     * final Task reaches success/failure/cancellation. Callbacks are invoked after release.
     */
    fun analyzeAsync(
        job: AiFrameJob,
        image: Image,
        rotationDegrees: Int,
        chainRunner: AiTaskChainRunner,
        onCompleted: (result: MlKitFrameRaw, expired: Boolean) -> Unit,
        onFailure: (failure: Throwable, expired: Boolean) -> Unit,
        onWatchdogExpired: (() -> Unit)? = null,
    ) {
        if (!modelClients.tryBeginUse()) {
            val error = AiModelInitException("AI model client is closing or closed")
            try {
                job.finish(success = false, error = error, expired = false)
                onFailure(error, false)
            } finally {
                job.onTerminalCallbackComplete()
            }
            return
        }
        val leaseReleased = java.util.concurrent.atomic.AtomicBoolean(false)
        fun releaseModelUse() {
            if (leaseReleased.compareAndSet(false, true)) modelClients.endUse()
        }
        val prepared = try {
            ensureInitialized()
            prepareFrame(image, rotationDegrees)
        } catch (t: Throwable) {
            releaseModelUse()
            val classified = when (t) {
                is AiModelInitException -> t
                is AiFrameInputException -> t
                else -> AiFrameInputException("AI frame preparation failed", t)
            }
            try {
                job.finish(success = false, error = classified, expired = false)
                onFailure(classified, false)
            } finally {
                job.onTerminalCallbackComplete()
            }
            return
        }
        val labelerClient = labeler ?: run {
            releaseModelUse()
            val error = AiModelInitException("labeler unavailable")
            try {
                job.finish(success = false, error = error, expired = false)
                onFailure(error, false)
            } finally {
                job.onTerminalCallbackComplete()
            }
            return
        }
        val faceClient = faceDetector ?: run {
            releaseModelUse()
            val error = AiModelInitException("face detector unavailable")
            try {
                job.finish(success = false, error = error, expired = false)
                onFailure(error, false)
            } finally {
                job.onTerminalCallbackComplete()
            }
            return
        }

        var labels: List<RawLabel> = emptyList()
        var facesSource: List<NormalizedRect> = emptyList()
        val stages: List<() -> Task<out Any?>> = listOf(
            {
                try {
                    labelerClient.process(prepared.input)
                } catch (t: Throwable) {
                    throw AiFrameInferenceException("labeling", "Image labeling start failed", t)
                }
            },
            {
                try {
                    faceClient.process(prepared.input)
                } catch (t: Throwable) {
                    throw AiFrameInferenceException("face-detection", "Face detection start failed", t)
                }
            },
        )
        try {
            chainRunner.run(
                job = job,
                stages = stages,
                onStageResult = { index, result ->
                    if (index == 0 && result is List<*>) {
                        @Suppress("UNCHECKED_CAST")
                        labels = mapLabels(result as List<ImageLabel>)
                    }
                    if (index == 1 && result is List<*>) {
                        @Suppress("UNCHECKED_CAST")
                        facesSource = mapFaces(result as List<Face>, prepared.sourceWidth, prepared.sourceHeight)
                    }
                },
                onCompleted = { expired ->
                    releaseModelUse()
                    onCompleted(
                        MlKitFrameRaw(
                            labels = labels,
                            facesSource = facesSource,
                            lumaSource = prepared.lumaSource,
                            sourceWidth = prepared.sourceWidth,
                            sourceHeight = prepared.sourceHeight,
                        ),
                        expired,
                    )
                },
                onStageFailed = { stage, error, expired ->
                    releaseModelUse()
                    val classified = when (error) {
                        is AiFrameInferenceException -> error
                        is AiTaskCanceledException -> error
                        else -> AiFrameInferenceException(
                            stage = if (stage == 0) "labeling" else "face-detection",
                            message = "${error.javaClass.simpleName}: ${error.message}",
                            cause = error,
                        )
                    }
                    onFailure(classified, expired)
                },
                onWatchdogExpired = onWatchdogExpired,
            )
        } catch (t: Throwable) {
            releaseModelUse()
            val alreadyFinished = job.isFinished()
            try {
                job.finish(success = false, error = t, expired = false)
            } finally {
                job.onTerminalCallbackComplete()
            }
            if (t is Error) throw t
            if (!alreadyFinished && t !is AiFrameInferenceException && t !is AiTaskCanceledException) {
                onFailure(
                    AiFrameInferenceException(
                        stage = "task-chain",
                        message = "${t.javaClass.simpleName}: ${t.message}",
                        cause = t,
                    ),
                    false,
                )
            }
        }
    }

    /** Marks the model clients for close; actual close waits for in-flight chains to terminate. */
    fun requestClose() {
        modelClients.requestClose()
    }

    private fun closeModelClients() {
        try {
            labeler?.close()
        } catch (_: Throwable) {
        }
        try {
            faceDetector?.close()
        } catch (_: Throwable) {
        }
        labeler = null
        faceDetector = null
    }

    override fun close() {
        requestClose()
    }

    companion object {
        const val WATCHDOG_TIMEOUT_MS = 4_000L
    }
}

private object PreviewTransformCalculatorBridge {
    fun normalize(degrees: Int): Int {
        val mod = degrees % 360
        return if (mod < 0) mod + 360 else mod
    }
}
