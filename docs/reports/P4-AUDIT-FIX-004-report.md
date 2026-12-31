# P4-AUDIT-FIX-004 交付报告｜ML Kit 回调执行器生命周期修复

- 项目：灵眸相机 LINGMOU AI CAMERA
- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- 任务编号：P4-AUDIT-FIX-004
- 执行日期：2027-01-01（UTC+8）
- 执行角色：编码 AI
- 目标分支：`feat/p4-ai-assist-001`
- 目标 PR：#4（base `feat/p3-camera2-engine`，保持 OPEN、未合并）

## 1. 执行前分支和 HEAD

| 项目 | 实际值 |
|---|---|
| 执行前分支 | `feat/p4-ai-assist-001` |
| 执行前 HEAD | `279f06e65c9247fc178232ba8b4b51ed0316d503`（与任务书基线一致） |
| PR #4 | OPEN、未合并，base `feat/p3-camera2-engine`（`415c4ea3742cc55ca3ebf4ac82ec41fdc21144d8`） |
| `main` | `dacaeb1b11b67cd845f216f793a02aa9b20a23be`（执行前后均未修改） |
| 历史修复 | 保留 P4-AUDIT-FIX-002/003 全部代码与测试；未删除、未弱化 |

## 2. F-P4-09 根因分析

原实现中 `Camera2Engine` 的 `aiExecutor`（单线程 `lingmou-ai`）同时承担两类职责：

1. 启动新的 AI 分析 Task 链（`AiFrameHandoff.trySubmit(aiExecutor, job) { aiAssistant.analyzeAsync(...) }`）；
2. 作为 `AiTaskChainRunner` 的 `callbackExecutor`，用于注册/执行 ML Kit Task 的 success / failure / canceled 监听器。

`Camera2Engine.close()` 在通过 `aiExecutor.execute { aiAssistant.requestClose() }` 排队关闭模型后，立即调用 `aiExecutor.shutdown()`。当 ML Kit Task 在 `shutdown()` 之后才真正完成时，GMS Tasks 需要把回调投递到已经关闭的 `aiExecutor`，投递被 `RejectedExecutionException` 拒绝，导致：

- `AiFrameJob.finish()` 不执行 → Image 不关闭、`FramePermit` 不释放、AI Reader Lease 不通过 `releaseAction` 终结；
- `AiModelClientCoordinator.endUse()` 不执行 → Model Client use lease 不释放，延迟关闭无法完成；
- 引擎关闭后旧 Task 的成功/失败/取消回调丢失，资源清理链中断。

同时，原 `close()` 没有幂等保护，重复关闭会再次向已退出 Looper 的 CameraThread post 并等待 1.5s；`AiTaskChainRunner` 在回调抛出异常时也没有 `finally` 释放“Task 链生命周期”资源的机制。

## 3. 执行器生命周期设计

新增 `app/src/main/java/com/lingmou/aicamera/ai/AiCallbackExecutorCoordinator.kt`：

- 独立管理回调执行器（默认单线程 daemon `lingmou-ai-callback`），实现 `Executor` 与 `AutoCloseable`，提供：
  - `tryAcquireTaskLease(): TaskLease?`
  - `releaseTaskLease(lease)`（委托 `TaskLease.release()`，幂等）
  - `requestShutdown()`、`close()`
  - `isShutdownRequested()`、`isTerminated()`、`activeTaskCount()`
