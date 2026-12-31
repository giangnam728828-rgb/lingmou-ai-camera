package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPipelineTest {
    @Test
    fun gateEnforcesSingleFlightAndTwoFpsThrottle() {
        var now = 1_000_000_000L
        val gate = AiFrameGate(minIntervalNanos = 500_000_000L, clock = { now })
        val gen = gate.newGeneration()
        val first = gate.tryAcquire(gen)
        assertNotNull(first)
        assertTrue(gate.busy())
        // Busy: a second frame while inference is in flight is dropped.
        assertNull(gate.tryAcquire(gen))
        gate.complete(first!!)
        assertFalse(gate.busy())
        // Throttle: 100ms later is below 500ms start-to-start interval.
        now += 100_000_000L
        assertNull(gate.tryAcquire(gen))
        // Exactly at 500ms accepted.
        now += 400_000_000L
        val second = gate.tryAcquire(gen)
        assertNotNull(second)
        gate.complete(second!!)
    }

    @Test
    fun generationTokenDropsStaleFramesAndAllowsFreshGeneration() {
        var now = 100L
        val gate = AiFrameGate(minIntervalNanos = 500L, clock = { now })
        val gen1 = gate.newGeneration()
        val oldPermit = gate.tryAcquire(gen1)!!
        val gen2 = gate.newGeneration()
        assertTrue(gen2 != gen1)
        assertFalse(gate.isCurrent(gen1))
        assertTrue(gate.isCurrent(gen2))
        // Old generation frame is rejected even after old inference completes.
        gate.complete(oldPermit)
        assertNull(gate.tryAcquire(gen1, nowNanos = 10_000L))
        // Fresh generation resets throttle and can start immediately.
        val fresh = gate.tryAcquire(gen2, nowNanos = 100L)
        assertNotNull(fresh)
        gate.complete(fresh!!)
    }

    @Test
    fun sessionFallbackDropsAiOutputAndNeverLoops() {
        val initial = AiSessionFallbackPolicy.initial(aiEnabled = true, analysisSupported = true)
        assertTrue(initial.includeAnalysis)
        assertTrue(initial.aiAvailable)
        assertNull(initial.fallbackReason)

        val failed = AiSessionFallbackPolicy.onSessionConfigureFailed(initial)
        assertFalse(failed.includeAnalysis)
        assertFalse(failed.aiAvailable)
        assertEquals(AiSessionFallbackPolicy.REASON_SESSION_CONFIGURE_FAILED, failed.fallbackReason)

        // Applying failure again remains a traditional preview+JPEG plan (no AI retry loop).
        val again = AiSessionFallbackPolicy.onSessionConfigureFailed(failed)
        assertFalse(again.includeAnalysis)
        assertEquals(failed.fallbackReason, again.fallbackReason)

        val outputFail = AiSessionFallbackPolicy.onAnalysisOutputFailed(initial)
        assertFalse(outputFail.includeAnalysis)
        assertFalse(outputFail.aiAvailable)
        assertEquals(AiSessionFallbackPolicy.REASON_ANALYSIS_OUTPUT_FAILED, outputFail.fallbackReason)

        val modelFail = AiSessionFallbackPolicy.onModelUnavailable(initial)
        assertFalse(modelFail.includeAnalysis)
        assertFalse(modelFail.aiAvailable)
        assertEquals(AiSessionFallbackPolicy.REASON_MODEL_UNAVAILABLE, modelFail.fallbackReason)

        val unsupported = AiSessionFallbackPolicy.initial(aiEnabled = true, analysisSupported = false)
        assertFalse(unsupported.includeAnalysis)
        assertFalse(unsupported.aiAvailable)
        assertEquals(AiSessionFallbackPolicy.REASON_UNSUPPORTED, unsupported.fallbackReason)

        val disabled = AiSessionFallbackPolicy.initial(aiEnabled = false, analysisSupported = true)
        assertFalse(disabled.includeAnalysis)
        assertTrue(disabled.aiAvailable)
        assertFalse(AiSessionFallbackPolicy.onUserDisable(initial).includeAnalysis)
        // Explicit re-enable clears fallback and retries if hardware supports YUV analysis.
        val reenabled = AiSessionFallbackPolicy.onUserEnable(analysisSupported = true)
        assertTrue(reenabled.includeAnalysis)
        assertTrue(reenabled.aiAvailable)
        assertNull(reenabled.fallbackReason)
    }

    @Test
    fun uiReducerHandlesToggleAvailabilityAndAnalysisResults() {
        val initial = AiUiReducer.initial(true)
        assertTrue(initial.enabled)
        assertEquals(AiStatus.STARTING, initial.status)
        assertEquals("正在识别", initial.sceneText)

        val off = AiUiReducer.onToggle(initial, enabled = false, analysisSupported = true)
        assertFalse(off.enabled)
        assertEquals(AiStatus.OFF, off.status)
        assertEquals("AI 辅助已关闭", off.sceneText)

        val unsupported = AiUiReducer.onToggle(initial, enabled = true, analysisSupported = false)
        assertFalse(unsupported.available)
        assertEquals(AiStatus.UNAVAILABLE, unsupported.status)
        assertEquals(AiUiReducer.UNAVAILABLE_TEXT, unsupported.unavailableMessage)

        val fallback = AiUiReducer.onSessionFallback(initial)
        assertFalse(fallback.available)
        assertEquals(AiStatus.UNAVAILABLE, fallback.status)
        assertEquals(AiUiReducer.UNAVAILABLE_TEXT, fallback.unavailableMessage)

        val frame = sampleFrame(
            scene = SceneState(SceneCategory.PORTRAIT, 0.9f, SceneStatus.STABLE),
            faces = listOf(NormalizedRect(0.2f, 0.2f, 0.4f, 0.5f)),
            composition = CompositionAdvice("TOO_CENTERED", "主体较居中，可略向右调整"),
            light = LightAnalysis(
                sampleMetrics(),
                listOf(LightAdvice(LightAdviceCode.GOOD, "当前光线条件较好", 0)),
            ),
            horizonAdvice = null,
        )
        val analyzed = AiUiReducer.onAnalysis(initial, frame)
        assertEquals(AiStatus.ACTIVE, analyzed.status)
        assertEquals("人像", analyzed.sceneText)
        assertEquals("主体较居中，可略向右调整", analyzed.primaryAdvice)
        assertEquals(1, analyzed.faces.size)
        assertNull(analyzed.horizonTiltDegrees)

        // Disabled or unavailable AI ignores frame results.
        assertEquals(off, AiUiReducer.onAnalysis(off, frame))
        assertEquals(fallback, AiUiReducer.onAnalysis(fallback, frame))

        // Uncertain scene remains ANALYZING with "正在识别", and light backlight becomes primary
        // when no composition advice exists.
        val lightOnly = sampleFrame(
            scene = SceneState(null, 0f, SceneStatus.INITIALIZING),
            faces = emptyList(),
            composition = null,
            light = LightAnalysis(
                sampleMetrics(),
                listOf(LightAdvice(LightAdviceCode.BACKLIGHT, "背景较亮，可能存在逆光", 3)),
            ),
            horizonAdvice = null,
        )
        val analyzing = AiUiReducer.onAnalysis(initial, lightOnly)
        assertEquals(AiStatus.ANALYZING, analyzing.status)
        assertEquals("正在识别", analyzing.sceneText)
        assertTrue(analyzing.primaryAdvice!!.contains("逆光"))
    }

    @Test
    fun resourceGuardClosesOnSuccessFailureAndSwallowsCloseErrors() {
        var closed = 0
        val normal = object : AutoCloseable {
            override fun close() { closed++ }
        }
        val value = AiResourceGuard.use(normal) { 42 }
        assertEquals(42, value)
        assertEquals(1, closed)

        var closedOnError = 0
        val failing = object : AutoCloseable {
            override fun close() { closedOnError++ }
        }
        var caught = false
        try {
            AiResourceGuard.use(failing) { throw IllegalStateException("boom") }
        } catch (_: IllegalStateException) {
            caught = true
        }
        assertTrue(caught)
        assertEquals(1, closedOnError)

        val badClose = object : AutoCloseable {
            override fun close() { throw RuntimeException("close failed") }
        }
        assertEquals(7, AiResourceGuard.use(badClose) { 7 })
    }

    @Test
    fun runnerCombinesSceneLightFacesHorizonAndResetsDebounce() {
        val runner = AiAnalysisRunner(
            sceneEvaluator = SceneConfidenceEvaluator(SceneEvaluatorConfig(requiredStableFrames = 1)),
        )
        val luma = LumaFrame.fromInts(60, 80, IntArray(60 * 80) { 120 })
        val ctx = AiFrameContext(
            viewWidth = 1080,
            viewHeight = 1920,
            analysisWidth = 640,
            analysisHeight = 480,
            sensorOrientation = 90,
            displayRotationDegrees = 0,
            frontFacing = false,
        )
        val result = runner.analyze(
            labels = listOf(RawLabel("Landscape", 0.9f), RawLabel("Mountain", 0.8f)),
            facesSource = emptyList(),
            lumaSource = luma,
            sourceWidth = 60,
            sourceHeight = 80,
            context = ctx,
        )
        assertEquals(SceneCategory.LANDSCAPE, result.scene.category)
        assertNotNull(result.light)
        assertNotNull(result.horizon)
        assertTrue(result.faces.isEmpty())
    }

    private fun sampleMetrics() = LightMetrics(
        mean = 120f, median = 120f, contrast = 40f, stdDev = 30f,
        darkFraction = 0.1f, highlightFraction = 0.05f,
        topMean = 120f, bottomMean = 120f, leftMean = 120f, rightMean = 120f,
        centerMean = 120f, edgeMean = 120f, faceMean = null, backgroundMean = null,
    )

    private fun sampleFrame(
        scene: SceneState,
        faces: List<NormalizedRect>,
        composition: CompositionAdvice?,
        light: LightAnalysis,
        horizonAdvice: HorizonAdvice?,
    ) = FrameAnalysis(
        scene = scene,
        light = light,
        composition = composition,
        saliency = null,
        horizon = HorizonEstimate(0f, 0f, false),
        horizonAdvice = horizonAdvice,
        faces = faces,
    )
}
