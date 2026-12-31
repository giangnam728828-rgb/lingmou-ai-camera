package com.lingmou.aicamera.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lingmou.aicamera.camera.EvCapability
import com.lingmou.aicamera.camera.ExposureMath
import com.lingmou.aicamera.camera.LensFacing
import kotlin.math.roundToInt

fun lensFacingLabel(facing: LensFacing): String = when (facing) {
    LensFacing.BACK -> "后摄"
    LensFacing.FRONT -> "前摄"
    LensFacing.EXTERNAL -> "外接"
    LensFacing.UNKNOWN -> "未知镜头"
}

@Composable
fun ShutterButton(
    isCapturing: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = if (isCapturing) "拍摄中" else "快门"
    Box(
        modifier = modifier
            .size(78.dp)
            .clip(CircleShape)
            .semantics { contentDescription = description }
            .border(
                width = 4.dp,
                color = if (enabled || isCapturing) Color.White else Color.White.copy(alpha = 0.35f),
                shape = CircleShape,
            )
            .clickable(enabled = enabled && !isCapturing, role = Role.Button, onClick = onClick)
            .testTag("shutter-button"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(if (isCapturing) 48.dp else 58.dp)
                .clip(CircleShape)
                .background(
                    if (isCapturing) Color(0xFF9E9E9E)
                    else if (enabled) Color.White
                    else Color.White.copy(alpha = 0.3f),
                ),
        )
    }
}

@Composable
fun ZoomControl(
    ratio: Float,
    minRatio: Float,
    maxRatio: Float,
    onRatioChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "变焦 %.2fx".format(ratio),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
        )
        Slider(
            value = ratio.coerceIn(minRatio, maxRatio),
            onValueChange = onRatioChange,
            valueRange = minRatio..maxRatio,
            modifier = Modifier.testTag("zoom-slider"),
        )
    }
}

@Composable
fun EvControl(
    index: Int,
    evValue: Float,
    minIndex: Int,
    maxIndex: Int,
    onIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "曝光补偿 ${ExposureMath.formatEv(evValue)} EV",
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
        )
        Slider(
            value = index.coerceIn(minIndex, maxIndex).toFloat(),
            onValueChange = { onIndexChange(it.roundToInt()) },
            valueRange = minIndex.toFloat()..maxIndex.toFloat(),
            modifier = Modifier.testTag("ev-slider"),
        )
    }
}

fun evTextFor(index: Int, ev: EvCapability): String = ExposureMath.formatEv(ev.evFor(index))

@Composable
fun CaptureStatusText(
    isCapturing: Boolean,
    message: String?,
    lastSuccess: Boolean?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (isCapturing) {
            Text(
                text = "拍摄中…",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("capturing-indicator"),
            )
        }
        if (!message.isNullOrBlank()) {
            Text(
                text = message,
                color = when (lastSuccess) {
                    false -> Color(0xFFFF8A80)
                    true -> Color(0xFFB9F6CA)
                    null -> Color.White
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("capture-message"),
            )
        }
    }
}

@Composable
fun FaceLabelBadge(facing: LensFacing, modifier: Modifier = Modifier) {
    Text(
        text = lensFacingLabel(facing),
        color = Color.White,
        style = MaterialTheme.typography.labelLarge,
        modifier = modifier.testTag("facing-label"),
    )
}

@Composable
fun ZoomRowPlaceholder() {
    Row(verticalAlignment = Alignment.CenterVertically) {}
}