- **保守租约模型**：每条 Task 链启动前必须取得一个 `TaskLease`；`tryAcquireTaskLease()` 在 `requestShutdown()` 之后立即返回 `null`，从准入层拒绝新任务。
- **延迟 shutdown**：`requestShutdown()` 只设置关闭请求；若 `activeTaskCount == 0` 立即 `executor.shutdown()`；否则等待最后一个租约释放后关闭，`shutdownStarted` 标志保证底层 `shutdown()` 恰好调用一次。重复 `requestShutdown()`/`release()` 均幂等。
- **回调通道在执行器真正关闭前保持可用**：`execute(Runnable)` 对已取得租约的在途 Task 回调继续放行（即使已请求关闭），只有 `shutdownStarted` 后才抛 `RejectedExecutionException`。新任务链绝不绕过租约通过 `execute` 启动。
- **异常处理**：回调 Runnable 被包装，捕获 `Throwable` 后交给 `onCallbackError`（引擎传 `Log.e`，默认打印栈），不会静默吞掉，也不会终止单线程执行器，后续回调仍可运行。
- **不阻塞**：所有生命周期方法只做锁内计数/标记与 `shutdown()` 入队，不在 CameraThread/Main Thread 等待 Task 结束；并发获取租约与关闭请求通过同一把锁串行化，无竞争窗口。
- **与 `AiModelClientCoordinator` 的职责边界**：
  - `AiModelClientCoordinator` 只负责 ML Kit 模型客户端 use lease（何时可以 close 模型），每个 Task 链在 `analyzeAsync` 内 `tryBeginUse()/endUse()` 一次；
  - `AiCallbackExecutorCoordinator` 只负责回调执行器租约（何时可以 shutdown 执行器），每个帧链在引擎准入时取租约、在终态回调全部结束后释放一次；
  - 两者互不引用、无共享锁、无循环依赖。释放顺序为：Job 资源清理 → Model use lease 释放（并触发延迟模型关闭）→ 引擎回调 → 回调执行器租约释放 → 若已请求关闭则 shutdown 执行器。

`Camera2Engine` 接入：

- 删除 `aiExecutor`，新增 `aiCallbackCoordinator`；`AiTaskChainRunner` 的 `callbackExecutor` 改为 `aiCallbackCoordinator`。
- `close()` 增加 `AtomicBoolean closeInvoked` 幂等保护；关闭顺序改为：CameraThread 清理并关闭 → `saverExecutor.shutdown()` → 经协调器排队 `aiAssistant.requestClose()` → `aiCallbackCoordinator.requestShutdown()`（立即拒绝新任务）→ `aiTimeoutSupervisor.close()` → `aiAnalysisDispatcher.close()`。不等待 ML Kit Task。
- `onAnalysisImageAvailable` 在取得 `FramePermit` 后通过 `tryAcquireTaskLease()` 准入；失败则取消 timeout watch 并由交接守卫释放 Image/Reader Lease/Permit；成功则将租约绑定到 `AiFrameJob.terminalCallbackAction`，所有启动失败/过期/执行器拒绝路径均通过 `job.onTerminalCallbackComplete()` 释放租约。

其他 Executor 审查结论：

- `aiAnalysisExecutor`（`AiAnalysisDispatcher`）：仅执行分析计算，不承载 ML Kit Task 回调；引擎关闭时独立 `shutdown()`，在途计算安全结束且不再投递 UI；与 Task 终态无生命周期依赖。
- `saverExecutor`：仅照片保存；既有 `shutdown()` 不变。
- `ScheduledWatchdogScheduler`：全局 daemon 定时器，只做超时检查；超时不释放任何资源或租约。
- `CameraThread`：先完成相机资源清理再关闭；不参与 ML Kit Task 回调。

## 4. Task Lease 生命周期说明

1. **取得**：引擎 `onAnalysisImageAvailable` 在 `FramePermit` 取得后、提交 `analyzeAsync` 前调用 `aiCallbackCoordinator.tryAcquireTaskLease()`；返回 null 表示引擎已请求关闭，不再提交新任务，交接守卫清理已取资源。
2. **绑定**：租约作为 `AiFrameJob.terminalCallbackAction` 的闭包持有。
3. **Task 链执行期间**：租约不因 watchdog 超时、`AiTimeoutSupervisor` 降级、分析计算提交或 Engine 关闭请求而释放；ML Kit 的 success/failure/cancel 回调仍可通过 `callbackExecutor` 正常调度。
4. **Label 成功、Face 未完成**：同一租约继续持有（`AiTaskChainRunner` 只在整条链终态调用 `job.onTerminalCallbackComplete()`），执行器保持可用。
5. **终态回调完成**：`AiTaskChainRunner` 在 `onCompleted` / `onStageFailed` 的 `try/finally` 中调用 `job.onTerminalCallbackComplete()`；`MlKitAiAssistant` 的所有早退失败路径（模型关闭、初始化/输入失败、labeler/face 缺失、chainRunner 同步异常）也在 `finally` 中调用该方法。`AiFrameJob` 内部 `AtomicBoolean` 保证租约只释放一次。
6. **关闭**：最后一个租约释放时，若已 `requestShutdown()` 则执行器 `shutdown()` 一次；`isTerminated()` 在底层执行器终止后为 true。

