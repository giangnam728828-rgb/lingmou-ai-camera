# P4-AUDIT-FIX-001 交付报告｜ML Kit 异步图像生命周期与故障分类修复

- 项目：灵眸相机 LINGMOU AI CAMERA
- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- 分支：`feat/p4-ai-assist-001`（直接追加修复提交；不改堆叠 PR 目标）
- 修复前基线 HEAD：`76e1b1b91d0ffb1005fe57931793bf85e511f433`
- 修复代码提交：`89e329d861b3208da47706ab073497efd0f02ce1`（`fix(p4): chain mlkit tasks asynchronously and classify frame vs model failures`）
- 本交付报告提交：提交后即为 PR #4 当前 P4 分支最新 HEAD（最终 SHA 以 PR #4 页面/本报告提交记录为准）
- PR #4：https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/4（**OPEN、未合并**，base `feat/p3-camera2-engine`）
- `main`：`dacaeb1b11b67cd845f216f793a02aa9b20a23be`（未修改）
- P2 / PR #2：未修改；PR #3：未合并

## 1. F-P4-01｜异步 Task 链与 Media.Image 生命周期

### 1.1 修复前问题

- `MlKitAiAssistant.analyze()` 使用 `Tasks.await(..., 4000ms)`：等待超时只中断调用线程，不能终止 ML Kit Task；外层 `finally` 会关闭 `Image`，导致 ML Kit 可能仍持有该帧。
- 所有 ML Kit process 异常均被包装为 `AiModelUnavailableException`，单帧异常也可能触发 AI 降级。
- 引擎在 AI 线程 `finally` 中关闭 `Image`，与异步 Task 完成时机不同步。

### 1.2 修复后设计

新增纯逻辑异步生命周期模块（不依赖 Android 可实例化对象，可 JVM 单测）：

| 文件 | 职责 |
|---|---|
| `ai/AiFrameJob.kt` | 拥有一帧的 `media.Image` + `FramePermit`；`finish()` 通过 `AtomicBoolean` 保证**资源恰好关闭一次、Permit 恰好释放一次**；可附带 releaseAction（用于延迟关闭 AI `ImageReader`） |
| `ai/AiTaskChainRunner.kt` | ML Kit 风格 `Task` 串行链：标签 Task 成功后才启动人脸 Task；底层 Task **实际成功/失败/取消**后才释放资源；保留 4 秒结果 watchdog，但 watchdog 过期**不关闭 Image**，只把结果标记 expired 并通知引擎 |
| `ai/AiFrameHandoff.kt` | AI Executor 提交封装；`RejectedExecutionException` 或其他提交异常时立即关闭 `Image` 并释放 Permit，不会永久占用单帧在途状态 |
| `ai/AiFailure.kt` | 故障分类与重复失败策略（见第 2 节） |

`MlKitAiAssistant` 改造：

1. `prepareFrame()` 在 `Image` 仍打开时创建 `InputImage.fromMediaImage(image, rotationDegrees)`（旋转角度仍正确传递）并抽取小尺寸亮度网格；InputImage 创建或 luma 提取失败归类为**单帧输入错误**。
2. `analyzeAsync()` 使用同一帧的 `InputImage`：
   - 先启动图像标签 Task；
   - 标签 Task 成功后（由 `AiTaskChainRunner` 的 `onTaskSuccess` 推进）才启动人脸检测 Task；
   - 人脸 Task 成功后组装 `MlKitFrameRaw` 并回调；
   - 标签或人脸 Task 失败/取消时，没有后续任务则直接释放 `Image`；
   - 底层 Task 完成前，watchdog 不释放 `Image`；watchdog 过期后底层任务继续安全完成并释放。
3. 移除 `Tasks.await`；不再把“UI 超时”当作“任务取消”，也不把未完成 Task 提前关闭。

`Camera2Engine` 改造：

