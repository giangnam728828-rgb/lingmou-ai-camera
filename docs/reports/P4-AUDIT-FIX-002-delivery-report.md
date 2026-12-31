# P4-AUDIT-FIX-002 交付报告｜AI Reader 生命周期、Watchdog 计数与模型关闭协调

- 项目：灵眸相机 LINGMOU AI CAMERA
- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- 分支：`feat/p4-ai-assist-001`（在当前 P4 分支追加修复，未新建阶段分支）
- 修复前基线 HEAD：`eb8aa0fb17d0860709939266d024f1e676e915c5`
- 修复代码提交：`6e9a2f524dbbd2ace349a00cffa9b6e0d4c1f207`（`fix(p4): coordinate ai reader lifetime, watchdog stats and model client close`）
- 当前 P4 HEAD：以 PR #4 当前 head 为准；本交付报告提交后即为最新 P4 HEAD，最终 SHA 见 PR #4 与本报告提交记录
- PR #4：https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/4（**OPEN、未合并**，base `feat/p3-camera2-engine`）
- `main`：`dacaeb1b11b67cd845f216f793a02aa9b20a23be`（未修改）
- P2 / PR #2：未修改；PR #3：未合并

## 1. F-P4-03｜AI Reader 生命周期与 Reader Lease

### 1.1 修复前问题

- 每帧完成都会调用 `releaseDeferredAiReader(readerForJob)`，该方法不判断 Reader 是否真的处于 deferred-close 状态就执行 `reader.close()`，可能关闭当前 Session 正在使用的 AI Reader。
- `deferredAiReaderClose` 只能保存一个 Reader；连续 Session 重建会覆盖仍未释放的旧 Reader。
- 状态判断与关闭动作耦合，缺乏可纯 JVM 测试的生命周期状态机。

### 1.2 修复设计

新增 `ai/AiReaderRegistry.kt`：

- `AiReaderRegistry<T : AutoCloseable>` 使用 `IdentityHashMap` 按 **对象身份** 管理 Reader，不使用值相等。
- Reader 状态：`ACTIVE`（当前 Session 可用）、`DEFERRED`（Session 已重建/关闭但仍有 ML Kit Task 持有该 Reader 的 Image）、`CLOSED`。
- 生命周期操作：
  - `register(reader, detach)`：新 AI Reader 注册；`detach` 只在真正 close 时执行一次。
  - `beginFrame(reader)`：给当前帧对 Reader 加计数租约；仅 ACTIVE Reader 可开始新帧。
  - `finishFrame(reader)`：帧真正进入终态后释放租约；ACTIVE Reader 返回 `KEEP_OPEN`；DEFERRED Reader 最后一个租约释放时返回 `CLOSED` 并执行一次 close；未知 Reader 返回 `UNKNOWN_KEEP_OPEN`，不关闭。
  - `deactivate(reader)`：Session 重建/关闭时状态转移；无在途帧立即 close，有在途帧转为 DEFERRED。
  - `deferredReaders()` / `closeAllDeferred()`：支持多个 deferred Reader；`closeAllDeferred()` 只关闭当前无在途帧的 deferred Reader。
- `AiReaderLease.closeOnce()`：detach + `reader.close()` 由 `AtomicBoolean` 保证恰好一次；close 异常被抑制且状态仍进入 CLOSED。

`Camera2Engine` 集成：

- 创建 AI Reader 时注册到 registry，并注入 listener detach 回调。
- 帧的 `AiFrameJob.releaseAction` 改为 `finishAiReaderAfterFrame(reader)`：
  - 正常路径 `cameraThread.post { registry.finishFrame(reader) }`，状态修改与 close 回到 CameraThread 串行执行；
  - 若引擎已关闭、`cameraThread.post` 返回 false，则直接调用 registry fallback，仍保证 Reader 不泄漏；
  - 普通 ACTIVE 帧完成后只关闭 Image、释放 FramePermit 和帧租约，**不关闭当前 Reader**。