## 5. 修改文件列表

新增主代码：

- `app/src/main/java/com/lingmou/aicamera/ai/AiCallbackExecutorCoordinator.kt`

修改主代码：

- `app/src/main/java/com/lingmou/aicamera/ai/AiFrameJob.kt`：新增 `terminalCallbackAction` 参数与 `onTerminalCallbackComplete()`（恰一次）；保留 `releaseAction` 语义不变。
- `app/src/main/java/com/lingmou/aicamera/ai/AiTaskChainRunner.kt`：`onCompleted` / `onStageFailed` / 空 stages 路径的终态回调统一包裹 `try/finally { job.onTerminalCallbackComplete() }`。
- `app/src/main/java/com/lingmou/aicamera/ai/MlKitAiAssistant.kt`：所有早退失败路径与 `chainRunner.run` 同步异常路径在清理后调用 `job.onTerminalCallbackComplete()`；不改变模型 use lease 的释放时机与顺序。
- `app/src/main/java/com/lingmou/aicamera/camera/Camera2Engine.kt`：用 `AiCallbackExecutorCoordinator` 取代 `aiExecutor`；新增 `closeInvoked` 幂等关闭；AI 任务准入改为租约制；关闭顺序调整；Job 绑定回调租约并在全部退出路径释放。

新增/修改测试：

- 新增 `app/src/test/java/com/lingmou/aicamera/ai/AiCallbackExecutorCoordinatorTest.kt`（10 条）
- 新增 `app/src/test/java/com/lingmou/aicamera/ai/AiCallbackLifecycleTest.kt`（9 条）
- 修改 `app/src/test/java/com/lingmou/aicamera/ai/AiAsyncLifecycleTest.kt`（+4 条，总 17 条）

未修改：`main`、PR base、P2/P3 功能、既有 194 条测试逻辑（均保留）。

## 6. 新增测试及实际结果

全部新增测试 **23 条**，本地与 CI 均 0 失败：

