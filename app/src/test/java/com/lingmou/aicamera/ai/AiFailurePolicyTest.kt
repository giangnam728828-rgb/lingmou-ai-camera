package com.lingmou.aicamera.ai

import com.lingmou.aicamera.camera.CameraEvent
import com.lingmou.aicamera.camera.CameraState
import com.lingmou.aicamera.camera.CameraStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiFailurePolicyTest {
    @Test
    fun singleFrameInferenceFailureDoesNotDisableAi() {
        val policy = AiFailurePolicy(AiFailurePolicyConfig(frameInferenceFailureThreshold = 3))
        assertFalse(policy.onFrameInferenceFailed())
        assertEquals(1, policy.consecutiveInferenceFailureCount())
        assertFalse(policy.onFrameInferenceFailed())
        // One good frame resets the consecutive counter.
        policy.onSuccess()
        assertEquals(0, policy.consecutiveInferenceFailureCount())
        assertFalse(policy.onFrameInferenceFailed())
    }

    @Test
    fun repeatedInferenceFailuresReachExplicitDegradeThreshold() {
        val policy = AiFailurePolicy(AiFailurePolicyConfig(frameInferenceFailureThreshold = 3))
        assertFalse(policy.onFrameInferenceFailed())
        assertFalse(policy.onFrameInferenceFailed())
        assertTrue(policy.onFrameInferenceFailed())
        policy.reset()
        assertFalse(policy.onFrameInferenceFailed())
    }

    @Test
    fun modelInitializationFailureDegradesImmediately() {
        val policy = AiFailurePolicy()
        assertTrue(policy.onModelInitFailed())
    }

    @Test
    fun frameInputFailuresAreFrameScopedUntilRepeated() {
        val policy = AiFailurePolicy(AiFailurePolicyConfig(frameInputFailureThreshold = 2))
        assertFalse(policy.onFrameInputFailed())
        policy.onSuccess()
        assertEquals(0, policy.consecutiveInputFailureCount())
        assertFalse(policy.onFrameInputFailed())
        assertTrue(policy.onFrameInputFailed())
    }

    @Test
    fun watchdogExpiryRequiresRepeatedPatternBeforeDegrade() {
        val policy = AiFailurePolicy(AiFailurePolicyConfig(watchdogExpiredThreshold = 3))
        assertFalse(policy.onWatchdogExpired())
        assertFalse(policy.onWatchdogExpired())
        assertTrue(policy.onWatchdogExpired())
    }

    @Test
    fun aiSessionFallbackKeepsTraditionalCaptureStateMachineUsable() {
        // Model failure produces an AI-only session plan; the Camera2 capture state machine is
        // independent and remains PREVIEWING -> CAPTURING -> PREVIEWING.
        val plan = AiSessionFallbackPolicy.onModelUnavailable(
            AiSessionFallbackPolicy.initial(aiEnabled = true, analysisSupported = true),
        )
        assertFalse(plan.includeAnalysis)
        assertFalse(plan.aiAvailable)
        assertEquals(AiSessionFallbackPolicy.REASON_MODEL_UNAVAILABLE, plan.fallbackReason)

        val machine = CameraStateMachine(CameraState.NO_PERMISSION)
        machine.onEvent(CameraEvent.PERMISSION_GRANTED)
        machine.onEvent(CameraEvent.OPEN_REQUESTED)
        machine.onEvent(CameraEvent.DEVICE_OPENED)
        machine.onEvent(CameraEvent.SESSION_CONFIGURED)
        assertEquals(CameraState.PREVIEWING, machine.state)
        machine.onEvent(CameraEvent.CAPTURE_REQUESTED)
        assertEquals(CameraState.CAPTURING, machine.state)
        machine.onEvent(CameraEvent.CAPTURE_FINISHED)
        assertEquals(CameraState.PREVIEWING, machine.state)
    }

    @Test
    fun userCanReEnableAiAfterFallbackAndSessionPlanRetriesWithAiOutput() {
        val degraded = AiSessionFallbackPolicy.onModelUnavailable(
            AiSessionFallbackPolicy.initial(aiEnabled = true, analysisSupported = true),
        )
        val disabled = AiSessionFallbackPolicy.onUserDisable(degraded)
        assertFalse(disabled.includeAnalysis)
        val reEnabled = AiSessionFallbackPolicy.onUserEnable(analysisSupported = true)
        assertTrue(reEnabled.includeAnalysis)
        assertTrue(reEnabled.aiAvailable)
    }
}
