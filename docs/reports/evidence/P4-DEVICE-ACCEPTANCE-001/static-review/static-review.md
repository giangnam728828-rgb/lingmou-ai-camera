# P4-DEVICE-ACCEPTANCE-001｜静态代码审查记录

- 审查对象：`feat/p4-ai-assist-001` @ `bce4e9ed05343aecceec218daeaf3cc861ee87eb`
- 审查方式：代码静态阅读 + 敏感 API 检索 + 当前 HEAD 的 CI JVM 测试结果核对
- **重要边界**：本文档是**代码静态审查**，不是真机验证。本环境无 ADB、无 Android SDK、无 USB 设备，无法连接 vivo X300 Pro（见 `../environment/device-connectivity-check.txt`）。文中的“观察项”均未在真机复现，不构成已确认的真机缺陷。

## 1. F-P4-03 AI Reader 生命周期

| 检查点 | 代码位置 | 结论 |
|---|---|---|
| Reader 按对象身份管理，避免值相等误关 | `app/src/main/java/com/lingmou/aicamera/ai/AiReaderRegistry.kt:22-32`（`IdentityHashMap`） | 设计成立 |
| 正常帧完成不关闭 ACTIVE Reader | `AiReaderRegistry.kt:44-55`、`129-136`；`Camera2Engine.kt:1073`、`1173-1178` | 帧完成仅释放租约，仅在 `DEFERRED` 且最后一个租约释放时 close |
| Session 重建时旧 Reader 延迟/立即关闭 | `Camera2Engine.kt:1407-1440`；`AiReaderRegistry.kt:61-72` | 有在途帧 → `DEFERRED`；无在途帧 → 立即关闭；不覆盖多个 deferred |
| 旧回调不影响新 Session Reader | `AiReaderRegistry.kt:45-55`（按对象身份查找 lease）；`Camera2Engine.kt:1068-1074` | 旧 Reader 的 `releaseAction` 只匹配旧对象 |
| close 恰好一次 | `AiReaderRegistry.kt:138-150`（`AtomicBoolean` + 异常抑制） | 设计成立 |
| 引擎关闭后在途帧仍释放 | `Camera2Engine.kt:1173-1178`（`cameraThread.post` 失败回退直接 `finishFrame`） | 存在兜底路径 |

- JVM 自动化覆盖（当前 HEAD CI artifact）：`AiReaderRegistryTest` 11 条全部通过；`AiAsyncLifecycleTest` 12 条全部通过（含 watchdog 与任务完成竞争 30 轮）。
- **真机未验证**：F-P4-03 的 vivo X300 Pro HAL 行为、连续 Session 重建与 `ImageReader already closed` 是否出现，仍需 D05 真机实测。

## 2. F-P4-05 ML Kit 异步 Task 与关闭协调

| 检查点 | 代码位置 | 结论 |
|---|---|---|
| 每条 Task 链持有一个模型 use lease | `AiModelClientCoordinator.kt:31-45`；`MlKitAiAssistant.kt:129-138` | lease 在链启动前获取，在任何终态释放一次 |
| close 等待在途链结束，空闲立即关闭 | `AiModelClientCoordinator.kt:47-60` | `requestClose` 后 `activeUses==0` 才执行底层 close，CAS 保证只关一次 |
| 标签 Task 成功、人脸 Task 未完成期间不提前 close | `MlKitAiAssistant.kt:170-226`（两条 stage 共用同一 lease，终态才 `releaseModelUse`） | 设计成立 |
| 重复 close / 重复 release 只关一次 | `AiModelClientCoordinator.kt:42-60` | 设计成立 |
| Engine close 不阻塞 CameraThread | `Camera2Engine.kt:594-623`（`aiExecutor.execute { requestClose() }`，拒绝时调用线程兜底） | 设计成立 |
| 终态只处理一次 | `AiTaskChainRunner.kt:114-183`（`synchronized(state).finished`）；`AiFrameJob.kt:30-36`（CAS） | 设计成立 |
| watchdog 过期 != 关闭 Image | `AiTaskChainRunner.kt:69-81` 只置 `expired`；`Camera2Engine.kt:1113-1116` 注释与实现均不关闭 Image | 设计成立 |

- JVM 自动化覆盖（当前 HEAD CI artifact）：`AiModelClientCoordinatorTest` 9 条全部通过；`AiWatchdogFailureLedgerTest` 5 条全部通过；`AiAsyncLifecycleTest` 12 条全部通过。
- **真机未验证**：真实 ML Kit Task 时序、模型客户端 close 耗时与竞争场景无法人工精确控制；本任务 D06 真机步骤 `BLOCKED`，不得视为已覆盖。

## 3. 静态审查观察项（未真机复现，非已确认缺陷）

以下为代码阅读发现的待验证/待评估点，交主管 AI 决定是否另立任务；本次未修改任何生产代码。

### OBS-01（性能关注）Task 回调默认在主线程，逐帧分析在主线程执行

- `AiTaskChainRunner.kt:103-111` 使用无 executor 参数的 `addOnSuccessListener/addOnFailureListener/addOnCanceledListener`。按 Google Play Services Tasks API 语义，此类重载的 listener 默认在主线程回调（代码未显式传入 executor）。
- `MlKitAiAssistant.kt:186-226` 把这些 listener 作为 Task 链回调；链成功时调用 `onCompleted`。
- `Camera2Engine.kt:1090-1109` 的 `onCompleted` 内直接调用 `aiRunner.analyze(...)`；`AiAnalysisRunner.kt:25-70` 会执行 `LumaViewTransformer`、`LightAnalyzer`、`SaliencyAnalyzer`、`PortraitCompositionAnalyzer`/`NonPortraitCompositionAdvisor`、`HorizonAnalyzer` 等计算。
- 影响评估：在 2 FPS 上限（`AiFrameGate.kt:12-14`，500ms 间隔）下，每帧一次的主线程计算可能带来 UI 掉帧/卡顿风险；单帧计算量取决于预览尺寸（亮度网格受限），未在真机测量。**需在 D02/D07 真机观察帧时间与卡顿**；若确认卡顿，属性能优化项（例如把收尾/分析切回 `aiExecutor` 或专用线程），本次不修改。