- `onAnalysisImageAvailable()`：acquire 后先做能力/generation 检查；检查通过才创建 `AiFrameJob` 并移交所有权。
- 过期 generation：worker 直接 `job.finish(false, null, false)`——不更新 UI，但 Image 与 Permit 必然释放。
- `AiFrameHandoff.trySubmit(aiExecutor, job)`：AI Executor 拒绝任务时关闭 `Image` 并释放 Permit。
- 引擎不再在外层 finally 关闭已移交的 `Image`；仅在创建 job 之前的早退路径使用 `AiResourceGuard` 关闭。
- Session/重建时的在途任务：
  - `closeSessionAndReader()` 递增 AI generation，使旧结果不再更新 UI；
  - 若有 ML Kit Task 仍在读已 acquire 的 `Image`，AI `ImageReader` 不立即 close，而是记录为 `deferredAiReaderClose`；
  - `AiFrameJob.releaseAction` 会在底层任务实际结束后关闭该 reader，避免 ImageReader / Image / 模型任务生命周期冲突；
  - 无在途任务时立即关闭 reader。
- 重复完成/回调：`AiFrameJob.finish` 与 chain 状态机 `state.finished` 双重防护；测试中人为让 Task 重复通知也只关闭一次。
- 引擎 close / AI Executor shutdown：`close()` 在关闭引擎线程后排队 `aiAssistant.close()`；若提交被拒绝，`AiFrameHandoff` 已释放当前帧资源。

### 1.3 F-P4-02｜故障分类

新增异常类型：

- `AiModelInitException : AiModelUnavailableException`：模型初始化失败 → **立即标记 AI 不可用**，走既有 preview + JPEG 降级。
- `AiFrameInputException`：`InputImage` 创建失败、亮度抽取失败等单帧输入错误 → **仅丢弃当前帧**。
- `AiFrameInferenceException`：标签/人脸单帧推理失败 → **保留 AI 模型与 Session**。
- `AiTaskCanceledException`：底层 Task 被取消 → 作为单帧推理失败处理。

新增 `AiFailurePolicy`（阈值可配置）：

| 事件 | 单次结果 | 降级条件 |
|---|---|---|
| `onModelInitFailed()` | 立即降级 | 无需重复 |
| `onFrameInputFailed()` | 不降级 | 连续 ≥ `frameInputFailureThreshold`（默认 3） |
| `onFrameInferenceFailed()` | 不降级 | 连续 ≥ `frameInferenceFailureThreshold`（默认 3） |
| `onWatchdogExpired()` | 不降级 | 连续 ≥ `watchdogExpiredThreshold`（默认 3） |
| `onSuccess()` | 重置连续计数 | — |

引擎行为：

- 单帧推理失败/取消/输入错误不更新 AI UI 状态，不关闭模型，不重建 Session；传统相机保持可用。
- 达到重复阈值或初始化失败时调用 `onAiModelUnavailable()`：AI plan 进入 fallback、generation 递增、UI 显示“AI 分析暂不可用，传统相机继续可用”，并重建 preview + JPEG Session；成功帧会重置连续失败计数。
- 过期 generation 的结果不更新 UI，但底层资源释放不受影响。

## 2. 修改文件清单（相对 76e1b1b）

新增：

- `app/src/main/java/com/lingmou/aicamera/ai/AiFailure.kt`
- `app/src/main/java/com/lingmou/aicamera/ai/AiFrameJob.kt`
- `app/src/main/java/com/lingmou/aicamera/ai/AiTaskChainRunner.kt`
- `app/src/test/java/com/lingmou/aicamera/ai/AiAsyncLifecycleTest.kt`（11 条）
- `app/src/test/java/com/lingmou/aicamera/ai/AiFailurePolicyTest.kt`（7 条）
- `app/src/test/java/com/lingmou/aicamera/ai/FakeTask.java`（Task 测试替身）
- `docs/reports/P4-AUDIT-FIX-001-delivery-report.md`

修改：

- `app/src/main/java/com/lingmou/aicamera/ai/MlKitAiAssistant.kt`：移除 `Tasks.await`，改为 `prepareFrame` + `analyzeAsync` Task 链；异常分类
- `app/src/main/java/com/lingmou/aicamera/camera/Camera2Engine.kt`：`AiFrameJob` 所有权、异步链接入、watchdog/失败策略、executor 拒绝、AI reader 延迟关闭

未修改：bundled ML Kit 依赖、Manifest 权限、Camera2 架构、YUV ≤2 FPS / 单帧在途 / `acquireLatestImage()`、AI 开关行为、JPEG 拍照路径、`main`、P2/PR #2、PR #3。

## 3. 测试结果

测试总数：**136**；通过：**136**；失败：**0**；跳过：**0**（新增 18 条）。

