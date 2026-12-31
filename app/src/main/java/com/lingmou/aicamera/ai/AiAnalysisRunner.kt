package com.lingmou.aicamera.ai

data class AiFrameContext(
    val viewWidth: Int,
    val viewHeight: Int,
    val analysisWidth: Int,
    val analysisHeight: Int,
    val sensorOrientation: Int,
    val displayRotationDegrees: Int,
    val frontFacing: Boolean,
)

/**
 * Pure per-frame AI aggregation: scene mapping/debounce, face box mapping to view coordinates,
 * luma-based view-oriented light/saliency/horizon analysis and composition guidance.
 */
class AiAnalysisRunner(
    private val sceneEvaluator: SceneConfidenceEvaluator = SceneConfidenceEvaluator(),
    private val lightConfig: LightConfig = LightConfig.DEFAULT,
    private val compositionConfig: CompositionConfig = CompositionConfig.DEFAULT,
    private val horizonConfig: HorizonConfig = HorizonConfig.DEFAULT,
) {
    fun reset() = sceneEvaluator.reset()

    fun analyze(
        labels: List<RawLabel>,
        facesSource: List<NormalizedRect>,
        lumaSource: LumaFrame,
        sourceWidth: Int,
        sourceHeight: Int,
        context: AiFrameContext,
    ): FrameAnalysis {
        val facesView = FaceOverlayMapper.mapSourceFacesToView(
            faces = facesSource,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            viewWidth = context.viewWidth,
            viewHeight = context.viewHeight,
            displayRotationDegrees = context.displayRotationDegrees,
            frontFacing = context.frontFacing,
        )
        val lumaView = LumaViewTransformer.toViewOrientation(
            source = lumaSource,
            frontFacing = context.frontFacing,
            displayRotationDegrees = context.displayRotationDegrees,
            viewWidth = context.viewWidth,
            viewHeight = context.viewHeight,
        ) ?: lumaSource

        val sceneScores = SceneLabelMapper.map(labels)
        val scene = sceneEvaluator.evaluate(sceneScores, facesSource.size)
        val light = LightAnalyzer.analyze(lumaView, facesView, lightConfig)
        val saliency = SaliencyAnalyzer.analyze(lumaView)
        val composition = if (facesView.isNotEmpty()) {
            PortraitCompositionAnalyzer.analyze(facesView, compositionConfig)
        } else {
            NonPortraitCompositionAdvisor.analyze(saliency, compositionConfig)
        }
        val horizon = HorizonAnalyzer.analyze(lumaView, horizonConfig)
        val horizonAdvice = HorizonAdvisor.advise(scene.category, horizon, horizonConfig)
        return FrameAnalysis(
            scene = scene,
            light = light,
            composition = composition,
            saliency = saliency,
            horizon = horizon,
            horizonAdvice = horizonAdvice,
            faces = facesView,
        )
    }
}
