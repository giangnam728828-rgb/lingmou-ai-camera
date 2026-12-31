package com.lingmou.aicamera.probe

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var controller: ProbeController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = ProbeController(applicationContext)
        controller.updateCameraPermission(hasCameraPermission())
        setContent {
            ProbeTheme {
                ProbeApp(controller)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::controller.isInitialized) {
            controller.updateCameraPermission(hasCameraPermission())
        }
    }

    override fun onDestroy() {
        if (::controller.isInitialized) {
            controller.close()
        }
        super.onDestroy()
    }

    private fun hasCameraPermission(): Boolean = ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.CAMERA,
    ) == PackageManager.PERMISSION_GRANTED
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProbeApp(controller: ProbeController) {
    val state = controller.uiState
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> controller.updateCameraPermission(granted) }
    val jsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> if (uri != null) controller.exportReport(uri, ExportFormat.JSON) }
    val markdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri -> if (uri != null) controller.exportReport(uri, ExportFormat.MARKDOWN) }
    val exportStamp = remember { SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("灵眸相机能力诊断", fontWeight = FontWeight.SemiBold) })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(title = "隐私与离线说明") {
                Text(
                    "数据仅在本机采集；不上传照片；不需要互联网；报告不包含设备唯一标识。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "本工具仅使用 Android 公开 Camera2 API，不调用系统相机代替取景/拍摄。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            SectionCard(title = "相机权限与扫描") {
                Text(if (state.hasCameraPermission) "相机权限：已获得" else "相机权限：未获得")
                if (!state.hasCameraPermission) {
                    Text(stringResource(R.string.camera_permission_rationale), style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("授予相机权限")
                    }
                }
                Button(
                    onClick = { controller.scan() },
                    enabled = state.hasCameraPermission && !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("扫描摄像头能力")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.busy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                    Text("状态：${state.status}", style = MaterialTheme.typography.bodySmall)
                }
                if (state.hasCameraPermission) {
                    Text(
                        "每次测试都会按顺序打开单个摄像头并在结束后关闭。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            SectionCard(title = "设备信息") {
                val info = state.deviceInfo
                if (info == null) {
                    Text("not_reported")
                } else {
                    InfoLine("manufacturer", info.manufacturer)
                    InfoLine("brand", info.brand)
                    InfoLine("model", info.model)
                    InfoLine("device", info.device)
                    InfoLine("product", info.product)
                    InfoLine("androidRelease", info.androidRelease)
                    InfoLine("apiLevel", info.apiLevel.toString())
                    InfoLine("buildDisplay", info.buildDisplay)
                }
            }
            SectionCard(title = "实时预览（TextureView）") {
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                                    controller.onPreviewAvailable(surface)
                                }

                                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                                }

                                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                    controller.onPreviewDestroyed(surface)
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                                }
                            }
                        }
                    },
                )
                Text(
                    if (state.previewReady) {
                        "预览 Surface 已就绪；运行测试时显示摄像头真实预览画面。"
                    } else {
                        "等待预览 Surface 创建…"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            CameraListSection(state, controller)
            SelectedCameraSection(state)
            TestActionsSection(
                state = state,
                onPreviewJpeg = { state.selectedCameraId?.let { controller.runPreviewJpeg(it) } },
                onAllPreviewJpeg = { controller.runAllPreviewJpeg() },
                onAf = { state.selectedCameraId?.let { controller.runAf(it) } },
                onManual = { state.selectedCameraId?.let { controller.runManualExposure(it) } },
                onRaw = { state.selectedCameraId?.let { controller.runRaw(it) } },
                onExportJson = { jsonLauncher.launch("camera-probe-report-$exportStamp.json") },
                onExportMarkdown = { markdownLauncher.launch("camera-probe-report-$exportStamp.md") },
            )
            RuntimeResultsSection(state)
            LogsSection(state)
            SectionCard(title = "限制说明") {
                Text(
                    "• 仅 Android 公开 Camera2 API，无隐藏 API、反射绕过或厂商私有接口。\n" +
                        "• 未执行 connectedDebugAndroidTest；真机结果以本机导出报告为准。\n" +
                        "• HDR/夜景/人像等仅记录公共 API 声明，不代表 vivo 私有影像算法可被调用。\n" +
                        "• 手动曝光/RAW 以实际 CaptureResult 与输出文件为准，失败或未执行不视为成功。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String?) {
    Text("$label: ${value ?: "not_reported"}", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun CameraListSection(state: ProbeUiState, controller: ProbeController) {
    SectionCard(title = "Camera ID 列表") {
        val inventory = state.report?.cameraInventory
        if (inventory == null) {
            Text("尚未扫描。", style = MaterialTheme.typography.bodySmall)
            return@SectionCard
        }
        if (inventory.isEmpty()) {
            Text("未发现 Camera ID。", style = MaterialTheme.typography.bodySmall)
            return@SectionCard
        }
        for (c in inventory) {
            val selected = c.cameraId == state.selectedCameraId
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { controller.selectCamera(c.cameraId) },
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                ),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        "Camera ID ${c.cameraId}${if (selected) "（已选）" else ""}",
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "lensFacing=${c.lensFacing ?: "not_reported"} · hardwareLevel=${c.hardwareLevel ?: "not_reported"} · openable=${c.openable}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "focalLengths(mm)=${c.focalLengthsMm ?: "not_reported"} · physicalCameraIds=${c.physicalCameraIds}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectedCameraSection(state: ProbeUiState) {
    SectionCard(title = "所选 Camera 详细信息") {
        val id = state.selectedCameraId
        val c = state.report?.cameraInventory?.firstOrNull { it.cameraId == id }
        if (c == null) {
            Text("请在上方列表选择 Camera ID。", style = MaterialTheme.typography.bodySmall)
            return@SectionCard
        }
        InfoLine("cameraId", c.cameraId)
        InfoLine("lensFacing", c.lensFacing)
        InfoLine("hardwareLevel", c.hardwareLevel)
        InfoLine("openable", c.openable.toString())
        InfoLine("capabilities", c.capabilities?.joinToString(", "))
        InfoLine("focalLengthsMm", c.focalLengthsMm?.joinToString(", "))
        InfoLine("aperturesF", c.aperturesF?.joinToString(", "))
        InfoLine("sensorPhysicalSizeMm", c.sensorPhysicalSizeMm?.let { "${it.widthMm} x ${it.heightMm}" })
        InfoLine("pixelArraySize", c.pixelArraySize?.let { "${it.width} x ${it.height}" })
        InfoLine(
            "activeArraySize",
            c.activeArraySize?.let { "[${it.left},${it.top},${it.right},${it.bottom}] (${it.right - it.left}x${it.bottom - it.top})" },
        )
        InfoLine("zoomRatioRange", c.zoomRatioRange?.let { "[${it.lower}, ${it.upper}]" })
        InfoLine("flashAvailable", c.flashAvailable?.toString())
        InfoLine("physicalCameraIds", c.physicalCameraIds.joinToString(", ").ifEmpty { "[]" })
        InfoLine("exposureTimeRangeNs", c.exposureTimeRangeNs?.let { "[${it.lower}, ${it.upper}]" })
        InfoLine("sensitivityRangeIso", c.sensitivityRangeIso?.let { "[${it.lower}, ${it.upper}]" })
        InfoLine("maxAnalogSensitivity", c.maxAnalogSensitivity?.toString())
        InfoLine("afModes", c.afModes?.joinToString(", "))
        InfoLine("aeModes", c.aeModes?.joinToString(", "))
        InfoLine("awbModes", c.awbModes?.joinToString(", "))
        InfoLine("oisModes", c.oisModes?.joinToString(", "))
        InfoLine("videoStabilizationModes", c.videoStabilizationModes?.joinToString(", "))
        InfoLine(
            "exposureCompensation",
            c.exposureCompensation?.let {
                "range=${it.range?.let { r -> "[${r.lower}, ${r.upper}]" } ?: "not_reported"}, step=${it.step ?: "not_reported"}"
            },
        )
        InfoLine("sceneModes", c.sceneModes?.joinToString(", "))
        InfoLine("hdr.sceneModes", c.hdr.sceneModes?.joinToString(", "))
        InfoLine("hdr.supportedExtensions", c.hdr.supportedExtensions?.joinToString(", "))
        InfoLine("hdr.extensionsQueryError", c.hdr.extensionsQueryError)
        InfoLine("rawSensorFormatAvailable", c.rawSensorFormatAvailable?.toString())
        InfoLine("availableRequestKeys(${c.availableRequestKeys?.size ?: 0})", previewKeys(c.availableRequestKeys))
        InfoLine("availableResultKeys(${c.availableResultKeys?.size ?: 0})", previewKeys(c.availableResultKeys))
        val formats = c.outputFormats
        if (formats == null) {
            InfoLine("outputFormats", null)
        } else {
            Text("outputFormats（${formats.size}）:", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            for (f in formats) {
                val sizes = f.sizes.take(6).joinToString(", ") { "${it.width}x${it.height}" } +
                    if (f.sizes.size > 6) " …（共 ${f.sizes.size} 个尺寸）" else ""
                Text(
                    "• ${f.format}: $sizes; minFrameDurationNs=${f.minFrameDurationNs ?: "not_reported"}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        val mapping = state.report?.logicalPhysicalMapping?.firstOrNull { it.logicalCameraId == c.cameraId }
        if (mapping != null) {
            InfoLine("LOGICAL_MULTI_CAMERA", mapping.logicalMultiCameraCapability.toString())
            for (p in mapping.physicalCameras) {
                Text(
                    "物理 ${p.physicalCameraId}: openable=${p.openable} · lens=${p.lensFacing ?: "not_reported"} · " +
                        "focal=${p.focalLengthsMm ?: "not_reported"} · error=${p.characteristicsError ?: "null"}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun previewKeys(keys: List<String>?): String? {
    if (keys == null) return null
    val head = keys.take(12).joinToString(", ")
    return if (keys.size > 12) "$head …（共 ${keys.size}）" else head
}

@Composable
private fun TestActionsSection(
    state: ProbeUiState,
    onPreviewJpeg: () -> Unit,
    onAllPreviewJpeg: () -> Unit,
    onAf: () -> Unit,
    onManual: () -> Unit,
    onRaw: () -> Unit,
    onExportJson: () -> Unit,
    onExportMarkdown: () -> Unit,
) {
    SectionCard(title = "测试与导出") {
        val hasSelection = state.selectedCameraId != null
        val canRun = hasSelection && !state.busy && state.hasCameraPermission
        val canRunPreview = canRun && state.previewReady
        if (!state.previewReady) {
            Text(
                "预览画面未就绪：预览相关测试需等待 TextureView 创建 Surface。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(
            onClick = onPreviewJpeg,
            enabled = canRunPreview,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("预览 + JPEG 测试（所选）")
        }
        OutlinedButton(
            onClick = onAllPreviewJpeg,
            enabled = !state.busy && state.hasCameraPermission && state.previewReady &&
                state.report?.cameraInventory?.isNotEmpty() == true,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("依次测试全部可打开摄像头（预览 + JPEG）")
        }
        Button(
            onClick = onAf,
            enabled = canRunPreview,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("AF 自动对焦测试（所选）")
        }
        Button(
            onClick = onManual,
            enabled = canRunPreview,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("手动曝光 / ISO 测试（所选）")
        }
        Button(
            onClick = onRaw,
            enabled = canRun,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("RAW (DNG) 测试（所选）")
        }
        val canExport = state.report != null && !state.busy
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onExportJson,
                enabled = canExport,
                modifier = Modifier.weight(1f),
            ) {
                Text("导出 JSON")
            }
            Button(
                onClick = onExportMarkdown,
                enabled = canExport,
                modifier = Modifier.weight(1f),
            ) {
                Text("导出 Markdown")
            }
        }
        state.exportMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun formatMap(map: Map<String, Any?>?): String {
    if (map == null) return "null"
    if (map.isEmpty()) return "{}"
    return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

@Composable
private fun RuntimeResultsSection(state: ProbeUiState) {
    SectionCard(title = "运行时测试结果") {
        val results = state.report?.runtimeTests.orEmpty()
        if (results.isEmpty()) {
            Text("尚未执行任何运行时测试（未验证）。", style = MaterialTheme.typography.bodySmall)
            return@SectionCard
        }
        for (r in results) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Camera ${r.cameraId} / ${r.test} → ${r.status}",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text("message: ${r.message ?: "null"}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "requestValues: ${formatMap(r.requestValues)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
                Text(
                    "captureResult: ${formatMap(r.captureResult)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
                r.output?.let { o ->
                    Text(
                        "output: format=${o.format ?: "null"}, ${o.width ?: "null"}x${o.height ?: "null"}, " +
                            "bytes=${o.byteCount ?: "null"}, file=${o.savedFileName ?: "null"}, sha256=${o.sha256 ?: "null"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (r.errorType != null || r.errorMessage != null) {
                    Text(
                        "error: ${r.errorType ?: "null"} / ${r.errorMessage ?: "null"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                for (note in r.notes) {
                    Text("note: $note", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun LogsSection(state: ProbeUiState) {
    SectionCard(title = "进度与错误日志") {
        val logs = state.logs.takeLast(20)
        Text(
            if (logs.isEmpty()) "暂无日志" else logs.joinToString("\n"),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
    }
}