- `closeSessionAndReader()` 递增 generation 后调用 `registry.deactivate(oldReader)`：无在途任务立即关闭；有 ML Kit Task 仍在读已 acquire 的 Image 时转为 DEFERRED，等最后一个关联帧终态后由 releaseAction 关闭。
- 连续 Session 重建不再覆盖 deferred Reader；旧 Reader 的 releaseAction 只按其自身对象身份关闭旧 Reader，不能影响新 Session Reader。
- 新 AI Reader 创建后立即注册为新 ACTIVE Reader，可正常 beginFrame / finishFrame。

## 2. F-P4-04｜Watchdog 失败计数

### 2.1 修复前问题

`onCompleted` 无条件调用 `aiFailurePolicy.onSuccess()`，watchdog 已过期但底层 Task 最终成功的结果会清空连续超时计数，使 3 次超时降级阈值失效；过期失败还可能被再次计入推理失败。

### 2.2 修复设计

新增 `ai/AiFrameFailureLedger.kt`，将统计与 generation / expired 绑定：

- `onWatchdogExpired(frameGeneration)`：
  - generation 已失效 → 不计数；
  - generation 当前 → `AiFailurePolicy.onWatchdogExpired()` 计数一次；达到阈值（默认 3）返回 true 触发降级。
- `onFrameSuccess(frameGeneration, expired)`：
  - `expired == true` → **不调用 onSuccess，不重置计数**，只负责资源释放；
  - generation 已失效 → 不修改新 Session 统计；
  - 只有真正未过期且当前 generation 的成功帧才 `onSuccess()` 重置连续失败计数。
- `onFrameFailure(frameGeneration, expired, kind)`：
  - `expired == true` → 不重复计数（watchdog 已计过），只释放资源；
  - generation 已失效 → 不计数；
  - 当前 generation 的真实失败才按 `MODEL_INIT / FRAME_INPUT / FRAME_INFERENCE / TASK_CANCELED / UNKNOWN` 计数。
- 引擎：
  - `onAiWatchdogExpired(g, frameGeneration)` 使用 ledger；连续 3 次 watchdog 过期后走既有 `onAiModelUnavailable()` 降级。
  - 成功回调先 `aiFailureLedger.onFrameSuccess(...)`，过期或旧 generation 均不更新 UI/统计。
  - 失败回调分类后交给 ledger，避免 double count。

## 3. F-P4-05｜模型客户端关闭协调

### 3.1 修复前问题

`aiAssistant.close()` 被 AI Executor 排队，但 Executor 任务返回只表示“已启动异步 Task 链”，不代表 ML Kit Task 结束；可能仍有 Task 使用模型客户端时就 close。

### 3.2 修复设计

新增 `ai/AiModelClientCoordinator.kt`：

- `tryBeginUse()`：每个 ML Kit Task 链在启动前获取一个 use lease；close 已请求时拒绝新帧。
- `endUse()`：只在 Task 链最终 success / failure / cancellation 后释放。
- `requestClose()`：
  - 空闲时立即关闭模型客户端；
  - 有在途 Task 链时仅标记 close requested，最后一个 lease 释放后自动关闭；
  - 重复 request 只触发一次底层 close。
- 关闭动作不阻塞 CameraThread；如果 AI Executor 已关闭/拒绝排队，则直接线程安全 requestClose。

`MlKitAiAssistant` 改造：

- `analyzeAsync()` 先 `modelClients.tryBeginUse()`；被拒绝时关闭当前 Image/Permit 并回调初始化不可用。
- 标签 Task 启动前获取一个 lease，覆盖标签 + 人脸整条链；标签成功、人脸未完成期间 lease 仍持有，模型不能 close。
- `releaseModelUse()` 使用 `AtomicBoolean`，在 chain 的成功、失败、取消终态回调中恰好释放一次。
- `requestClose()` / `close()` 交给 coordinator；`isAcceptingNewFrames` 供引擎在 Session 回调入口拒绝新帧。
- `closeModelClients()` 仅在 active uses 为 0 且 close requested 时执行。

