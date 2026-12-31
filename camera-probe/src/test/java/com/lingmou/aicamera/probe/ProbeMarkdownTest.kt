package com.lingmou.aicamera.probe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeMarkdownTest {
    @Test
    fun markdownContainsAllSectionsAndUnverifiedNoticeWhenNoRuntimeTests() {
        val md = testReport(runtimeTests = emptyList()).toMarkdown()
        for (heading in listOf(
            "## 1. 设备信息",
            "## 2. 摄像头清单（cameraInventory）",
            "## 3. 逻辑/物理摄像头映射（logicalPhysicalMapping）",
            "## 4. 能力评估（capabilityTests，仅基于公开 API 声明）",
            "## 5. 运行时测试（runtimeTests）",
            "## 6. 错误列表（errors）",
            "## 7. 限制与说明（limitations）",
            "## 8. 未验证声明",
        )) {
            assertTrue("missing heading: $heading", md.contains(heading))
        }
        assertTrue(md.contains("尚未执行任何运行时测试（未验证）"))
        assertTrue(md.contains("Camera ID `0`"))
        assertTrue(md.contains("| 2 | false |"))
        assertTrue(md.contains("not_reported"))
    }

    @Test
    fun markdownRendersRuntimeResultRequestStatusAndCaptureResult() {
        val md = testReport().toMarkdown()
        assertTrue(md.contains("manual_exposure"))
        assertTrue(md.contains("**success**"))
        assertTrue(md.contains("requestValues (仅成功设置的参数): android.sensor.sensitivity=200"))
        assertTrue(md.contains("requestStatus: android.sensor.sensitivity=applied"))
        assertTrue(md.contains("captureResult (实际返回):"))
        assertTrue(md.contains("CaptureResult via CameraCaptureSession.CaptureCallback.onCaptureCompleted"))
        assertTrue(md.contains("byteCount=12345"))
        assertTrue(md.contains("sha256=abc123"))
        assertTrue(md.contains("test note"))
    }

    @Test
    fun markdownDoesNotClaimVendorAlgorithms() {
        val md = testReport().toMarkdown()
        assertTrue(md.contains("不代表 vivo"))
        assertFalse(md.contains("已接入 vivo"))
    }

    @Test
    fun defaultLimitationsCoverPrivacyAndOfflineBoundaries() {
        val text = defaultLimitations().joinToString(" ")
        assertTrue(text.contains("未申请互联网权限"))
        assertTrue(text.contains("IMEI"))
        assertTrue(text.contains("connectedDebugAndroidTest"))
        assertTrue(text.contains("隐藏 API"))
        assertTrue(text.contains("MANUAL_SENSOR"))
    }
}
