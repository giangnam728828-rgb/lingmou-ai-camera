# P4-AUDIT-FIX-003 交付报告｜异步超时恢复与 AI 后台线程修复

- 项目：灵眸相机 LINGMOU AI CAMERA
- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- 任务编号：P4-AUDIT-FIX-003
- 执行日期：2027-01-01（UTC+8）
- 执行角色：编码 AI
- 目标分支：`feat/p4-ai-assist-001`
- 目标 PR：#4（base `feat/p3-camera2-engine`，保持 OPEN、未合并）

## 1. 执行前基线

| 项目 | 实际值 |
|---|---|
| 执行前分支 | `feat/p4-ai-assist-001` |
| 执行前 HEAD | `4e0cdbb03f943f6fc9683cdb639570263943ec15`（与任务书基线一致） |
| PR #4 状态 | OPEN，未合并，base `feat/p3-camera2-engine`（`415c4ea3742cc55ca3ebf4ac82ec41fdc21144d8`） |
| `main` | `dacaeb1b11b67cd845f216f793a02aa9b20a23be`（执行前后均未变） |
| 工作区 | 执行前干净；仅修改 P4 分支代码/测试与新增报告 |
| 历史提交 | 在 P4-AUDIT-FIX-002 (`6e9a2f5` / 文档 `bce4e9e`) 和验收报告 (`4e0cdbb`) 之后继续修复，未覆盖已有工作 |

## 2. 四项问题的原始原因

### F-P4-07｜永久挂起的 ML Kit Task 无法触发有效降级

- `AiFrameGate` 是单帧在途闸门：挂起的 Task 一直持有 `FramePermit`，`AiFrameJob.finish` 只在该 Task 真实终态时释放，后续帧无法进入 `onAnalysisImageAvailable`。
- `AiTaskChainRunner` 的 watchdog 只在超时触发一次 `onWatchdogExpired`；`AiFrameFailureLedger.onWatchdogExpired` 需要连续 3 次才降级。单帧挂起后既没有新帧、也没有第二次超时事件，计数停留在 1，AI 永久卡死却没有进入 degraded。
- 超时与降级没有独立于 `FramePermit` 释放路径的状态机；旧 Task 延迟返回与新一代会话之间的超时/回调边界也未独立约束。

### F-P4-08｜AI 分析计算可能运行在主线程

- `AiTaskChainRunner.startStage` 使用无 `Executor` 参数的 `addOnSuccessListener/addOnFailureListener/addOnCanceledListener`。GMS Tasks 该类重载默认在主线程回调。
- `Camera2Engine.onCompleted` 在回调线程直接执行 `aiRunner.analyze(...)`（亮度、显著性、光线、构图、地平线计算），因此可能占用主线程。
- 没有独立的后台串行分析执行器，也没有显式的分析执行器关闭/拒绝/异常隔离机制。

### OBS-03｜AiReaderRegistry 长期保留已关闭 Reader 引用

- `AiReaderRegistry` 的 `IdentityHashMap` 只增不删；`closeOnce()` 只把状态置为 `CLOSED`，不把条目移出 map。连续 Session 重建会持续保留已关闭 Reader 的强引用条目。

### OBS-04｜Frame 交接前异常可能造成 Lease / Permit 泄漏

- 原流程在 `beginFrame(reader)` 成功之后、`handedOff = true` 之前没有异常清理：若在构造上下文/请求 Permit/创建 Job 时抛出异常，`finally` 只关闭了 `Image`，已取得的 Reader Lease 与 `FramePermit` 不会被释放。
- `AiFrameHandoff.trySubmit` 的 `catch (Throwable)` 会吞掉 `OutOfMemoryError` 等 `Error`，仅返回 false。

## 3. 修复内容与修改文件

### F-P4-07 修复

新增 `app/src/main/java/com/lingmou/aicamera/ai/AiTimeoutSupervisor.kt`：

