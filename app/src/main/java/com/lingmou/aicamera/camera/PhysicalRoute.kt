package com.lingmou.aicamera.camera

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class CaptureOutcome(
    val success: Boolean,
    val uri: String? = null,
    val fileName: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val bytes: Long = 0L,
    val error: String? = null,
)

enum class PhysicalRouteStatus(val wireName: String) {
    NOT_TESTED("not_tested"),
    SUCCESS("success"),
    UNSUPPORTED("unsupported"),
    FAILED("failed"),
}

data class PhysicalRouteResult(
    val physicalCameraId: String,
    val status: PhysicalRouteStatus = PhysicalRouteStatus.NOT_TESTED,
    val attempted: Boolean = false,
    val sessionConfigured: Boolean = false,
    val previewFrameObserved: Boolean = false,
    val jpegCaptured: Boolean = false,
    val jpegSaved: Boolean = false,
    val jpegWidth: Int? = null,
    val jpegHeight: Int? = null,
    val jpegBytes: Long? = null,
    val savedPath: String? = null,
    val physicalResultPresent: Boolean = false,
    val physicalResultIds: List<String> = emptyList(),
    val failureStage: String? = null,
    val failureType: String? = null,
    val explicitUnsupported: Boolean = false,
    val error: String? = null,
) {
    fun summary(): String = buildString {
        append("物理 ID ").append(physicalCameraId).append(": ").append(status.wireName)
        append(" | session=").append(sessionConfigured)
        append(" preview=").append(previewFrameObserved)
        append(" jpeg=").append(jpegCaptured)
        append(" saved=").append(jpegSaved)
        append(" physicalResult=").append(physicalResultPresent)
        jpegWidth?.let { w -> jpegHeight?.let { h -> append(" ").append(w).append("x").append(h) } }
        failureStage?.let { append(" | stage=").append(it) }
        failureType?.let { append(" type=").append(it) }
        error?.let { append(" | ").append(it) }
    }
}

data class PhysicalRouteEvidence(
    val attempted: Boolean,
    val sessionConfigured: Boolean,
    val previewFrameObserved: Boolean,
    val jpegCaptured: Boolean,
    val jpegSaved: Boolean,
    val physicalResultPresent: Boolean,
    val explicitUnsupported: Boolean,
    val error: String?,
)

object PhysicalRouteDecider {
    /**
     * Only real output evidence yields SUCCESS. UNSUPPORTED requires explicit unsupported evidence
     * (invalid API parameter or unsupported operation); ordinary configure/open/timeout/capture
     * failures are FAILED. A route that was never attempted stays NOT_TESTED.
     */
    fun decide(evidence: PhysicalRouteEvidence): PhysicalRouteStatus = when {
        !evidence.attempted -> PhysicalRouteStatus.NOT_TESTED
        evidence.sessionConfigured &&
            evidence.previewFrameObserved &&
            evidence.jpegCaptured &&
            evidence.jpegSaved &&
            evidence.physicalResultPresent &&
            evidence.error.isNullOrBlank() -> PhysicalRouteStatus.SUCCESS
        evidence.explicitUnsupported -> PhysicalRouteStatus.UNSUPPORTED
        else -> PhysicalRouteStatus.FAILED
    }

    fun initialResults(physicalCameraIds: List<String>): List<PhysicalRouteResult> =
        physicalCameraIds.map { PhysicalRouteResult(physicalCameraId = it) }
}

object PhysicalRouteReport {
    fun fileName(): String = "physical-route-report.json"

    fun toJson(results: List<PhysicalRouteResult>, generatedAtUtc: String): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"schemaVersion\": \"1.0\",\n")
        sb.append("  \"generatedAtUtc\": \"").append(escape(generatedAtUtc)).append("\",\n")
        sb.append("  \"routes\": [\n")
        results.forEachIndexed { index, r ->
            sb.append("    {\n")
            sb.append("      \"physicalCameraId\": \"").append(escape(r.physicalCameraId)).append("\",\n")
            sb.append("      \"status\": \"").append(r.status.wireName).append("\",\n")
            sb.append("      \"attempted\": ").append(r.attempted).append(",\n")
            sb.append("      \"sessionConfigured\": ").append(r.sessionConfigured).append(",\n")
            sb.append("      \"previewFrameObserved\": ").append(r.previewFrameObserved).append(",\n")
            sb.append("      \"jpegCaptured\": ").append(r.jpegCaptured).append(",\n")
            sb.append("      \"jpegSaved\": ").append(r.jpegSaved).append(",\n")
            sb.append("      \"jpegWidth\": ").append(r.jpegWidth ?: "null").append(",\n")
            sb.append("      \"jpegHeight\": ").append(r.jpegHeight ?: "null").append(",\n")
            sb.append("      \"jpegBytes\": ").append(r.jpegBytes ?: "null").append(",\n")
            sb.append("      \"savedPath\": ").append(r.savedPath?.let { "\"${escape(it)}\"" } ?: "null").append(",\n")
            sb.append("      \"physicalResultPresent\": ").append(r.physicalResultPresent).append(",\n")
            sb.append("      \"physicalResultIds\": [")
            sb.append(r.physicalResultIds.joinToString(", ") { "\"${escape(it)}\"" })
            sb.append("],\n")
            sb.append("      \"failureStage\": ").append(r.failureStage?.let { "\"${escape(it)}\"" } ?: "null").append(",\n")
            sb.append("      \"failureType\": ").append(r.failureType?.let { "\"${escape(it)}\"" } ?: "null").append(",\n")
            sb.append("      \"explicitUnsupported\": ").append(r.explicitUnsupported).append(",\n")
            sb.append("      \"error\": ").append(r.error?.let { "\"${escape(it)}\"" } ?: "null").append("\n")
            sb.append("    }")
            if (index != results.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ]\n")
        sb.append("}\n")
        return sb.toString()
    }

    fun utcNow(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())

    private fun escape(value: String): String = buildString {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}