### OBS-02（已知限制）ML Kit Task 永不终态时资源只能滞留到最后终态

- `AiTaskChainRunner.kt:69-81` 的 watchdog 仅把当前帧标记 `expired`，不取消/不关闭 Image；`AiFrameJob.finish`（`AiFrameJob.kt:30-36`）只在 Task 真实 success/failure/cancel 终态调用。
- 若底层 ML Kit Task 永久卡死：该帧 `media.Image` 不关闭、Reader 保持 `DEFERRED`、模型 use lease 不释放。连续 3 次 watchdog 过期会触发 AI 降级（`AiFailure.kt:71-75`、`Camera2Engine.kt:1156-1165`），但旧资源只能等进程结束回收。
- 这是上一轮报告已记录的遗留风险（`docs/reports/P4-AUDIT-FIX-002-delivery-report.md:256`），本次静态审查确认代码行为与记录一致。**是否在真机出现需 D06/D07 观察**；在不违反“不提前关闭仍被 ML Kit 读取的 Image”约束下，当前实现无法强制释放。

### OBS-03（低风险）AiReaderRegistry 保留已关闭 Reader 条目

- `AiReaderRegistry.kt:23` 的 `IdentityHashMap` 只增不删；`closeOnce()`（`138-150`）置 `CLOSED` 但不从 map 移除。
- 影响：每次 Session 重建保留一个已关闭 `ImageReader` 的对象引用和 detach lambda，属于小型 Java 对象保留，**不是 native ImageReader 泄漏**；长时间高频重建（D05/D07）可能缓慢累积条目，但未真机测量，预计影响很小。

### OBS-04（极低概率健壮性）beginFrame 成功到 handedOff 之间的异常路径

- `Camera2Engine.kt:1047` 成功 `beginFrame(reader)` 后，到 `1067` 设置 `handedOff = true` 之间若抛出异常（例如极端 OOM 构造 `AiFrameContext`/`AiFrameJob` 失败），`finally`（`1122-1126`）只关闭 `Image`，不会调用 `aiReaderRegistry.finishFrame(reader)` 释放租约，Reader 将保持 in-flight 计数，后续无法正常关闭。
- 该区间仅包含简单赋值/对象构造，正常路径不存在已知异常源；标记为理论健壮性观察项，未真机复现。

## 4. D08 回退路径静态审查

- 传统 JPEG 拍照路径：`Camera2Engine.kt:269-334` 使用 `TEMPLATE_STILL_CAPTURE`，只 `addTarget(reader.surface)`（JPEG Reader，`292-293`），设置 `JPEG_ORIENTATION`（`301`）与既有 AF/AE/闪光/变焦/EV 参数；**不包含 AI analysis Surface，也不读取/改写 AI 状态**。
- AI 开关/不可用时的拍照保护：`requestAiReconfigure` 在 `CAPTURING` 状态只置 `aiReconfigurePending`（`584-592`），拍照完成后 `maybeApplyPendingAiReconfigure` 才重配（`1245`、`1266`、`1271-1280`）。
- 回退路径（`AiSessionFallbackPolicy.kt:31-47` + `Camera2Engine.kt`）：
  - AI Reader 创建失败 → 去掉 AI 输出，继续配置 `预览 + JPEG`（`816-843`）；
  - Session 配置超时 → 若有 AI 输出则降级并重建（`869-885`）；
  - `onConfigureFailed` → 若含 AI 输出则 `onSessionFallback` 后重建，仅非 AI Session 失败才 `handleFailure`（`916-935`）；
  - `createCaptureSession` 抛异常 → 同样去 AI 重试（`945-958`）；
  - 模型/连续失败降级 → `onAiModelUnavailable` 去 AI 输出并重配（`1180-1195`），`aiPlan.aiAvailable=false`，UI 显示不可用提示（`AiUiReducer`）。
- 结论：静态设计满足“AI 不可用不影响传统预览 + JPEG 拍照”，与 JVM 测试 `AiPipelineTest` 6 条、`PhotoSaverTest` 10 条一致；**真机触发方式（AI 资源初始化失败/输出不可用）未执行**。

## 5. D10 离线边界的构建事实（非真机）

- 合并 Manifest 解析（`../apk/apk-manifest-info.txt`，pyaxmlparser 实测）：权限仅 `android.permission.CAMERA` 与系统自动生成的 `com.lingmou.aicamera.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`；**无 `INTERNET`、`ACCESS_NETWORK_STATE`、存储权限**。
- APK 内容（`../apk/apk-bundled-assets.txt`，`unzip -l` 实测）：包含 `assets/mlkit_label_default_model/mobile_ica_8bit_with_metadata_tflite`、`assets/models_bundled/*`、四 ABI 的 `libface_detector_v2_jni.so`、`libmlkitcommonpipeline.so`。
- 代码检索：`app/src/main/java` 未发现 `HttpURLConnection` / OkHttp / Retrofit / `java.net.*` / `Socket` / `WebView` / Firebase / RemoteModel 使用；`INTERNET`/`ACCESS_NETWORK_STATE` 仅出现在 Manifest 的 `tools:node="remove"` 声明与注释中。
- 结论：离线运行在构建/代码层面具备静态条件；**飞行模式真机首次启动与 AI 运行仍需 D10 实测**。