- 独立的超时监督状态机：自有时钟调度与 strike 计数，不依赖 `FramePermit` 释放；第一个检查在 `timeoutMs` 后触发，此后每个周期继续检查同一 Task 是否仍未完成。
- 默认阈值复用 `AiFailurePolicyConfig.DEFAULT.watchdogExpiredThreshold`（3）；超过阈值后进入 `degraded`，对同一 watch 只回调一次 `onDegraded`，并停止继续调度。
- 超时只触发降级判断，**不关闭 Image、不释放 FramePermit/Reader Lease、不关闭 Model Client**；watch 保留到 `onFrameFinished`（真实 Task 终态）才移除。
- 降级后 `startWatch` 返回 -1，拒绝接收新的 AI Task；`reset()` 仅在所有 watch 都已结束（无挂起任务）时成功，否则保持 degraded。

修改 `AiSessionFallbackPolicy.kt`、`AiModels.kt`、`AiUiReducer.kt`：

- 新增 `REASON_WATCHDOG_TIMEOUT` 与 `onWatchdogTimeout(plan)`：只移除 AI analysis 输出（`includeAnalysis=false, aiAvailable=false`），preview / JPEG 是 Camera2 会话的固定基础输出，不在此计划中。
- 新增 `AiStatus.DEGRADED` 与 `AiUiReducer.onWatchdogTimeoutDegraded()`：UI 明确显示“AI 分析已降级（推理超时），传统相机继续可用”。

修改 `Camera2Engine.kt`：

- 创建 `AiTimeoutSupervisor`（watchdog 4s，阈值 3），每帧在 Job 创建后调用 `startWatch(frameGeneration) { job.isFinished() }`，Job 的 `releaseAction` 在真实终态调用 `onFrameFinished(token)`。
- 新增 `onAiTimeoutDegraded()`：设置 `aiPlan = onWatchdogTimeout`、`aiGate.newGeneration()`、记录明确 degraded UI、必要时重配 Session 去掉 AI 输出；不触碰旧 Task 的 Image/Reader/Model Client/FramePermit。
- `setAiAssistEnabled(true)`：若仍处于 degraded 且 `!canReset()` 或 `aiGate.busy()`（旧挂起 Task 仍持有许可/未收到真实终态），保持明确 degraded 状态，不假装恢复；只有旧 Task 真正终态后才允许 `reset()` 并按现有 `onUserEnable` 流程重试。
- 移除旧的单次 `onAiWatchdogExpired` 计数降级路径（`AiFrameFailureLedger` 仅保留既有失败记账测试 API）；`AiTaskChainRunner` 的内部 watchdog 仍负责标记过期结果、阻止过期结果更新 UI。

### F-P4-08 修复

新增 `app/src/main/java/com/lingmou/aicamera/ai/AiAnalysisDispatcher.kt`：

- `computeExecutor`（生产为独立单线程 `lingmou-ai-analysis`）执行分析计算；`uiExecutor`（生产为 `mainHandler`）投递结果；提交时、计算前、UI 投递前都做 generation 校验，过期结果安全丢弃。
- 捕获 `compute`/`onUi` 的异常并通过 `onError` 上报（生产写 `Log.w`），不崩溃 CameraThread/主线程；`close()` 置关闭标志并 `shutdown()`，在途计算可安全结束但不再投递 UI，关闭后拒绝新提交（`RejectedExecutionException` 也安全返回 false）。

修改 `AiTaskChainRunner.kt`：

- 构造参数新增 `callbackExecutor: Executor`（默认 direct executor 供纯 JVM 测试）；三个 `addOn*Listener` 全部使用显式 `callbackExecutor` 重载；生产引擎传入单线程 `aiExecutor`，ML Kit 监听回调不再隐式落到主线程。

修改 `Camera2Engine.kt`：

- 新增专用 `aiAnalysisExecutor`（线程名 `lingmou-ai-analysis`）与 `AiAnalysisDispatcher`，`onCompleted` 只提交计算任务，不再直接调用 `aiRunner.analyze(...)`。
- `aiRunner.reset()` 与 `aiRunner.analyze(...)` 都移入分析执行器串行执行，保留分析顺序一致性；结果在 `mainHandler` 回调后 post 回 CameraThread 校验 `g == generation && aiEnabled && aiPlan.aiAvailable && aiGate.isCurrent(frameGeneration)`，再更新 `aiUiState` 并通过 `notifyAiState()` 安全切回 Main Thread 更新 UI。
- `Camera2Engine.close()` 增加 `aiTimeoutSupervisor.close()` 与 `aiAnalysisDispatcher.close()`，分析执行器有明确关闭路径。
- `requestAiReconfigure`/`startPreview` 增加 pendingSession/pendingOpen 期间的延迟重配处理，保证降级时即使 Session 正在配置也会在完成后去掉 AI 输出。