`Camera2Engine.close()`：

- 不再立即 `aiAssistant.close()`；改为 `aiExecutor.execute { aiAssistant.requestClose() }`，Executor 已关闭时 fallback 直接 requestClose。
- 在途 Task 链完成后由 coordinator 关闭模型；Image 与 deferred Reader 由 `AiFrameJob.releaseAction` / Reader Registry 最终释放。
- CameraThread 不等待 ML Kit Task，不提前关闭 Image 解锁。

## 4. 修改文件清单（相对 eb8aa0f）

新增：

- `app/src/main/java/com/lingmou/aicamera/ai/AiReaderRegistry.kt`
- `app/src/main/java/com/lingmou/aicamera/ai/AiModelClientCoordinator.kt`
- `app/src/main/java/com/lingmou/aicamera/ai/AiFrameFailureLedger.kt`
- `app/src/test/java/com/lingmou/aicamera/ai/AiReaderRegistryTest.kt`（11 条）
- `app/src/test/java/com/lingmou/aicamera/ai/AiWatchdogFailureLedgerTest.kt`（5 条）
- `app/src/test/java/com/lingmou/aicamera/ai/AiModelClientCoordinatorTest.kt`（9 条）
- `docs/reports/P4-AUDIT-FIX-002-delivery-report.md`

修改：

- `app/src/main/java/com/lingmou/aicamera/ai/MlKitAiAssistant.kt`：模型 use lease / requestClose / 实际 close 协调
- `app/src/main/java/com/lingmou/aicamera/camera/Camera2Engine.kt`：Reader Registry 接入、CameraThread 串行收尾、失败统计 Ledger、引擎关闭协调
- `app/src/test/java/com/lingmou/aicamera/ai/AiAsyncLifecycleTest.kt`：新增 watchdog 与任务完成并发终态测试（1 条）

未修改：Camera2 架构、bundled ML Kit 依赖、Manifest 权限、AI 开关行为、≤2 FPS / 单帧在途 / `acquireLatestImage()`、JPEG 拍照路径、PR base、`main`、P2/PR #2、PR #3。

## 5. 测试结果

测试总数：**162**；通过：**162**；失败：**0**；跳过：**0**（较上一轮新增 26 条）。

| 测试类 | 数量 | 结果 |
|---|---:|---|
| AiReaderRegistryTest（新增） | 11 | 通过 |
| AiWatchdogFailureLedgerTest（新增） | 5 | 通过 |
| AiModelClientCoordinatorTest（新增） | 9 | 通过 |
| AiAsyncLifecycleTest（含新增并发终态测试） | 12 | 通过 |
| AiFailurePolicyTest | 7 | 通过 |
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
| **合计** | **162** | **162 通过 / 0 失败** |

### 5.1 Reader 生命周期测试明细（AiReaderRegistryTest）

| 测试 | 对应要求 |
|---|---|
| `normalSuccessfulFrameKeepsCurrentReaderOpen` | 正常帧成功后当前 Reader 保持 OPEN |
| `inferenceFailureStillKeepsCurrentReaderOpen` | 单帧推理失败后 Reader 保持 OPEN |
| `frameInputFailureStillKeepsCurrentReaderOpen` | 单帧输入失败后 Reader 保持 OPEN |
| `deferredReaderClosesExactlyOnceAfterAssociatedFrameFinishes` | 标记 deferred 后关联任务完成关闭一次；重复回调不重复关闭 |
| `unmarkedActiveReaderIsUnaffectedByFrameRelease` | 未标记 deferred 的 Reader 不受 releaseAction 影响 |
| `deferredR1ThenNewSessionR2KeepsR2Working` | R1 deferred 后创建 R2；R2 正常工作，旧回调只关 R1 |
| `consecutiveSessionRebuildsReleaseEveryDeferredReaderWithoutOverwrite` | 连续两次重建多个 deferred Reader 均释放，不覆盖/不泄漏 |
| `oldReaderReleaseCallbackCannotCloseNewSessionReader` | 旧 Reader 回调不能关闭新 Session Reader |
| `engineShutdownWithInFlightFrameStillReleasesImageReader` | 引擎关闭时存在在途任务，最后仍释放 Image 和 Reader |
| `unknownReaderReleaseCannotCloseAnyRegisteredReader` | 对象身份不匹配时不关闭任何注册 Reader |
| `closeAllDeferredDoesNotCloseReadersWithInFlightFrames` | 批量兜底只关闭无在途帧的 deferred Reader |