| 要求 | 覆盖测试（文件::测试） | 结果 |
|---|---|---|
| 1 无在途任务立即关闭 | `AiCallbackExecutorCoordinatorTest::idleShutdownClosesExecutorImmediatelyAndRepeatedCallsAreIdempotent` | PASS |
| 2 单在途 Task 保持执行器可用 | `...CoordinatorTest::activeLeaseKeepsExecutorAliveUntilReleased` | PASS |
| 3 多 Task 等全部完成 | `...CoordinatorTest::multipleLeasesWaitForAllTasksBeforeShutdown` | PASS |
| 4 关闭请求后拒绝新 Task | `...CoordinatorTest::shutdownRejectsNewLeasesAndExecutorRejectsOnlyAfterRealShutdown`；`AiCallbackLifecycleTest::closeDoesNotWaitForTaskAndRejectsNewLeaseWhileOldTaskStillCompletes` | PASS |
| 5 多线程申请租约/关闭无竞争 | `...CoordinatorTest::concurrentAcquireReleaseAndShutdownHaveNoRacesOrLeak` | PASS |
| 6 重复 shutdown 不异常 | `...CoordinatorTest::repeatedShutdownAndLeaseReleasesShutDownExactlyOnce`、`idleShutdown...` | PASS |
| 7 最后租约释放只关闭一次 | `...CoordinatorTest::activeLeaseKeepsExecutorAliveUntilReleased`、`multipleLeasesWaitForAllTasksBeforeShutdown`（TrackingExecutorService 计数 = 1） | PASS |
| 8 引擎关闭后 Label 成功回调执行 | `AiCallbackLifecycleTest::labelSuccessAfterEngineCloseRunsCallbackAndKeepsExecutorAliveForFaceStage` | PASS |
| 9 引擎关闭后 Label 失败回调执行 | `...LifecycleTest::labelFailureAfterEngineCloseRunsCallbackAndReleasesResourcesOnce` | PASS |
| 10 引擎关闭后 Label 取消回调执行 | `...LifecycleTest::labelCancelAfterEngineCloseRunsCallbackAndReleasesResourcesOnce` | PASS |
| 11 Label 完成后 Face 延迟完成执行器可用 | `...LifecycleTest::labelSuccessAfterEngineCloseRunsCallbackAndKeepsExecutorAliveForFaceStage`（barrier 验证回调仍可执行） | PASS |
| 12 Face 最终结束后执行器关闭 | 同上（等待 `isTerminated()` 且 shutdown 计数 = 1） | PASS |
| 13 Watchdog 超时不提前释放租约 | `...LifecycleTest::watchdogTimeoutDoesNotReleaseCallbackLeaseOrShutdownExecutor` | PASS |
| 14 旧 Generation 回调不污染新 Generation | `...LifecycleTest::oldGenerationCallbackCannotPolluteNewGenerationButStillReleasesOldResources`；既有 `AiTimeoutDegradeTest::staleGenerationCallbacksCannotPolluteNewGeneration` | PASS |
| 15 Image/Reader/FramePermit/ModelClient 恰好一次 | `...LifecycleTest::assertAllResourcesReleasedExactlyOnce`（4 条生命周期用例 + 重复回调用例）；`AiAsyncLifecycleTest` 既有终态释放测试 | PASS |
| 16 关闭相机不等待 ML Kit Task | `...LifecycleTest::closeDoesNotWaitForTaskAndRejectsNewLeaseWhileOldTaskStillCompletes`（关闭路径耗时 < 500ms）；`...CoordinatorTest::shutdownRequestIsNonBlockingWhileTaskIsActive` | PASS |
| 17 关闭后 Preview/Camera2 资源清理 | `Camera2Engine.close()` 保持先执行 CameraThread `closeCameraResources` 再排队 AI 关闭；JVM 用例验证 AI 侧资源清理不阻塞/不反向影响相机；**Camera2/Preview 设备行为仍由静态审查与未运行的仪器测试覆盖** | JVM 逻辑覆盖 + 静态审查（非真机） |
| 18 引擎重复关闭无资源竞争 | `...CoordinatorTest::repeatedShutdownAndLeaseReleasesShutDownExactlyOnce`；`Camera2Engine.close()` 新增 `closeInvoked` 幂等保护（静态审查） | PASS（JVM 协调器）/ 静态审查 |
| 19 执行器拒绝新任务不破坏已有终态 | `...LifecycleTest::closeDoesNotWaitForTaskAndRejectsNewLeaseWhileOldTaskStillCompletes`；`...CoordinatorTest::shutdownRejectsNewLeasesAndExecutorRejectsOnlyAfterRealShutdown` | PASS |
| 20 回调异常不中断清理链、不吞异常 | `...LifecycleTest::successCallbackExceptionDoesNotBreakCleanupChainAndIsReported`、`failureCallbackExceptionDoesNotBreakCleanupChainAndIsReported`；`...CoordinatorTest::callbackExceptionIsReportedAndLaterCallbacksStillRun`；`AiAsyncLifecycleTest::terminalCallbackActionRunsOnceWhenOnCompletedThrows`、`...OnStageFailedThrows`、`stageResultExceptionFinishesJobAndReleasesTerminalActionOnce` | PASS |
| 并发压力 | `...CoordinatorTest::concurrentTaskCompletionsAndShutdownStress`（20 轮 × 8 并行任务完成与关闭竞争） | PASS |

## 7. JVM 测试统计

- 本地 `testDebugUnitTest`：**total=217，passed=217，failed=0，errors=0，skipped=0，测试类=31**（原有 194 条全部保持通过 + 新增 23 条）。
- CI run `53008480483` 的 `test-lint-reports` Artifact（ID `18347373010`）JUnit XML 独立汇总：**total=217，failures=0，errors=0，skipped=0，classes=31**。
- 相关类：`AiCallbackExecutorCoordinatorTest` 10/10、`AiCallbackLifecycleTest` 9/9、`AiAsyncLifecycleTest` 17/17。