### OBS-03 修复

修改 `app/src/main/java/com/lingmou/aicamera/ai/AiReaderRegistry.kt`：

- Reader 安全关闭（idle `deactivate`、`closeAllDeferred`、`closeAll`、最后租约释放的 `finishFrame`）后，按对象身份从 `IdentityHashMap` 移除，并交由有界弱引用 tombstone（最多 32 条）记录最近关闭对象，使重复终态回调仍返回 `ALREADY_CLOSED` 且不强力持有 Reader。
- `DEFERRED` 且仍有在途帧的 Reader 不移除；多个 Deferred Reader 逐个按身份关闭/移除；`closeOnce` 仍保证幂等；`size()` 只统计活跃（ACTIVE+DEFERRED）条目。

### OBS-04 修复

新增 `app/src/main/java/com/lingmou/aicamera/ai/AiFrameHandoffGuard.kt`：

- `AiFrameHandoffGuard` 明确跟踪交接前取得的 Image、Reader Lease、FramePermit：`abort()` 幂等、按“关闭 Image → 释放 Permit → 释放 Reader Lease”顺序释放已取得资源，且每个资源仅一次；`markHandedOff()` 后 `abort()` 变为 no-op，资源归 `AiFrameJob` 所有。
- `AiFrameHandoffPolicy.guarded`：正常返回未交接时在 `finally` 清理；`Exception` 清理后通过 `onNonFatal` 上报并继续后续帧；`Error`（含 `OutOfMemoryError`）清理后重新抛出，不静默吞掉。
- `AiFrameHandoff.trySubmit`：捕获执行器异常时先 `job.finish` 清理；若为 `Error` 则在清理后重新抛出，否则返回 false。

修改 `Camera2Engine.kt` 的 `onAnalysisImageAvailable` 使用 `AiFrameHandoffGuard` + `AiFrameHandoffPolicy.guarded`；`analyzeAsync` 启动块增加异常兜底 `job.finish`（Error 重新抛出，普通异常记日志）。

## 4. 新增与修改测试

| 测试文件 | 类型 | 数量 | 覆盖 |
|---|---|---:|---|
| `AiTimeoutDegradeTest.kt` | 新增 | 11 | Task 永久挂起经独立重复超时达到 degraded；降级后拒绝新 watch/不再提交新任务；降级计划仅去掉 AI 输出；超时不关闭 Image；超时不关闭 Model Client（即使已请求 close 也等真实终态）；旧 Task 延迟完成后仅释放一次（Image/Permit/Deferred Reader）；旧 Generation 回调不污染新 Generation；重复超时 tick 幂等且不重复释放 Permit；无真实终态不能 reset/假装恢复；监督器 close 只取消定时器不释放资源；超时后 Task 失败仍正确清理 |
| `AiAnalysisDispatcherTest.kt` | 新增 | 8 | 分析在后台 `test-ai-analysis` 线程执行；UI 回调在 `test-main` 执行器（主线程语义）；多帧计算与投递顺序；提交时/计算后 stale generation 丢弃；Session 重建旧回调不污染新 Session；关闭后拒绝新任务；关闭中在途计算安全结束且不投递 UI；计算异常隔离且后续帧继续；UI 回调异常隔离 |
| `AiReaderRegistryCleanupTest.kt` | 新增 | 6 | idle ACTIVE 关闭后移除；Deferred 在 Task 终态前保留、终态后关闭并移除；多 Reader 按身份独立关闭；`closeAllDeferred` 只关闭空闲 Deferred；各关闭路径幂等；200 次连续 Session 重建无活跃条目积累 |
| `AiFrameHandoffGuardTest.kt` | 新增 | 6 | beginFrame 失败无泄漏；交接前异常释放 Reader Lease+Permit+Image 各一次；handoff 后调用方不再释放且 Job 终态只释放一次；失败帧不影响下一帧；OOM 清理后重新抛出不被当成非致命；执行器抛 Error 时 Job 清理后重新抛出 |
| `AiAsyncLifecycleTest.kt` | 修改 | +1（总 13） | `taskListenersAreRegisteredWithExplicitCallbackExecutor`：验证三类 Task 监听器都使用显式 `callbackExecutor` 重载，未使用无 Executor 重载 |
| `FakeTask.java` | 修改 | — | 测试替身按传入 Executor 调度监听器，并记录最后使用的 Executor 与无 Executor 注册次数 |

