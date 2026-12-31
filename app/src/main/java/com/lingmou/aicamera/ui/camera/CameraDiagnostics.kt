package com.lingmou.aicamera.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lingmou.aicamera.camera.PhysicalRouteResult
import com.lingmou.aicamera.camera.PhysicalRouteStatus

/**
 * Isolated developer diagnostics screen (opened by long-pressing the app title). Physical camera
 * route probing and its raw state fields live only here, never in the normal shooting UI.
 */
@Composable
fun CameraDiagnosticsScreen(
    state: CameraUiState,
    onBack: () -> Unit,
    onTestPhysicalRoute: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0D0D0D))
            .padding(16.dp)
            .testTag("diagnostics-screen"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "开发者诊断",
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "物理摄像头路由验证 · 仅开发调试使用",
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.testTag("diagnostics-back-button"),
            ) {
                Text("返回拍摄", color = Color.White)
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("physical-route-panel"),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1B1B1B)),
            shape = RoundedCornerShape(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "逻辑相机 ID：${state.cameraId ?: "未连接"} · 朝向：${lensFacingLabel(state.lensFacing)}",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "物理摄像头 ID 来自公开 CameraCharacteristics；未实测前不会作为普通拍摄界面的镜头选项。",
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (state.physicalRouteTesting) {
                    Text(
                        text = "物理路由测试进行中，请稍候…",
                        color = Color(0xFFFFD180),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("physical-route-testing"),
                    )
                }
                if (state.physicalCameraIds.isEmpty()) {
                    Text(
                        text = "当前逻辑摄像头未公布物理摄像头 ID",
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("no-physical-cameras"),
                    )
                } else {
                    state.physicalCameraIds.forEach { id ->
                        val result = state.physicalRouteResults[id]
                            ?: PhysicalRouteResult(physicalCameraId = id)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = physicalRouteText(result),
                                    color = routeColor(result.status),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("physical-route-result-$id"),
                                )
                            }
                            Button(
                                onClick = { onTestPhysicalRoute(id) },
                                enabled = !state.physicalRouteTesting && state.canCapture,
                                modifier = Modifier.testTag("physical-route-test-$id"),
                            ) {
                                Text("测试 ID $id")
                            }
                        }
                    }
                }
                Text(
                    text = "诊断结果写入应用外部文件目录 physical-route-report.json；不会上传网络。",
                    color = Color.White.copy(alpha = 0.6f),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

fun physicalRouteText(result: PhysicalRouteResult): String = buildString {
    append("ID ").append(result.physicalCameraId).append("：").append(result.status.wireName)
    if (result.sessionConfigured) append(" · session")
    if (result.previewFrameObserved) append(" · preview")
    if (result.jpegCaptured) append(" · jpeg")
    if (result.jpegSaved) append(" · saved")
    if (result.physicalResultPresent) append(" · physicalResult")
    result.jpegWidth?.let { w ->
        result.jpegHeight?.let { h -> append(" · ${w}x$h") }
    }
    result.failureStage?.let { append(" · stage=").append(it) }
    result.failureType?.let { append(" · type=").append(it) }
    result.error?.let { append(" · ").append(it) }
}

private fun routeColor(status: PhysicalRouteStatus): Color = when (status) {
    PhysicalRouteStatus.SUCCESS -> Color(0xFFB9F6CA)
    PhysicalRouteStatus.FAILED -> Color(0xFFFF8A80)
    PhysicalRouteStatus.UNSUPPORTED -> Color(0xFFFFD180)
    PhysicalRouteStatus.NOT_TESTED -> Color.White.copy(alpha = 0.75f)
}
