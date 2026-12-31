package com.lingmou.aicamera.probe

import android.content.Context
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

enum class ExportFormat(val mimeType: String, val extension: String) {
    JSON("application/json", "json"),
    MARKDOWN("text/markdown", "md"),
}

data class ProbeUiState(
    val hasCameraPermission: Boolean = false,
    val busy: Boolean = false,
    val status: String = "准备就绪",
    val logs: List<String> = emptyList(),
    val deviceInfo: DeviceInfo? = null,
    val report: ProbeReport? = null,
    val selectedCameraId: String? = null,
    val previewReady: Boolean = false,
    val exportMessage: String? = null,
)

class ProbeController(private val context: Context) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inspector = Camera2Inspector(context)
    private val runtimeTester = CameraRuntimeTester(context)
    private val outputDir = File(context.cacheDir, "probe_outputs")

    var uiState by mutableStateOf(ProbeUiState(deviceInfo = inspector.readDeviceInfo()))
        private set

    private val runtimeTests = mutableListOf<RuntimeTestResult>()
    private val errors = mutableListOf<ProbeError>()
    private var lastInventory: List<CameraEntry> = emptyList()
    private var lastMapping: List<LogicalMappingEntry> = emptyList()
    private var lastAssessments: List<CapabilityAssessment> = emptyList()

    @Volatile
    private var previewTarget: PreviewTarget? = null

    fun updateCameraPermission(granted: Boolean) {
        if (uiState.hasCameraPermission != granted) {
            uiState = uiState.copy(hasCameraPermission = granted)
        }
    }

    fun onPreviewAvailable(surfaceTexture: SurfaceTexture) {
        val surface = Surface(surfaceTexture)
        previewTarget = PreviewTarget(surface, surfaceTexture)
        mainHandler.post { uiState = uiState.copy(previewReady = true) }
    }

    fun onPreviewDestroyed(surfaceTexture: SurfaceTexture) {
        val current = previewTarget
        if (current != null && current.surfaceTexture === surfaceTexture) {
            previewTarget = null
            try {
                current.surface.release()
            } catch (_: Throwable) {
            }
            mainHandler.post { uiState = uiState.copy(previewReady = false) }
        }
    }

    fun scan() {
        if (uiState.busy) return
        if (!uiState.hasCameraPermission) {
            uiState = uiState.copy(status = "需要相机权限后才能扫描")
            return
        }
        mainHandler.post {
            uiState = uiState.copy(busy = true, status = "正在扫描摄像头能力…", exportMessage = null)
        }
        log("开始扫描摄像头能力")
        executor.execute {
            try {
                val result = inspector.scan()
                lastInventory = result.inventory
                lastMapping = result.mapping
                lastAssessments = result.assessments
                errors.clear()
                errors.addAll(result.errors)
                rebuildReport()
                val count = result.inventory.size
                log("扫描完成：发现 $count 个 Camera ID，错误 ${result.errors.size} 条")
                mainHandler.post {
                    val currentSelection = uiState.selectedCameraId
                    val nextSelection = currentSelection?.takeIf { id -> result.inventory.any { it.cameraId == id } }
                        ?: result.inventory.firstOrNull()?.cameraId
                    uiState = uiState.copy(
                        busy = false,
                        status = "扫描完成：$count 个 Camera ID",
                        selectedCameraId = nextSelection,
                    )
                }
            } catch (t: Throwable) {
                errors += ProbeError("scan", null, t.javaClass.simpleName, t.message)
                rebuildReport()
                log("扫描失败：${t.javaClass.simpleName}: ${t.message}")
                mainHandler.post { uiState = uiState.copy(busy = false, status = "扫描失败：${t.javaClass.simpleName}") }
            }
        }
    }

    fun selectCamera(cameraId: String) {
        uiState = uiState.copy(selectedCameraId = cameraId)
    }

    fun runPreviewJpeg(cameraId: String) {
        val target = previewTarget
        startRuntimeTask("正在执行预览 + JPEG 测试（Camera $cameraId）…") {
            listOf(runtimeTester.runPreviewAndJpegTest(cameraId, target, outputDir))
        }
    }

    fun runAllPreviewJpeg() {
        val target = previewTarget
        val ids = lastInventory.map { it.cameraId }
        if (ids.isEmpty()) {
            uiState = uiState.copy(status = "请先扫描摄像头能力")
            return
        }
        startRuntimeTask("正在依次测试全部可打开摄像头（预览 + JPEG）…") {
            val results = mutableListOf<RuntimeTestResult>()
            for (id in ids) {
                log("按顺序测试 Camera $id 的预览 + JPEG（同一时刻只占用一个摄像头）")
                results += runtimeTester.runPreviewAndJpegTest(id, target, outputDir)
            }
            results
        }
    }

    fun runAf(cameraId: String) {
        val target = previewTarget
        startRuntimeTask("正在执行 AF 测试（Camera $cameraId）…") {
            listOf(runtimeTester.runAfTest(cameraId, target))
        }
    }

    fun runManualExposure(cameraId: String) {
        val target = previewTarget
        startRuntimeTask("正在执行手动曝光 / ISO 测试（Camera $cameraId）…") {
            listOf(runtimeTester.runManualExposureTest(cameraId, target, outputDir))
        }
    }

    fun runRaw(cameraId: String) {
        startRuntimeTask("正在执行 RAW (DNG) 测试（Camera $cameraId）…") {
            listOf(runtimeTester.runRawTest(cameraId, outputDir))
        }
    }

    fun exportReport(uri: Uri, format: ExportFormat) {
        if (uiState.report == null) {
            uiState = uiState.copy(exportMessage = "请先扫描摄像头能力后再导出")
            return
        }
        if (uiState.busy) return
        mainHandler.post {
            uiState = uiState.copy(busy = true, status = "正在导出 ${format.name}…", exportMessage = null)
        }
        executor.execute {
            try {
                val report = buildReport()
                val content = when (format) {
                    ExportFormat.JSON -> report.toJson()
                    ExportFormat.MARKDOWN -> report.toMarkdown()
                }
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("openOutputStream returned null")
                stream.use { out -> out.write(content.toByteArray(Charsets.UTF_8)) }
                log("已导出 ${format.name} 报告：${content.length} 字符")
                mainHandler.post {
                    uiState = uiState.copy(
                        busy = false,
                        status = "导出完成",
                        exportMessage = "已导出 ${format.name} 报告（${content.length} 字符）",
                    )
                }
            } catch (t: Throwable) {
                log("导出失败：${t.javaClass.simpleName}: ${t.message}")
                mainHandler.post {
                    uiState = uiState.copy(
                        busy = false,
                        status = "导出失败",
                        exportMessage = "导出失败：${t.javaClass.simpleName}: ${t.message}",
                    )
                }
            }
        }
    }

    private fun startRuntimeTask(statusText: String, block: () -> List<RuntimeTestResult>) {
        if (uiState.busy) return
        if (!uiState.hasCameraPermission) {
            uiState = uiState.copy(status = "需要相机权限后才能测试")
            return
        }
        mainHandler.post {
            uiState = uiState.copy(busy = true, status = statusText, exportMessage = null)
        }
        executor.execute {
            try {
                val results = block()
                for (r in results) {
                    runtimeTests += r
                    if (r.status != "success" && r.status != "unsupported" && r.status != "not_executed") {
                        errors += ProbeError("runtime:${r.test}", r.cameraId, r.errorType ?: "RuntimeFailure", r.message)
                    }
                    log("${r.test} @ Camera ${r.cameraId}: ${r.status}${r.message?.let { " - $it" } ?: ""}")
                }
                rebuildReport()
                val summary = if (results.isEmpty()) {
                    "无测试执行"
                } else {
                    results.joinToString("; ") { "${it.cameraId}/${it.test}=${it.status}" }
                }
                mainHandler.post { uiState = uiState.copy(busy = false, status = "测试完成：$summary") }
            } catch (t: Throwable) {
                errors += ProbeError("runtime", null, t.javaClass.simpleName, t.message)
                rebuildReport()
                log("运行时测试异常：${t.javaClass.simpleName}: ${t.message}")
                mainHandler.post { uiState = uiState.copy(busy = false, status = "测试异常：${t.javaClass.simpleName}") }
            }
        }
    }

    private fun buildReport(): ProbeReport = ProbeReport(
        generatedAtUtc = Instant.now().toString(),
        device = inspector.readDeviceInfo(),
        cameraInventory = lastInventory,
        logicalPhysicalMapping = lastMapping,
        capabilityTests = lastAssessments,
        runtimeTests = runtimeTests.toList(),
        errors = errors.toList(),
        limitations = defaultLimitations(),
    )

    private fun rebuildReport() {
        val rebuilt = buildReport()
        mainHandler.post { uiState = uiState.copy(report = rebuilt) }
    }

    private fun log(message: String) {
        val timestamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        mainHandler.post {
            val updated = (uiState.logs + "$timestamp $message").takeLast(80)
            uiState = uiState.copy(logs = updated)
        }
    }

    override fun close() {
        try {
            runtimeTester.close()
        } catch (_: Throwable) {
        }
        try {
            previewTarget?.surface?.release()
        } catch (_: Throwable) {
        }
        previewTarget = null
        executor.shutdownNow()
    }
}
