package com.lingmou.aicamera.ui.camera

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.net.Uri
import android.provider.Settings
import android.view.Display
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lingmou.aicamera.R
import com.lingmou.aicamera.ai.AiViewState
import com.lingmou.aicamera.ai.NormalizedRect
import com.lingmou.aicamera.camera.CameraState
import com.lingmou.aicamera.camera.FocusUiState
import com.lingmou.aicamera.camera.LensFacing
import com.lingmou.aicamera.camera.PlatformTextureTransform

@Composable
fun CameraScreen(viewModel: CameraViewModel) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onPermissionResult(granted)
    }
    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CAMERA,
    ) == PackageManager.PERMISSION_GRANTED

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onHostResume(hasPermission())
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        viewModel.onHostPause()
    }
    var showDiagnostics by remember { mutableStateOf(false) }
    val isPortrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
    val displayRotationDegrees = rememberDisplayRotationDegrees()
    LaunchedEffect(displayRotationDegrees) {
        viewModel.onDisplayRotationChanged(displayRotationDegrees)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        CameraScreenContent(
            state = state,
            isPortrait = isPortrait,
            displayRotationDegrees = displayRotationDegrees,
            onRequestPermission = {
                if (hasPermission()) {
                    viewModel.onPermissionResult(true)
                } else {
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }
            },
            onOpenSettings = { openAppSettings(context) },
            onSurfaceAvailable = viewModel::onPreviewSurfaceAvailable,
            onSurfaceDestroyed = viewModel::onPreviewSurfaceDestroyed,
            onPreviewViewportChanged = viewModel::onPreviewViewportChanged,
            onPlatformTransformChanged = viewModel::onPlatformTransformChanged,
            onTapPreview = viewModel::focusAt,
            onShutter = viewModel::takePhoto,
            onSwitchCamera = viewModel::switchCamera,
            onZoomChange = viewModel::setZoomRatio,
            onEvChange = viewModel::setExposureCompensation,
            onRetry = viewModel::retry,
            onToggleAiAssist = viewModel::toggleAiAssist,
            onToggleAiGrid = viewModel::toggleAiGrid,
            onOpenDiagnostics = {
                if (state.hasPermission && state.state != CameraState.NO_PERMISSION) {
                    showDiagnostics = true
                }
            },
        )
        if (showDiagnostics) {
            CameraDiagnosticsScreen(
                state = state,
                onBack = { showDiagnostics = false },
                onTestPhysicalRoute = viewModel::testPhysicalRoute,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private fun openAppSettings(context: Context) {
    try {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (_: Throwable) {
    }
}

@Composable
fun CameraScreenContent(
    state: CameraUiState,
    isPortrait: Boolean = true,
    displayRotationDegrees: Int = 0,
    onRequestPermission: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onSurfaceAvailable: (SurfaceTexture) -> Unit = {},
    onSurfaceDestroyed: () -> Unit = {},
    onPreviewViewportChanged: (Int, Int) -> Unit = { _, _ -> },
    onPlatformTransformChanged: (PlatformTextureTransform?) -> Unit = {},
    onTapPreview: (Float, Float) -> Unit = { _, _ -> },
    onShutter: () -> Unit = {},
    onSwitchCamera: () -> Unit = {},
    onZoomChange: (Float) -> Unit = {},
    onEvChange: (Int) -> Unit = {},
    onRetry: () -> Unit = {},
    onToggleAiAssist: () -> Unit = {},
    onToggleAiGrid: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
) {
    if (!state.hasPermission || state.state == CameraState.NO_PERMISSION) {
        PermissionScreen(
            onRequestPermission = onRequestPermission,
            onOpenSettings = onOpenSettings,
        )
    } else {
        CameraCaptureScreen(
            state = state,
            isPortrait = isPortrait,
            displayRotationDegrees = displayRotationDegrees,
            onSurfaceAvailable = onSurfaceAvailable,
            onSurfaceDestroyed = onSurfaceDestroyed,
            onPreviewViewportChanged = onPreviewViewportChanged,
            onPlatformTransformChanged = onPlatformTransformChanged,
            onTapPreview = onTapPreview,
            onShutter = onShutter,
            onSwitchCamera = onSwitchCamera,
            onZoomChange = onZoomChange,
            onEvChange = onEvChange,
            onRetry = onRetry,
            onToggleAiAssist = onToggleAiAssist,
            onToggleAiGrid = onToggleAiGrid,
            onOpenDiagnostics = onOpenDiagnostics,
        )
    }
}

@Composable
private fun PermissionScreen(
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp)
            .testTag("permission-screen"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "灵眸相机",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.camera_permission_rationale),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onRequestPermission,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("grant-permission-button"),
        ) {
            Text("授予相机权限")
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("open-settings-button"),
        ) {
            Text("前往系统设置")
        }
    }
}

@Composable
private fun CameraCaptureScreen(
    state: CameraUiState,
    isPortrait: Boolean,
    displayRotationDegrees: Int,
    onSurfaceAvailable: (SurfaceTexture) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onPreviewViewportChanged: (Int, Int) -> Unit,
    onPlatformTransformChanged: (PlatformTextureTransform?) -> Unit,
    onTapPreview: (Float, Float) -> Unit,
    onShutter: () -> Unit,
    onSwitchCamera: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onEvChange: (Int) -> Unit,
    onRetry: () -> Unit,
    onToggleAiAssist: () -> Unit,
    onToggleAiGrid: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    // Keep TextureView attached during startup/opening/switch/recovery so the camera gets a real
    // preview surface; only remove it in ERROR (where the error card/recovery flow takes over).
    val previewActive = state.state != CameraState.ERROR

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("camera-screen"),
    ) {
        // Preview area: aspect-correct box centered on screen, tap-to-focus coordinates are relative to it.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("preview-container")
                .pointerInput(state.state) {
                    detectTapGestures { offset ->
                        if (state.canCapture) {
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            if (w > 0f && h > 0f) {
                                onTapPreview(offset.x / w, offset.y / h)
                            }
                        }
                    }
                },
        ) {
            if (previewActive) {
                CameraPreview(
                    modifier = Modifier.fillMaxSize(),
                    previewSize = state.previewSize,
                    sensorOrientation = state.capabilities?.sensorOrientation ?: 90,
                    displayRotationDegrees = displayRotationDegrees,
                    frontFacing = state.lensFacing == LensFacing.FRONT,
                    onSurfaceAvailable = onSurfaceAvailable,
                    onSurfaceDestroyed = onSurfaceDestroyed,
                    onViewportSizeChanged = onPreviewViewportChanged,
                    onPlatformTransformChanged = onPlatformTransformChanged,
                )
                if (state.state != CameraState.PREVIEWING && state.state != CameraState.CAPTURING) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("preview-loading"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = when (state.state) {
                                CameraState.OPENING, CameraState.CONFIGURING_SESSION -> "正在启动相机…"
                                CameraState.SWITCHING, CameraState.RECOVERING -> "正在切换或恢复相机…"
                                else -> "准备相机中…"
                            },
                            color = Color.White.copy(alpha = 0.82f),
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("preview-placeholder"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "相机不可用",
                        color = Color.White.copy(alpha = 0.78f),
                    )
                }
            }
            if (state.aiGridEnabled) {
                CompositionGridOverlay()
            }
            val ai = state.aiState
            if (ai.enabled && ai.available) {
                if (ai.faces.isNotEmpty()) {
                    FaceBoxOverlay(ai.faces)
                }
                val tilt = ai.horizonTiltDegrees
                if (tilt != null) {
                    HorizonReferenceOverlay(tilt)
                }
            }
            val fx = state.focusPointX
            val fy = state.focusPointY
            if (fx != null && fy != null && state.focusState != FocusUiState.IDLE) {
                val focusColor = when (state.focusState) {
                    FocusUiState.FOCUSED -> Color(0xFF69F0AE)
                    FocusUiState.FAILED -> Color(0xFFFF5252)
                    else -> Color.White
                }
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .testTag("focus-indicator"),
                ) {
                    val cx = size.width * fx
                    val cy = size.height * fy
                    val half = 30.dp.toPx()
                    drawRect(
                        color = focusColor,
                        topLeft = Offset(cx - half, cy - half),
                        size = Size(half * 2f, half * 2f),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }

        // Top overlay: identity, facing label, AI/grid toggles and compact AI result card.
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .testTag("app-title")
                        .pointerInput(Unit) {
                            // Development diagnostics stay out of the normal shooting UI; a long-press
                            // on the app title opens the isolated diagnostics screen.
                            detectTapGestures(onLongPress = { onOpenDiagnostics() })
                        },
                ) {
                    Text(
                        text = "灵眸相机",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FaceLabelBadge(state.lensFacing)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToggleChip(
                        text = "AI 辅助：${if (state.aiState.enabled) "开启" else "关闭"}",
                        testTag = "ai-toggle-button",
                        onClick = onToggleAiAssist,
                    )
                    ToggleChip(
                        text = "构图线：${if (state.aiGridEnabled) "开启" else "关闭"}",
                        testTag = "grid-toggle-button",
                        onClick = onToggleAiGrid,
                    )
                }
            }
            if (state.aiState.enabled) {
                AiStatusPanel(state.aiState)
            }
        }

        if (state.state == CameraState.ERROR || !state.errorMessage.isNullOrBlank()) {
            Card(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .testTag("error-card"),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF311B1B)),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = state.errorMessage ?: "相机发生错误",
                        color = Color(0xFFFFCDD2),
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        onClick = onRetry,
                        modifier = Modifier.testTag("retry-button"),
                    ) {
                        Text("重试")
                    }
                }
            }
        }

        // Bottom overlay: debug panel, capture status, sliders and main controls.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.35f))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!state.message.isNullOrBlank() && state.state != CameraState.ERROR) {
                Text(
                    text = state.message,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("status-message"),
                )
            }
            CaptureStatusText(
                isCapturing = state.isCapturing,
                message = state.lastCaptureMessage,
                lastSuccess = state.lastCaptureSuccess,
            )
            if (state.evEnabled) {
                EvControl(
                    index = state.evIndex,
                    evValue = state.evValue,
                    minIndex = state.evMinIndex,
                    maxIndex = state.evMaxIndex,
                    onIndexChange = onEvChange,
                )
            }
            if (state.zoomEnabled) {
                ZoomControl(
                    ratio = state.zoomRatio,
                    minRatio = state.zoomMinRatio,
                    maxRatio = state.zoomMaxRatio,
                    onRatioChange = onZoomChange,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onSwitchCamera,
                    enabled = state.canSwitchCamera && state.canCapture,
                    modifier = Modifier.testTag("switch-camera-button"),
                ) {
                    Text("切换镜头", color = Color.White)
                }
                ShutterButton(
                    isCapturing = state.isCapturing,
                    enabled = state.canCapture,
                    onClick = onShutter,
                )
                Spacer(Modifier.size(88.dp))
            }
        }
    }
}