原有测试全部保留、未删除、未跳过、未弱化。

## 5. JVM 单元测试实际结果

本地命令：

```bash
ANDROID_HOME=/opt/android-sdk ./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest \
  --continue --stacktrace --no-daemon
```

- 本地结果：**测试总数 194；通过 194；失败 0；跳过 0；测试类 29**（`BUILD SUCCESSFUL`，81 actionable tasks）。
- CI 结果（run `53002962868`，artifact `18343999844` 中 JUnit XML 独立汇总）：**total=194, failures=0, errors=0, skipped=0, classes=29**。
- 新增/变化测试类：`AiTimeoutDegradeTest` 11/11、`AiAnalysisDispatcherTest` 8/8、`AiReaderRegistryCleanupTest` 6/6、`AiFrameHandoffGuardTest` 6/6、`AiAsyncLifecycleTest` 13/13；原有 162 条全部保持通过。

## 6. Lint 实际结果

- 本地 `lintDebug`：**0 errors, 3 warnings**（仅既有依赖版本提示 `ui-test-manifest 1.7.5→1.7.6`，与 P4-AUDIT-FIX-002 本地基线一致，无新增错误）。
- CI `lintDebug`（run `53002962868`）：**0 errors, 28 warnings**（与历史 CI 基线一致；告警为依赖版本、targetSdk 等既有提示）。

## 7. APK 构建结果与校验

- 本地 `assembleDebug`：成功；`assembleDebugAndroidTest`：成功。
- CI Android CI run `53002962868`：**success**（Job `build` 执行 `testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest`）。
- 交付 APK 以该 CI Run 的 `lingmou-debug-apks` Artifact 为准（已下载解压后本地实算）：

| 项目 | 值 |
|---|---|
| CI Run ID | `53002962868`（https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/53002962868） |
| Secret Scan Run | `53002962706`（success） |
| Artifact 名称 / ID | `lingmou-debug-apks` / **`18345796115`** |
| Artifact 压缩包大小（API 元数据） | `49,883,467` 字节 |
| `app-debug.apk` 大小 | **`112,665,481` 字节** |
| `app-debug.apk` SHA-256 | **`4ba389d5152a133d89ec7b8301ec0b6d161beddba79f2cf1d24d20f734cbad6f`** |
| `app-debug-androidTest.apk` 大小 / SHA-256 | `2,176,168` 字节 / `d185fbd2c7b3dee953701124be22e2f05200d3652ff44fb9cd69aa49349ea411` |
| APK 包信息（解析实测） | 包名 `com.lingmou.aicamera`，versionName `0.1.0`，versionCode `1`，minSdk 30，targetSdk 35；权限仅 `CAMERA` 与动态接收器权限 |

- 说明：Artifact ID `18345796115`、大小 `112,665,481` 与 SHA-256 `4ba389d5…` 属于同一个 APK（同一 CI Run 的同一 Artifact 内解压产物）。
- 报告提交后 GitHub 会为文档提交再触发一次 CI；PR #4 描述与交付回复中记录最终 HEAD 的最新 CI Run/Artifact；APK 以最新 HEAD 对应 CI Artifact 再核对（若因调试签名/构建环境导致不同，以 PR 描述记录的最新 Artifact 为准）。

## 8. AndroidTest 状态：仅编译，未实际执行

- `assembleDebugAndroidTest` 构建成功，**Android 仪器测试仅编译、未实际运行**；未执行 `connectedDebugAndroidTest`，没有模拟器/真机。
- 现有 17 条仪器测试（`CameraUiTest` 13、`MainActivityTest` 1、`PreviewTransformInstrumentedTest` 3）保持未删除；其通过状态**不能**宣称已运行。

