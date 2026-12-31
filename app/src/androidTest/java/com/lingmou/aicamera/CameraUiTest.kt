package com.lingmou.aicamera

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.lingmou.aicamera.ai.AiStatus
import com.lingmou.aicamera.ai.AiViewState
import com.lingmou.aicamera.ai.NormalizedRect
import com.lingmou.aicamera.camera.CameraState
import com.lingmou.aicamera.camera.FocusUiState
import com.lingmou.aicamera.camera.LensFacing
import com.lingmou.aicamera.camera.PhysicalRouteResult
import com.lingmou.aicamera.camera.PhysicalRouteStatus
import com.lingmou.aicamera.camera.SizeI
import com.lingmou.aicamera.ui.camera.CameraDiagnosticsScreen
import com.lingmou.aicamera.ui.camera.CameraScreenContent
import com.lingmou.aicamera.ui.camera.CameraUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CameraUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun previewingState() = CameraUiState(
        state = CameraState.PREVIEWING,
        hasPermission = true,
        cameraId = "0",
        lensFacing = LensFacing.BACK,
        canSwitchCamera = true,
        previewSize = SizeI(2304, 1080),
        zoomRatio = 1f,
        zoomMinRatio = 0.67f,
        zoomMaxRatio = 10f,
        evIndex = 0,
        evMinIndex = -40,
        evMaxIndex = 40,
        evStep = 0.1f,
        evValue = 0f,
    )

    @Test
    fun permissionFlowShowsGrantAndSettingsActions() {
        var requested = 0
        var openedSettings = 0
        composeRule.setContent {
            CameraScreenContent(
                state = CameraUiState(state = CameraState.NO_PERMISSION, hasPermission = false),
                onRequestPermission = { requested++ },
                onOpenSettings = { openedSettings++ },
            )
        }
        composeRule.onNodeWithTag("permission-screen").assertIsDisplayed()
        composeRule.onNodeWithTag("grant-permission-button").performClick()
        composeRule.onNodeWithTag("open-settings-button").performClick()
        assertEquals(1, requested)
        assertEquals(1, openedSettings)
    }

    @Test
    fun previewingStateShowsPreviewAndCameraControlsWithoutDiagnostics() {
        composeRule.setContent {
            CameraScreenContent(
                state = previewingState().copy(
                    physicalCameraIds = listOf("2", "3", "4"),
                    physicalRouteResults = mapOf(
                        "2" to PhysicalRouteResult(
                            physicalCameraId = "2",
                            status = PhysicalRouteStatus.SUCCESS,
                            attempted = true,
                            sessionConfigured = true,
                            previewFrameObserved = true,
                            jpegCaptured = true,
                            jpegSaved = true,
                            physicalResultPresent = true,
                        ),
                    ),
                ),
                isPortrait = true,
            )
        }
        composeRule.onNodeWithTag("camera-screen").assertIsDisplayed()
        composeRule.onNodeWithTag("preview-container").assertIsDisplayed()
        composeRule.onNodeWithTag("camera-preview").assertIsDisplayed()
        composeRule.onNodeWithTag("shutter-button").assertIsDisplayed()
        composeRule.onNodeWithTag("switch-camera-button").assertIsDisplayed()
        composeRule.onNodeWithTag("zoom-slider").assertIsDisplayed()
        composeRule.onNodeWithTag("ev-slider").assertIsDisplayed()
        composeRule.onNodeWithTag("ai-status-panel").assertIsDisplayed()
        composeRule.onNodeWithText("当前场景：正在识别").assertIsDisplayed()
        composeRule.onNodeWithTag("ai-toggle-button").assertIsDisplayed()
        composeRule.onNodeWithTag("grid-toggle-button").assertIsDisplayed()
        composeRule.onNodeWithTag("composition-grid").assertDoesNotExist()
        composeRule.onNodeWithText("后摄").assertIsDisplayed()
        // F-04: no diagnostics controls/panel/raw fields in the normal shooting UI.
        composeRule.onNodeWithTag("physical-route-panel").assertDoesNotExist()
        composeRule.onNodeWithTag("physical-route-test-2").assertDoesNotExist()
        composeRule.onNodeWithText("诊断").assertDoesNotExist()
        composeRule.onNodeWithText("开发者诊断").assertDoesNotExist()
        composeRule.onNodeWithText("ID 0", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("physicalResult", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("session", substring = true).assertDoesNotExist()
    }


    @Test
    fun aiPanelShowsSceneAdviceOverlaysAndToggleCallbacks() {
        var aiToggles = 0
        var gridToggles = 0
        val state = previewingState().copy(
            aiGridEnabled = true,
            aiState = AiViewState(
                enabled = true,
                available = true,
                status = AiStatus.ACTIVE,
                sceneText = "人像",
                primaryAdvice = "主体较居中，可略向右调整",
                compositionAdvice = "主体较居中，可略向右调整",
                faces = listOf(NormalizedRect(0.2f, 0.2f, 0.4f, 0.5f)),
                horizonTiltDegrees = 3.2f,
            ),
        )
        composeRule.setContent {
            CameraScreenContent(
                state = state,
                onToggleAiAssist = { aiToggles++ },
                onToggleAiGrid = { gridToggles++ },
            )
        }
        composeRule.onNodeWithTag("ai-status-panel").assertIsDisplayed()
        composeRule.onNodeWithText("当前场景：人像").assertIsDisplayed()
        composeRule.onNodeWithText("构图建议：主体较居中，可略向右调整").assertIsDisplayed()
        composeRule.onNodeWithTag("composition-grid").assertIsDisplayed()
        composeRule.onNodeWithTag("ai-face-overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("ai-horizon-overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("ai-toggle-button").performClick()
        composeRule.onNodeWithTag("grid-toggle-button").performClick()
        assertEquals(1, aiToggles)
        assertEquals(1, gridToggles)
    }

    @Test
    fun aiUnavailableShowsFallbackMessageWithoutOverlays() {
        val state = previewingState().copy(
            aiState = AiViewState(
                enabled = true,
                available = false,
                status = AiStatus.UNAVAILABLE,
                sceneText = "AI 分析暂不可用",
                unavailableMessage = "AI 分析暂不可用，传统相机继续可用",
                faces = listOf(NormalizedRect(0.2f, 0.2f, 0.4f, 0.5f)),
                horizonTiltDegrees = 2f,
            ),
        )
        composeRule.setContent { CameraScreenContent(state = state) }
        composeRule.onNodeWithTag("ai-unavailable").assertIsDisplayed()
        composeRule.onNodeWithText("AI 分析暂不可用，传统相机继续可用").assertIsDisplayed()
        composeRule.onNodeWithTag("ai-face-overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("ai-horizon-overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("shutter-button").assertIsDisplayed()
    }

    @Test
    fun aiOffHidesAiPanelAndOverlaysWhileGridToggleStaysIndependent() {
        val state = previewingState().copy(
            aiGridEnabled = true,
            aiState = AiViewState(
                enabled = false,
                available = true,
                status = AiStatus.OFF,
                sceneText = "AI 辅助已关闭",
                faces = listOf(NormalizedRect(0.2f, 0.2f, 0.4f, 0.5f)),
                horizonTiltDegrees = 2f,
            ),
        )
        composeRule.setContent { CameraScreenContent(state = state) }
        composeRule.onNodeWithTag("ai-status-panel").assertDoesNotExist()
        composeRule.onNodeWithTag("ai-face-overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("ai-horizon-overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("composition-grid").assertIsDisplayed()
        composeRule.onNodeWithText("AI 辅助：关闭").assertIsDisplayed()
    }

    @Test
    fun shutterOnlyFiresWhenPreviewingAndNotCapturing() {
        var captures = 0
        var state by mutableStateOf(previewingState())
        composeRule.setContent {
            CameraScreenContent(
                state = state,
                onShutter = { captures++ },
            )
        }
        composeRule.onNodeWithTag("shutter-button").performClick()
        assertEquals(1, captures)

        state = state.copy(state = CameraState.CAPTURING)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("capturing-indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("shutter-button").assertIsNotEnabled()
        composeRule.onNodeWithTag("shutter-button").performClick()
        assertEquals("shutter must be ignored while capturing", 1, captures)

        state = state.copy(state = CameraState.PREVIEWING)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shutter-button").performClick()
        assertEquals(2, captures)
    }

    @Test
    fun switchCameraButtonInvokesCallbackAndUpdatesFacingLabel() {
        var switches = 0
        var state by mutableStateOf(previewingState())
        composeRule.setContent {
            CameraScreenContent(
                state = state,
                onSwitchCamera = { switches++ },
            )
        }
        composeRule.onNodeWithTag("switch-camera-button").performClick()
        assertEquals(1, switches)

        state = state.copy(lensFacing = LensFacing.FRONT)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("前摄").assertIsDisplayed()
    }

    @Test
    fun errorStateShowsMessageAndRetryAction() {
        var retries = 0
        composeRule.setContent {
            CameraScreenContent(
                state = CameraUiState(
                    state = CameraState.ERROR,
                    hasPermission = true,
                    errorMessage = "相机正被其他应用占用，请关闭其他相机应用后重试。",
                ),
                onRetry = { retries++ },
            )
        }
        composeRule.onNodeWithTag("error-card").assertIsDisplayed()
        composeRule.onNodeWithText("相机正被其他应用占用，请关闭其他相机应用后重试。").assertIsDisplayed()
        composeRule.onNodeWithTag("retry-button").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun previewComponentIsRemovedWhenLeavingPreviewState() {
        var state by mutableStateOf(previewingState())
        composeRule.setContent {
            CameraScreenContent(state = state)
        }
        composeRule.onNodeWithTag("camera-preview").assertIsDisplayed()

        state = state.copy(state = CameraState.ERROR, errorMessage = "相机不可用")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("camera-preview").assertDoesNotExist()
        composeRule.onNodeWithTag("preview-placeholder").assertIsDisplayed()
        composeRule.onNodeWithTag("error-card").assertIsDisplayed()
    }

    @Test
    fun focusIndicatorAndCaptureStatusAreRendered() {
        val state = previewingState().copy(
            state = CameraState.CAPTURING,
            focusState = FocusUiState.FOCUSING,
            focusPointX = 0.4f,
            focusPointY = 0.6f,
            lastCaptureMessage = "已保存到相册：IMG_LINGMOU_1.jpg",
            lastCaptureSuccess = true,
        )
        composeRule.setContent {
            CameraScreenContent(state = state)
        }
        composeRule.onNodeWithTag("capturing-indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("capture-message").assertIsDisplayed()
        composeRule.onNodeWithTag("focus-indicator").assertIsDisplayed()
    }

    @Test
    fun longPressOnAppTitleOpensIsolatedDiagnosticsEntry() {
        var opened = 0
        composeRule.setContent {
            CameraScreenContent(
                state = previewingState(),
                onOpenDiagnostics = { opened++ },
            )
        }
        composeRule.onNodeWithTag("app-title").performTouchInput {
            down(center)
            advanceEventTime(700L)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(1, opened)
    }

    @Test
    fun diagnosticsScreenDisplaysRouteDetailsAndRunsTests() {
        var testedId: String? = null
        var backCount = 0
        val state = previewingState().copy(
            physicalCameraIds = listOf("2", "3", "4"),
            physicalRouteResults = mapOf(
                "2" to PhysicalRouteResult(
                    physicalCameraId = "2",
                    status = PhysicalRouteStatus.SUCCESS,
                    attempted = true,
                    sessionConfigured = true,
                    previewFrameObserved = true,
                    jpegCaptured = true,
                    jpegSaved = true,
                    jpegWidth = 4096,
                    jpegHeight = 3072,
                    jpegBytes = 1000L,
                    savedPath = "/tmp/2.jpg",
                    physicalResultPresent = true,
                ),
                "3" to PhysicalRouteResult(
                    physicalCameraId = "3",
                    status = PhysicalRouteStatus.FAILED,
                    attempted = true,
                    failureStage = "session_configure",
                    failureType = "SessionConfigureFailed",
                    error = "session configure failed",
                ),
                "4" to PhysicalRouteResult("4"),
            ),
        )
        composeRule.setContent {
            CameraDiagnosticsScreen(
                state = state,
                onBack = { backCount++ },
                onTestPhysicalRoute = { testedId = it },
            )
        }
        composeRule.onNodeWithTag("diagnostics-screen").assertIsDisplayed()
        composeRule.onNodeWithTag("physical-route-panel").assertIsDisplayed()
        composeRule.onNodeWithTag("physical-route-result-2").assertIsDisplayed()
        composeRule.onNodeWithTag("physical-route-result-3").assertIsDisplayed()
        composeRule.onNodeWithTag("physical-route-result-4").assertIsDisplayed()
        composeRule.onNodeWithText("physicalResult", substring = true).assertExists()
        composeRule.onNodeWithTag("physical-route-test-3").performClick()
        assertEquals("3", testedId)
        composeRule.onNodeWithTag("diagnostics-back-button").performClick()
        assertEquals(1, backCount)
    }

    @Test
    fun diagnosticsScreenEmptyStateAndTestingIndicator() {
        val state = previewingState().copy(
            physicalRouteTesting = true,
            physicalCameraIds = emptyList(),
        )
        composeRule.setContent {
            CameraDiagnosticsScreen(
                state = state,
                onBack = {},
                onTestPhysicalRoute = {},
            )
        }
        composeRule.onNodeWithTag("physical-route-testing").assertIsDisplayed()
        composeRule.onNodeWithTag("no-physical-cameras").assertIsDisplayed()
    }
}