## 8. Lint 结果

- 本地 `lintDebug`：**0 errors, 3 warnings**（仅既有依赖版本提示，与 FIX-003 本地基线一致）。
- CI `lintDebug`（run `53008480483`）：**0 errors, 28 warnings**（既有依赖/targetSdk 告警，无新增错误）。

## 9. APK Artifact ID

CI run `53008480483` 的 `lingmou-debug-apks` Artifact：**`18347628700`**（GitHub API 元数据：压缩包大小 `49,886,823` 字节；同 Run 的 `test-lint-reports` ID `18347373010`）。

## 10. APK 文件大小

`app-debug.apk`：**`112,665,481` 字节**（从 Artifact `18347628700` 解压后实测）；`app-debug-androidTest.apk`：`2,176,168` 字节。

## 11. APK SHA-256

`app-debug.apk`：**`23212bfd6d831b2e046d4ae1a335200856c9cc41c38a68cfd436d4fece72d3e1`**
`app-debug-androidTest.apk`：`23c9edaa4f5780d98a8c6e0c4eedd82d1adac63e5ecf4977eec997f3c607bbf4`
（从 Artifact `18347628700` 解压后本地实算；已确认 APK 内含新增 `AiCallbackExecutorCoordinator` / `onTerminalCallbackComplete` 类与方法。）

## 12. CI Run ID

- Android CI：**`53008480483`**（head `3ef156ad628db565df09bbc5575e78a577e2062a`，**success**，https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/53008480483）——执行 `testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest`。
- Secret Scan：`53008480457`（**success**）。
- 报告提交后另触发的文档提交 CI 会在 PR #4 描述与交付回复中记录；如因每次 CI 重新生成调试签名导致 APK SHA-256 变化，PR 描述记录最新 HEAD 对应 Artifact 与 SHA-256。

## 13. 尚存风险

1. **永久不终态的 ML Kit Task**：按需求执行器不会在超时后强行关闭；若底层 Task 永不进入成功/失败/取消，回调执行器线程（daemon）及其租约将一直保留直到进程退出，相关 Image/Reader/Model Client 也无法释放（既有架构约束，非本次可违背“不提前关闭”解决）。
2. **AndroidTest 仅编译未执行**：17 条仪器测试未运行；`Camera2Engine.close()` 中 CameraThread 清理、Preview/JPEG 实际行为与相机重复关闭由静态审查和 JVM 协调器测试覆盖，仍需设备/仪器环境实测。
3. **真机未测试**：vivo X300 Pro（V2502A / PD2502）D01–D10 仍未执行（P4-DEVICE-ACCEPTANCE-001 仍 `BLOCKED`）；ML Kit 真实 Task 回调线程时序、引擎关闭后真实回调、主线程/相机线程阻塞情况需真机验证。
4. **回调执行异常上报依赖日志**：JVM 测试验证 `onCallbackError` 被调用且后续回调继续；真机上 `Log.e` 可见性依赖 Logcat 采集。
5. **关闭时延**：`Camera2Engine.close()` 仍等待 CameraThread 清理 latch（最多 1.5s，既有行为），但不等待 ML Kit Task；AI 回调执行器在 Task 真正终态后才异步终止。
6. **报告提交后的 CI**：文档提交会触发新 CI Run 并重新生成调试签名 APK，SHA-256 与本节代码提交 Run 可能不同；交付以 PR #4 描述中最新 HEAD 对应 Artifact 为准。

## 14. 最终提交 SHA

- 代码与测试提交：`3ef156ad628db565df09bbc5575e78a577e2062a`（`fix(p4): keep AI callback executor alive until in-flight task terminal callbacks finish`）。
- 本报告提交后成为 PR #4 最新 HEAD；**最终提交 SHA** 以 PR #4 当前 head 与交付回复为准（报告自身无法包含自身提交 SHA）。
- `main` 保持 `dacaeb1b11b67cd845f216f793a02aa9b20a23be` 未变；PR #4 保持 OPEN、未合并，base 仍为 `feat/p3-camera2-engine`。
- 编码任务完成不代表 P4 最终验收通过；仍需 vivo X300 Pro 真机验证与主管 AI 独立审计。