## 9. 真机测试：未进行

- **未进行任何真机测试**；当前环境无 vivo X300 Pro（V2502A / PD2502）真机连接。P4-DEVICE-ACCEPTANCE-001 的 D01–D10 仍全部 `BLOCKED`，不因本次修复变为通过。
- 本次 `AiTimeoutSupervisor` / `AiAnalysisDispatcher` / `AiReaderRegistry` / `AiFrameHandoffGuard` 的行为由 JVM 单测与静态代码审查验证；Camera2Engine 与真实 ML Kit Task / vivo HAL 的集成行为仍需真机验证。

## 10. 尚存风险与限制

1. **降级时延未真机校准**：监督器默认 `timeoutMs=4s`、阈值 3，即挂起 Task 约在 12s 后降级；真实 ML Kit 任务耗时分布与设备上的合理阈值需真机校准。
2. **挂起 Task 的资源滞留**：超时期间不提前关闭 Image / Model Client / Reader，符合约束；若底层 ML Kit Task 永久不终态，旧资源只能等 Task 真正终态（或进程结束）释放，这是既有架构限制（OBS-02 保持）。
3. **降级后恢复需用户显式操作**：降级不会自动恢复；旧 Task 真终态后，需要用户切换 AI 开关（off/on）触发 `reset()` + 重新配置；未实现自动恢复（符合“没有安全恢复条件不得假装恢复”）。
4. **真实线程行为未设备验证**：`AiAnalysisDispatcher` 与 `callbackExecutor` 的主线程/后台线程分配由 JVM 测试替身与代码保证，vivo X300 Pro 上 UI 是否仍有掉帧、ML Kit 回调实际执行线程需真机 D02/D07 验证。
5. **Camera2Engine 集成路径未运行**：降级时重配 Session 去掉 AI 输出、保留 preview+JPEG，通过代码静态审查与 `AiSessionFallbackPolicy` 单测确认；`Camera2Engine` 本身不在 JVM 单测可执行范围，17 条仪器测试未运行。
6. **弱 tombstone 上限**：Registry 仅保留最近 32 个已关闭 Reader 的弱引用；超过上限后的极晚重复 `finishFrame` 返回 `UNKNOWN_KEEP_OPEN` 而非 `ALREADY_CLOSED`，但不会重复 close/释放（closeOnce 幂等）。
7. **`AiFrameFailureLedger.onWatchdogExpired` 保留为纯单元测试 API**：生产超时降级由 `AiTimeoutSupervisor` 接管，避免双计数；原有测试未删除。
8. **真机验收待办**：P4-DEVICE-ACCEPTANCE-001 的 D01–D10、飞行模式、长稳/温度/内存、拍照样本仍需设备环境完成；PR #4 不得合并，等待主管 AI 独立审计。

## 11. Git / PR 状态

- 代码与测试提交 SHA：`0cc88e0311530a722e7380a258d633a0867a54ae`（`fix(p4): add independent timeout degradation, background analysis and lifecycle cleanup`）
- 本报告文件提交后成为 PR #4 的最新提交；**最终提交 SHA** 以 PR #4 当前 head 与交付回复为准（报告自身无法包含自身提交 SHA）。
- `main`：`dacaeb1b11b67cd845f216f793a02aa9b20a23be`，未修改。
- PR #4：保持 OPEN、未合并，base 仍为 `feat/p3-camera2-engine`，未修改 base；PR 描述已更新为最新 HEAD / CI / APK / FIX-003 结果与未完成真机项。

## 12. 结论

- F-P4-07、F-P4-08、OBS-03、OBS-04 均已按任务书修复，并新增 32 条 JVM 测试覆盖要求场景；原有 162 条测试保持通过。
- 本地与 CI 验证一致：JVM 194/194 通过（0 失败、0 跳过），Lint 0 errors，Debug 与 AndroidTest APK 构建成功；本报告不将编译成功或 JVM 单测通过写成真机通过。
- 编码任务完成不等于 P4 最终验收通过；P4 最终验收仍需 vivo X300 Pro 真机测试，等待主管 AI 独立审计。