### 5.2 Watchdog 计数测试明细（AiWatchdogFailureLedgerTest）

| 测试 | 对应要求 |
|---|---|
| `firstWatchdogExpirationKeepsCountForLaterExpiration` | 一次超时、最终成功：计数保留；第二次继续增加 |
| `nonExpiredSuccessResetsWatchdogConsecutiveCount` | 中途未过期成功帧：计数归零 |
| `staleGenerationCannotResetOrIncrementNewGenerationStats` | 过期旧 generation 不能清零/增加新 generation 计数 |
| `expiredUnderlyingFailureIsNotDoubleCountedAsInferenceFailure` | watchdog 与底层失败不重复计数 |
| `thirdWatchdogExpirationIsTheExplicitDegradeSignal` | 第三次超时触发 AI 降级信号 |

另外，`AiAsyncLifecycleTest.watchdogAndTaskCompletionRaceProduceExactlyOneTerminalOutcome` 使用 30 轮线程竞争验证 watchdog 与任务完成并发时终态只处理一次、Image 只关闭一次、watchdog 事件不超过一次。

### 5.3 模型客户端关闭测试明细（AiModelClientCoordinatorTest）

| 测试 | 对应要求 |
|---|---|
| `idleCloseClosesClientImmediatelyAndExactlyOnce` | 空闲关闭立即且只关一次 |
| `labelPendingMeansModelCannotBeClosedYet` | 标签 Task 未完成时模型不能提前关闭 |
| `modelStaysOpenBetweenLabelSuccessAndFaceTerminalState` | 标签成功、人脸未完成时模型不能提前关闭 |
| `labelFailureReleasesLeaseAndClosesPendingClient` | Task 失败后执行最终关闭 |
| `faceFailureAndCancellationAlsoExecuteFinalClose` | 人脸失败 / Task 取消后执行最终关闭 |
| `duplicateCloseRequestsAndDuplicateReleaseCloseExactlyOnce` | 重复 close / 重复 release 只关一次 |
| `closeRequestedEngineRejectsNewAnalysisUses` | 引擎关闭后不得产生新 AI 分析任务 |
| `mlkitAssistantRejectsNewFramesAfterCloseRequest` | Assistant 层关闭请求后拒绝新帧 |
| `raceBetweenAcquisitionAndCloseRequestIsSafe` | acquisition 与 close 请求竞争不会泄漏 active use |

### Android 仪器测试

- 17 条仪器测试（CameraUiTest 13、MainActivityTest 1、PreviewTransformInstrumentedTest 3）**已编译、未执行**；`connectedDebugAndroidTest` 未运行。

## 6. Gradle / Lint / CI / Secret Scan

```bash
ANDROID_HOME=/opt/android-sdk ./gradlew :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleDebugAndroidTest --continue --stacktrace --no-daemon
git diff --check
```

- 本地：`BUILD SUCCESSFUL`（81 actionable tasks）；JVM 162/162；Lint **0 errors, 3 warnings**；Debug 与 AndroidTest APK 构建成功；`git diff --check` 通过。
- CI（代码提交 `6e9a2f5`）：Android CI **`52989937745` success**；Secret Scan **`52989937718` success**；CI JVM 162/162；CI Lint **0 errors, 28 warnings**。
- 本报告文档提交后另触发 push CI / Secret Scan，结果见 PR #4 checks。

## 7. APK 与下载