| 测试类 | 数量 | 结果 |
|---|---:|---|
| AiAsyncLifecycleTest（新增） | 11 | 通过 |
| AiFailurePolicyTest（新增） | 7 | 通过 |
| AiPipelineTest | 6 | 通过 |
| SceneLabelMapperTest | 3 | 通过 |
| SceneConfidenceEvaluatorTest | 4 | 通过 |
| LightAnalyzerTest | 5 | 通过 |
| CompositionAdvisorTest | 4 | 通过 |
| HorizonAnalyzerTest | 3 | 通过 |
| FaceOverlayMapperTest | 5 | 通过 |
| LumaExtractorTest | 3 | 通过 |
| AiAnalysisSizeSelectorTest | 2 | 通过 |
| PreviewTransformTest | 21 | 通过 |
| CameraAfTrackerTest | 10 | 通过 |
| CameraCatalogTest | 6 | 通过 |
| CameraControlMathTest | 5 | 通过 |
| CameraSizeSelectorTest | 6 | 通过 |
| CameraStateMachineTest | 6 | 通过 |
| PhysicalRouteTest | 7 | 通过 |
| ResourceRaceGuardTest | 4 | 通过 |
| TouchFocusMapperTest | 7 | 通过 |
| PhotoSaverTest | 10 | 通过 |
| ProjectIdentityTest | 1 | 通过 |
| **合计** | **136** | **136 通过 / 0 失败** |

新增异步生命周期测试与任务要求对应：

| 要求 | 测试 |
|---|---|
| 标签成功 → 人脸成功 → Image 关闭一次 | `labelSuccessThenFaceSuccessClosesImageExactlyOnce` |
| 标签失败 → Image 关闭一次，不启动人脸 | `labelFailureClosesImageAndDoesNotStartFaceTask` |
| watchdog 过期但底层未完成 → 不提前关闭 Image | `watchdogExpiryDoesNotCloseImageBeforeUnderlyingTaskFinishes` |
| watchdog 过期后底层任务完成/失败 → 仍释放 Image | 上条 + `underlyingTaskFailureAfterWatchdogStillReleasesResource` |
| 人脸失败 → Image 仍正确关闭 | `faceFailureAfterLabelSuccessStillClosesImage` |
| 重复完成回调不重复关闭 / 释放 Permit | `duplicateTaskCallbacksDoNotDoubleCloseResourceOrDoubleReleasePermit`、`jobFinishIsExactlyOnceUnderRacingOrDuplicateCalls`、`releaseActionRunsOnlyWithFirstFinish` |
| Task 取消 → 关闭一次 | `canceledTaskClosesImageExactlyOnce` |
| generation 过期不更新 UI 但释放资源 | `staleGenerationStillReleasesResourceEvenThoughEngineWouldIgnoreUiUpdate` |
| Executor 拒绝任务 → Image 关闭且 FrameGate 不 busy | `executorRejectionClosesImageAndReleasesFrameGateBusyState` |
| 单帧推理异常不永久 unavailable | `singleFrameInferenceFailureDoesNotDisableAi`、`repeatedInferenceFailuresReachExplicitDegradeThreshold` |
| 初始化失败触发 preview + JPEG 降级 | `modelInitializationFailureDegradesImmediately` |
| AI Session 降级后传统拍照状态机仍可用 | `aiSessionFallbackKeepsTraditionalCaptureStateMachineUsable`、`userCanReEnableAiAfterFallbackAndSessionPlanRetriesWithAiOutput` |

测试替身说明：`FakeTask.java` 手工实现 Google `Task` 抽象类（含 Executor/Activity 重载），可控制完成、失败、取消与重复通知；watchdog 使用 `ManualWatchdog` 手动触发。`AiResourceGuard` 原同步测试保留，但不作为异步生命周期证据。

### Android 仪器测试

- 17 条仪器测试（CameraUiTest 13、MainActivityTest 1、PreviewTransformInstrumentedTest 3）**已编译、未执行**；`connectedDebugAndroidTest` 未运行。

## 4. Gradle / Lint / CI / Secret Scan

```bash
ANDROID_HOME=/opt/android-sdk ./gradlew :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleDebugAndroidTest --continue --stacktrace --no-daemon
git diff --check
```