@Composable
private fun ToggleChip(
    text: String,
    testTag: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.42f))
            .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .testTag(testTag),
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun AiStatusPanel(ai: AiViewState) {
    Column(
        modifier = Modifier
            .fillMaxWidth(0.86f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("ai-status-panel"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (!ai.available) {
            Text(
                text = ai.unavailableMessage ?: "AI 分析暂不可用，传统相机继续可用",
                color = Color(0xFFFFCC80),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.testTag("ai-unavailable"),
            )
        } else {
            Text(
                text = "当前场景：${ai.sceneText}",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("ai-scene-text"),
            )
            val advice = ai.primaryAdvice
            if (!advice.isNullOrBlank()) {
                val prefix = when (advice) {
                    ai.compositionAdvice -> "构图建议"
                    ai.lightAdvice -> "光线提示"
                    ai.horizonAdvice -> "水平提示"
                    else -> "拍摄建议"
                }
                Text(
                    text = "$prefix：$advice",
                    color = Color(0xFFB9F6CA),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("ai-primary-advice"),
                )
            }
        }
    }
}

@Composable
private fun CompositionGridOverlay() {
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .testTag("composition-grid"),
    ) {
        val color = Color.White.copy(alpha = 0.35f)
        val stroke = 1.dp.toPx()
        for (i in 1..2) {
            val x = size.width * i / 3f
            val y = size.height * i / 3f
            drawLine(color, Offset(x, 0f), Offset(x, size.height), stroke)
            drawLine(color, Offset(0f, y), Offset(size.width, y), stroke)
        }
    }
}

@Composable
private fun FaceBoxOverlay(faces: List<NormalizedRect>) {
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .testTag("ai-face-overlay"),
    ) {
        val stroke = 2.dp.toPx()
        for (face in faces) {
            if (!face.isValid) continue
            drawRect(
                color = Color(0xFFFFD54F),
                topLeft = Offset(face.left * size.width, face.top * size.height),
                size = Size(face.width * size.width, face.height * size.height),
                style = Stroke(stroke),
            )
        }
    }
}

@Composable
private fun HorizonReferenceOverlay(tiltDegrees: Float) {
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .testTag("ai-horizon-overlay"),
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val half = size.width * 0.36f
        rotate(degrees = tiltDegrees, pivot = Offset(cx, cy)) {
            drawLine(
                color = Color(0xFF80D8FF),
                start = Offset(cx - half, cy),
                end = Offset(cx + half, cy),
                strokeWidth = 2.dp.toPx(),
            )
        }
    }
}

@Composable
private fun rememberDisplayRotationDegrees(): Int {
    val context = LocalContext.current
    fun read(): Int = try {
        val dm = context.getSystemService(DisplayManager::class.java)
        val rotation = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        when (rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    } catch (_: Throwable) {
        0
    }
    var degrees by remember { mutableStateOf(read()) }
    DisposableEffect(context) {
        val dm = context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) degrees = read()
            }
        }
        dm?.registerDisplayListener(listener, null)
        onDispose { dm?.unregisterDisplayListener(listener) }
    }
    return degrees
}
