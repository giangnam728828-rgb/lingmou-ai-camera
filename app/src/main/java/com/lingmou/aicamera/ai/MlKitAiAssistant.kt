package com.lingmou.aicamera.ai

import android.media.Image
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.util.concurrent.TimeUnit

class AiModelUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class MlKitFrameRaw(
    val labels: List<RawLabel>,
    val facesSource: List<NormalizedRect>,
    val lumaSource: LumaFrame,
    val sourceWidth: Int,
    val sourceHeight: Int,
)

/**
 * Bundled ML Kit adapter: image labeling (generic object/scene labels) and face detection only.
 * No face recognition/identity/emotion classification is used, no remote/Firebase model is used.
 * Every Image passed in is owned by the caller, which must close it after [analyze] returns.
 */
class MlKitAiAssistant : AutoCloseable {
    private var labeler: ImageLabeler? = null
    private var faceDetector: FaceDetector? = null
    private var closed = false

    private fun ensureInitialized() {
        if (closed) throw AiModelUnavailableException("AI analyzer already closed")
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
            close()
            throw AiModelUnavailableException("ML Kit init failed: ${t.javaClass.simpleName}: ${t.message}", t)
        }
    }

    /**
     * Runs bundled labeler + face detector on one YUV_420_888 Image. [rotationDegrees] is the
     * clockwise rotation to upright source orientation (SENSOR_ORIENTATION for both facings).
     */
    fun analyze(image: Image, rotationDegrees: Int): MlKitFrameRaw {
        ensureInitialized()
        val input = try {
            InputImage.fromMediaImage(image, rotationDegrees)
        } catch (t: Throwable) {
            throw AiModelUnavailableException("InputImage creation failed: ${t.message}", t)
        }
        val labelerClient = labeler ?: throw AiModelUnavailableException("labeler unavailable")
        val faceClient = faceDetector ?: throw AiModelUnavailableException("face detector unavailable")
        val labels = try {
            val result = Tasks.await(labelerClient.process(input), PROCESS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            result.map { RawLabel(it.text, it.confidence) }
        } catch (t: Throwable) {
            throw AiModelUnavailableException("Image labeling failed: ${t.javaClass.simpleName}: ${t.message}", t)
        }
        val faces = try {
            val result = Tasks.await(faceClient.process(input), PROCESS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            result.mapNotNull { face ->
                val box = face.boundingBox
                if (box.width() <= 0 || box.height() <= 0) return@mapNotNull null
                NormalizedRect(
                    left = box.left.toFloat(),
                    top = box.top.toFloat(),
                    right = box.right.toFloat(),
                    bottom = box.bottom.toFloat(),
                )
            }
        } catch (t: Throwable) {
            throw AiModelUnavailableException("Face detection failed: ${t.javaClass.simpleName}: ${t.message}", t)
        }

        val swap = PreviewTransformCalculatorBridge.normalize(rotationDegrees) % 180 != 0
        val sourceW = if (swap) image.height else image.width
        val sourceH = if (swap) image.width else image.height
        val facesNormalized = faces.mapNotNull { box ->
            if (sourceW <= 0 || sourceH <= 0) return@mapNotNull null
            val rect = NormalizedRect(
                left = box.left / sourceW,
                top = box.top / sourceH,
                right = box.right / sourceW,
                bottom = box.bottom / sourceH,
            ).clamped()
            rect.takeIf { it.isValid && it.width > 0.01f && it.height > 0.01f }
        }

        val plane = image.planes[0]
        val buffer = plane.buffer
        val luma = try {
            LumaExtractor.extractOriented(
                buffer = buffer,
                width = image.width,
                height = image.height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
                sensorOrientation = rotationDegrees,
            )
        } catch (t: Throwable) {
            throw AiModelUnavailableException("Luma extraction failed: ${t.javaClass.simpleName}: ${t.message}", t)
        }
        return MlKitFrameRaw(
            labels = labels,
            facesSource = facesNormalized,
            lumaSource = luma,
            sourceWidth = sourceW,
            sourceHeight = sourceH,
        )
    }

    override fun close() {
        closed = true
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

    companion object {
        private const val PROCESS_TIMEOUT_MS = 4_000L
    }
}

private object PreviewTransformCalculatorBridge {
    fun normalize(degrees: Int): Int {
        val mod = degrees % 360
        return if (mod < 0) mod + 360 else mod
    }
}