- 本地：`BUILD SUCCESSFUL`（81 actionable tasks）；JVM 136/136；Lint **0 errors, 3 warnings**；Debug 与 AndroidTest APK 构建成功；`git diff --check` 通过。
- CI（代码提交 `89e329d`）：Android CI **`52944830545` success**；Secret Scan **`52944830620` success**；CI JVM 136/136；CI Lint **0 errors, 28 warnings**。
- 本报告文档提交后另触发 push CI/Secret Scan，结果见 PR #4 checks 与后续审计记录。

## 5. APK 与下载

Artifact 来自 run `52944830545`（保留至 2027-01-14 10:07:25 UTC）：

| Artifact | ID | 压缩包大小 | 到期（UTC） |
|---|---|---|---|
| `lingmou-debug-apks` | `18322051526` | 49,865,014 字节 | 2027-01-14 10:07:25 |
| `test-lint-reports` | `18321307065` | 81,663 字节 | 2027-01-14 10:07:29 |

- 下载：`gh run download 52944830545 -n lingmou-debug-apks`；运行页：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52944830545
- `app-debug.apk`：**112,616,329 字节**，SHA-256 **`851a6bfcf4eda84db4670bc8b8238717fd17c5cec5620091f3e90d0dd10c9b8f`**
- `app-debug-androidTest.apk`：2,176,168 字节，SHA-256 `632f36d610b4de56469df0a0e642c521974a388009350f86088f8cdac99e1027`
- zip SHA-256：`lingmou-debug-apks` = `095c862669d15dc762543fb1e55dc29fc8ecdd64294c8833bdce2bded1cd7632`；`test-lint-reports` = `09fa57190269676d3943c022c97ca61770c403e199074595a603a5e4ac6bcd1a`
- `aapt2`：包名 `com.lingmou.aicamera`、权限仅 `CAMERA`（+系统自动生成的动态接收器权限）；无 `INTERNET` / `ACCESS_NETWORK_STATE` / 存储权限；native-code 四 ABI。

## 6. 资源生命周期修复说明

- `media.Image` 所有权从“AI worker finally 关闭”迁移到 `AiFrameJob` 原子完成点：底层标签/人脸 Task 链实际成功、失败或取消后释放；watchdog、UI 过期、generation 过期只影响结果，不影响释放。
- 标签 Task 成功前不启动人脸 Task；标签失败/取消时无后续任务也释放资源。
- watchdog 仍为 4 秒（未简单移除），但只标记结果 expired；底层任务最终完成时回调仍会执行并释放资源。
- 重复回调、generation 过期、Executor 拒绝、Session 重建/关闭均有专门路径；AI `ImageReader` 若有在途 ML Kit 任务则延迟到任务结束后关闭，避免与 `Image` 释放竞争。
- AI Executor 拒绝时通过 `AiFrameHandoff` 关闭 Image 并 `gate.complete(permit)`，单帧在途状态不会永久占用。

## 7. 兼容与隐私约束确认

- bundled ML Kit 模型依赖未改变；本地离线处理未改变。
- 最终 APK 权限仍无 `INTERNET` / `ACCESS_NETWORK_STATE`；无上传、无身份识别/情绪推断。
- Camera2 + Compose 架构未变；未引入 CameraX、隐藏 API、厂商私有接口。
- YUV ≤2 FPS、单帧在途、`acquireLatestImage()` 保持；AI 关闭后停止推理并重配 Session。
- 未自动修改 ISO、快门、EV、Zoom、AF、AE；未自动拍照。

## 8. 真机与遗留风险

- **真机测试：`NOT_TESTED`**（未连接 vivo X300 Pro）；异步生命周期修复无设备端验证，不得宣称真机通过。
- 遗留风险：
  1. ML Kit Task 若极端卡死，watchdog 只标记结果过期并按重复阈值降级，但底层任务与延迟关闭的 AI reader 只能在任务最终结束时释放；无法在不违反“不得提前关闭仍被使用的 Image”的前提下强制终止。
  2. 真机上的 Task 完成顺序、取消行为、vivo HAL 对三输出 Session 的表现仍需实测；`connectedDebugAndroidTest` 未执行。
  3. 连续失败阈值（默认 3）与 4 秒 watchdog 阈值未在真机校准。
  4. Session 重建时延迟关闭 AI reader 期间，该 reader 虽不再接收新帧（listener 已移除、generation 已失效），但会短暂持有原生资源。
- PR #4 保持 **OPEN、未合并**；最终验收由主管 AI 独立审计与用户真机验证决定。