Artifact 来自 run `52989937745`（保留至 2027-01-14 15:25:45 UTC）：

| Artifact | ID | 压缩包大小 | 到期（UTC） |
|---|---|---|---|
| `lingmou-debug-apks` | `18340436322` | 49,874,427 字节 | 2027-01-14 15:25:42 |
| `test-lint-reports` | `18340466973` | 88,735 字节 | 2027-01-14 15:25:45 |

- 下载：`gh run download 52989937745 -n lingmou-debug-apks`；运行页：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52989937745
- `app-debug.apk`：**112,632,713 字节**，SHA-256 **`0dc259b9f10668c2b3e0afc8bef101357e271edc13190ef2f5062e22e20eb1a6`**
- `app-debug-androidTest.apk`：2,176,168 字节，SHA-256 `88f0d24cd43ac4cb3aa2002368d7f6182c51c708c585f1028268b8c640cfbaaa`
- zip SHA-256：`lingmou-debug-apks` = `0bffc7a6c3763613f6bac8fddf3a8c147e8037b91083f31b85de59f75e52d405`；`test-lint-reports` = `a8b3dceaa7c60563535b74eaa959a1cb14b8d499e5321f5a9a60e9975e8088a5`
- `aapt2`：包名 `com.lingmou.aicamera`、权限仅 `CAMERA`（+系统自动生成动态接收器权限）；无 `INTERNET` / `ACCESS_NETWORK_STATE` / 存储权限；native-code 四 ABI。

## 8. 设计与验证说明

### Reader 生命周期设计

- Reader 不是按“变量是否存在”判断，而是由 `AiReaderLease` 保存 `ACTIVE / DEFERRED / CLOSED`、in-flight 帧数和 close-once 状态；Registry 按 `IdentityHashMap` 匹配。
- 正常帧完成只释放帧租约；只有 `deactivate()` 标记的 DEFERRED Reader 在最后一个关联帧 `finishFrame()` 后关闭。
- 多个 deferred Reader 同时存在互不覆盖；新 Reader 正常 beginFrame；未知对象不触发 close。
- 状态转移和 close 的正常路径回到 CameraThread；AI 线程 fallback 仅用于引擎关闭后避免泄漏。

### Watchdog 统计设计

- watchdog 只把当前帧结果标记 expired，不关闭 Image、不取消底层 Task。
- ledger 将 generation / expired 与失败策略绑定：超时计数一次；过期成功不重置；过期失败不重复计数；旧 generation 不影响新 Session。
- 连续 3 次当前 generation watchdog 过期才触发 AI 降级。

### 模型关闭协调设计

- 每条 ML Kit Task 链持有一个模型 use lease；标签 Task 成功、人脸 Task 未完成期间 lease 仍存在。
- `requestClose()` 空闲立即关；有在途链则等最后一个真实终态后关；重复请求只关一次。
- Engine close 不阻塞 CameraThread，也不提前关闭 Image；AI Reader 和 Image 分别由 Registry / AiFrameJob 最终释放。

## 9. 真机状态与遗留风险

- **真机测试：`NOT_TESTED`**（未连接 vivo X300 Pro）；本轮修复无设备端验证，不得宣称真机通过。
- AndroidTest 17 条**已编译、未执行**。
- 遗留风险：
  1. ML Kit Task 极端卡死时，watchdog 只失效结果并按阈值降级，Reader/模型客户端只能等待 Task 真实终态；不能在不违反“不提前关闭仍被使用的 Image”约束下强制释放。
  2. 真机上连续 Session 重建、ML Kit 异步回调时序、vivo HAL 三输出 Session 行为仍需实测。
  3. 连续失败/超时阈值（默认 3）与 4 秒 watchdog 未真机校准。
  4. AI Executor `requestClose()` 在 Executor 已 shutdown 时直接在调用线程执行；ML Kit `close()` 的耗时未在真机测量，但不会阻塞 CameraThread。
- PR #4 保持 **OPEN、未合并**，等待主管 AI 独立复审与用户真机验证。
