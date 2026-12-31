# P4-DEVICE-ACCEPTANCE-001 真机验收报告｜vivo X300 Pro

- 项目：灵眸相机（LINGMOU AI CAMERA）
- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- 任务编号：P4-DEVICE-ACCEPTANCE-001
- 执行角色：编码 AI / 真机测试执行 AI
- 审核角色：主管 AI（独立审计）
- 目标设备：vivo X300 Pro（V2502A / PD2502）
- 目标分支：`feat/p4-ai-assist-001`
- 基线 HEAD：`bce4e9ed05343aecceec218daeaf3cc861ee87eb`
- PR：#4（https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/4）
- 报告日期：2026-12-31（UTC）

> **结论先行：本次真机验收 `BLOCKED`，未能执行 D01–D10 任何一项真机测试。**
>
> 当前执行环境是无 ADB、无 Android SDK、无 USB 设备的 Linux 沙箱，无法连接 vivo X300 Pro，无法安装 APK、无法进行真机操作，也无法采集真机截图、录屏、Logcat、内存、温度或拍照样本。本报告如实记录这一限制；已完成并留证的工作仅限**基线核对、APK 来源与 SHA-256 校验、当前 HEAD 的 CI 自动化测试/Lint 汇总、代码静态审查**。这些证据明确区别于真机验证，**不得**将本报告视为 vivo X300 Pro 真机验收通过，也不构成 PR #4 合并批准。

## 1. 仓库、分支和 HEAD 信息

| 项目 | 任务要求 | 实际核对结果 | 结论 |
|---|---|---|---|
| 仓库 | `giangnam728828-rgb/lingmou-ai-camera` | 默认分支 `main`，public | 一致 |
| 当前分支 | `feat/p4-ai-assist-001` | `feat/p4-ai-assist-001` | 一致 |
| 当前 HEAD | `bce4e9ed05343aecceec218daeaf3cc861ee87eb` | `bce4e9ed05343aecceec218daeaf3cc861ee87eb`（本地 `HEAD`、`origin/feat/p4-ai-assist-001`、PR #4 `head.sha` 三者一致） | 一致，未变化 |
| PR #4 状态 | OPEN，未合并 | `state=open`，`merged=false`，`mergeable=true`，`commits=6`，`changed_files=51` | 一致 |
| PR #4 base | `feat/p3-camera2-engine` | `base.ref=feat/p3-camera2-engine`，`base.sha=415c4ea3742cc55ca3ebf4ac82ec41fdc21144d8` | 一致 |
| `main` | 未被修改 | `dacaeb1b11b67cd845f216f793a02aa9b20a23be`，与既有 `P4-AI-ASSIST-001` 报告记录的 main SHA 一致 | 未发现改动 |
| 工作区 | 无未提交意外改动 | 克隆后 `git status --porcelain` 为空；本次仅新增本报告与证据文件 | 一致 |

- 基线提交 `bce4e9e` 的检查状态（GitHub API）：`build`（Android CI run `52990701830`）**success**；`gitleaks`（Secret Scan run `52990701750`）**success**；CodeRabbit 为 skipped。
- 证据：`docs/reports/evidence/P4-DEVICE-ACCEPTANCE-001/baseline/`（`baseline-summary.txt`、`pr-4.json`、`run-52990701830.json`、`run-52990701830-artifacts.json`、`branches.json`、`artifact-*.json`）。

## 2. 设备详细信息

| 项目 | 记录 |
|---|---|
| 目标设备（任务书指定） | vivo X300 Pro，型号 V2502A / PD2502 |
| 实际连接设备 | **无**（无 ADB、无 USB 设备节点、无 Android SDK，未连接任何真机） |
| 设备型号（实测） | `NOT_AVAILABLE` |
| Android 版本 | `NOT_AVAILABLE` |
| 系统版本 / OriginOS 版本 | `NOT_AVAILABLE` |
| 系统安全补丁日期 | `NOT_AVAILABLE` |
| 可用存储空间 | `NOT_AVAILABLE` |
| 测试开始时电量 | `NOT_AVAILABLE` |
| 测试开始时设备温度 | `NOT_AVAILABLE` |
| APK 版本（来自 APK Manifest 解析，非设备安装） | `versionName=0.1.0`，`versionCode=1`，`minSdk=30`，`targetSdk=35`，包名 `com.lingmou.aicamera` |
| APK SHA-256 | `051ccf580344dd2eb5a2c553ff234e86c72d95d0e5ad3bbea7d587f0319f0c24`（已核对匹配） |

设备探测证据：`docs/reports/evidence/P4-DEVICE-ACCEPTANCE-001/environment/device-connectivity-check.txt`（`adb: not found`、`/dev/bus/usb` 不存在、`ANDROID_HOME` 为空）。**没有任何设备端数据被推测或伪造。**

## 3. APK 来源与 SHA-256

来源与任务书给定 CI Artifact 相同，且已重新下载、解压、实算校验：

| 项目 | 实测结果 |
|---|---|
| CI Run | `52990701830`（Android CI，`completed` / `success`，`event=push`，`head_branch=feat/p4-ai-assist-001`，`head_sha=bce4e9ed…`，运行页：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52990701830） |
| Artifact | `lingmou-debug-apks`，ID `18339999761`，未过期 |
| Artifact zip | 大小 `49,874,429` 字节；SHA-256 `10f43b601f76499f6594f4bb435b0d3b3b645b48d02b1459da4db1ea643f26ff`（与 GitHub API 返回的 `digest` 一致） |
| `app-debug.apk` | 大小 **112,632,713 字节**；SHA-256 **`051ccf580344dd2eb5a2c553ff234e86c72d95d0e5ad3bbea7d587f0319f0c24`** |
| 与任务书基线值对比 | 大小匹配 **YES**；SHA-256 匹配 **YES** |
| `app-debug-androidTest.apk` | 大小 `2,176,168` 字节；SHA-256 `6af7faf14a89ba1507f4b1017ae3f1eacf5046bd38b36e5ffda89591a63522aa` |
| APK Manifest 实测 | 权限仅 `android.permission.CAMERA` 与 `com.lingmou.aicamera.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`；无 `INTERNET`、`ACCESS_NETWORK_STATE`、存储权限 |
| 离线模型资产实测 | APK 内含 `assets/mlkit_label_default_model/mobile_ica_8bit_with_metadata_tflite`、`assets/models_bundled/*`、四 ABI 的 `libface_detector_v2_jni.so` 与 `libmlkitcommonpipeline.so` |

- 证据：`.../apk/apk-verification.txt`、`.../apk/apk-manifest-info.txt`、`.../apk/apk-bundled-assets.txt`。
- **状态：PASS（仅指 APK 来源与完整性校验通过，不代表任何真机测试通过）。**

## 4. D01–D10 测试结果表

> 说明：真机状态均为 `BLOCKED`（原因：执行环境无物理设备连接）。最后一列是**非真机**补充材料，已明确标注类型，不可视为真机结果。

| 编号 | 测试项 | 真机状态 | 真机执行情况 | 非真机补充（自动化测试 / 静态审查，非真机） |
|---|---|---|---|---|
| D01 | 首次启动 | **BLOCKED** | 未执行（无法安装/启动/授权） | CI 构建成功；静态审查启动、权限、会话配置路径；无启动耗时、截图、Logcat |
| D02 | AI 连续分析 | **BLOCKED** | 未执行（未连续观察 3 分钟） | JVM 单测覆盖帧门控/管线；静态审查帧管线；发现观察项 OBS-01、OBS-02 |
| D03 | AI 关闭与重新开启 | **BLOCKED** | 未执行（未做 10 次开关） | 静态审查 `setAiAssistEnabled`/重配/代际丢弃；JVM 单测覆盖开关状态流 |
| D04 | 前后摄切换 | **BLOCKED** | 未执行（未做 5 轮切换） | 静态审查切换/重建路径；JVM 单测 `PreviewTransformTest` 21 条、`FaceOverlayMapperTest` 5 条 |
| D05 | 连续 Session 重建 | **BLOCKED** | 未执行（未做 10 轮） | 静态审查 `AiReaderRegistry`；JVM 单测 `AiReaderRegistryTest` 11 条通过；无真机 Logcat |
| D06 | ML Kit 异步任务与关闭协调 | **BLOCKED** | 未执行（未做 10 次时序操作；真机真实 Task 时序无法人工精确控制） | 静态审查 `AiModelClientCoordinator`/`AiTaskChainRunner`；JVM 单测 9 条 + `AiAsyncLifecycleTest` 12 条通过 |
| D07 | 长时间连续运行（30 分钟） | **BLOCKED** | 未执行（无设备、无 30 分钟运行） | 温度/内存/帧率/电量数据全部 `NOT_AVAILABLE`；仅有架构静态约束与 OBS-01/OBS-02 |
| D08 | AI 不可用时的传统相机回退 | **BLOCKED** | 真机故障场景未执行 | 自动化测试验证：JVM 策略/管线单测（`AiPipelineTest` 6 条等，CI 162/162）；代码静态审查：回退路径与拍照隔离（详见 §5 D08） |
| D09 | 拍照功能 | **BLOCKED** | 未执行（AI 开 10 张 / AI 关 5 张均未拍） | 静态审查 `capture()` 仅以 JPEG ImageReader 为目标、AI 不改拍照参数；无照片样本 |
| D10 | 权限与离线行为 | **BLOCKED** | 飞行模式真机步骤未执行 | APK 实测权限与内置模型资产、无 INTERNET 字符串；代码静态审查无网络调用；飞行模式运行未实测 |

## 5. 每项测试的实际操作过程

> 通用前置（实际执行）：① 环境探测（`adb`、USB、Android SDK）→ 无设备；② `gh api` 核对仓库/PR/CI；③ 克隆并检出 `feat/p4-ai-assist-001`；④ 下载 CI Artifact，解压并实算 APK 大小/SHA-256；⑤ 解析 APK Manifest 与内容；⑥ 汇总 CI 测试 XML/Lint；⑦ 静态阅读关键代码。**以下每项的“真机步骤”均未执行。**

### D01 首次启动 — BLOCKED

- **实际操作**：环境探测确认无法连接设备，APK 无法安装；静态审查 `MainActivity` → `Camera2Engine` 的权限/打开/会话路径（`Camera2Engine.kt:629-798`、`800-958`），APK Manifest 仅声明 `CAMERA`；核对 CI 构建成功。**未产生**启动耗时、界面截图、异常日志（均 `NOT_AVAILABLE`）。
- **未执行的真机步骤**：`adb install -r app-debug.apk` → 首次启动 → 授予相机权限 → 检查预览与 AI 初始状态、崩溃/黑屏/持续加载。

### D02 AI 连续分析 — BLOCKED

- **实际操作**：静态审查帧管线：`acquireLatestImage()`（`Camera2Engine.kt:1032-1037`）、`AiFrameGate` 500ms 间隔/单帧在途（`AiFrameGate.kt:12-51`）、4s watchdog（`MlKitAiAssistant.kt:252`）、Reader 生命周期（`AiReaderRegistry.kt`）、分析聚合（`AiAnalysisRunner.kt:25-70`）。CI JVM 测试 162/162 通过（非真机）。发现两项静态观察：主线程逐帧分析负载（OBS-01）、Task 永久卡死时资源滞留（OBS-02）。
- **未执行**：3 分钟连续场景分析、帧率/卡顿观察、Logcat；无截图/录屏。**不能确认**真机上“只分析一帧后停止”或 Reader 提前关闭是否发生。

### D03 AI 关闭与重新开启 — BLOCKED

- **实际操作**：静态审查 `setAiAssistEnabled`（`Camera2Engine.kt:555-582`）：关闭时 `aiGate.newGeneration()`、`onUserDisable`、清 UI AI 状态并在含 AI 输出时重配；开启时重选分析尺寸、`onUserEnable`、支持则重配；`requestAiReconfigure` 在拍照中延迟（`584-592`）。旧 generation 的回调在 `onAnalysisImageAvailable`/`onCompleted`/`onFailure` 被丢弃（`1040-1042`、`1092`、`1102`）。JVM `AiPipelineTest` 覆盖开关/代际/结果忽略。
- **未执行**：10 次开关循环、5 秒等待、推理停止/恢复与资源泄漏观察。

### D04 前后摄切换 — BLOCKED

- **实际操作**：静态审查 `switchCamera()`（`Camera2Engine.kt:251-267`）：`closeCameraResources` → `closeSessionAndReader`（deactivate 旧 AI Reader、`aiGate.newGeneration()`）→ 重新打开目标摄像头并按 `aiPlan` 建新 Session；新 Reader 注册为 ACTIVE。镜像/方向/人脸框映射由 JVM 单测 `PreviewTransformTest` 21 条、`FaceOverlayMapperTest` 5 条覆盖（非真机）。
- **未执行**：5 轮前后摄切换、前摄镜像与方向、人脸框位置、真实预览质量检查。

### D05 连续 Session 重建 — BLOCKED

- **实际操作**：静态审查 `AiReaderRegistry`（`AiReaderRegistry.kt:22-157`）与 `closeSessionAndReader`（`Camera2Engine.kt:1407-1440`）：按对象身份管理 Reader，`deactivate` 有在途帧转 DEFERRED、无在途立即 close，`closeOnce` 保证一次；旧回调只关闭旧 Reader。JVM `AiReaderRegistryTest` 11 条（含连续重建、旧回调不影响新 Reader、引擎关闭兜底）全部通过（CI，非真机）。静态识别低风险观察 OBS-03、OBS-04。
- **未执行**：10 轮真机 Session 重建、`ImageReader already closed` / `CameraAccessException` / Session 配置失败的真机 Logcat（`NOT_AVAILABLE`）。

### D06 ML Kit 异步任务与关闭协调 — BLOCKED

- **实际操作**：静态审查 `AiModelClientCoordinator.kt:31-60`（use lease、延迟 close、close-once）、`MlKitAiAssistant.kt:120-249`（链级 lease 与终态释放）、`AiTaskChainRunner.kt:69-183`（watchdog 仅失效结果、不关闭 Image；终态只处理一次）、`Camera2Engine.kt:594-623`（引擎关闭经 `aiExecutor` requestClose）。CI JVM 测试：`AiModelClientCoordinatorTest` 9 条、`AiWatchdogFailureLedgerTest` 5 条、`AiAsyncLifecycleTest` 12 条（含并发终态）全部通过（非真机）。
- **如实记录**：真机 ML Kit Task 的精确执行时序无法人工控制；且本环境无设备。**未执行** 10 次“分析中关闭 AI → 切换相机”操作；不宣称覆盖了真实竞争场景；未采集模型客户端提前关闭/Task 异常/崩溃的真机日志。

### D07 长时间连续运行 — BLOCKED

- **实际操作**：仅完成架构静态审查（≤2 FPS、单帧在途、`acquireLatestImage` 丢旧帧、不保留大帧）与 CI 单测核对；未进行 30 分钟真机运行。
- **未执行/不可得**：开始/结束时间、AI 持续工作观察、预览掉帧、内存增长、温控降频/发热、温度数据——全部 `NOT_AVAILABLE`，未编造。

### D08 AI 不可用时的传统相机回退 — BLOCKED（真机）；自动化测试与静态审查另列

- **真机验证**：**未执行**（安全复现 AI 初始化失败/分析输出不可用需要设备；未修改生产 APK 或注入异常）。
- **自动化测试验证（JVM，非真机）**：当前 HEAD 的 CI 162/162 通过，其中 `AiPipelineTest` 6 条覆盖 AI 输出/Session 失败→去 AI 输出、Reader 失败、模型不可用、设备不支持、不循环降级、用户重新开启；`PhotoSaverTest` 10 条覆盖 JPEG 保存（`AiPipelineTest`、`PhotoSaverTest` 源码位于 `app/src/test/java/...`）。这属于**自动化测试验证**，不等于设备端回退验证。
- **代码静态审查**：`Camera2Engine.kt:816-843`（AI Reader 创建失败→仅预览+JPEG）、`869-885`（Session 超时→去 AI 重试）、`916-935`（`onConfigureFailed`→含 AI 则降级重建，仅非 AI Session 失败才 `handleFailure`）、`945-958`（创建 Session 异常→去 AI 重试）、`1180-1195`（模型/连续失败→`aiAvailable=false` 并重配）；`AiSessionFallbackPolicy.kt:31-47` 定义降级计划。结论（静态）：AI 故障不会升级为整个相机失败，传统预览+JPEG 路径保留。
- **结论**：真机 D08 = `BLOCKED`；自动化测试 = 通过（JVM）；静态审查 = 设计成立。

### D09 拍照功能 — BLOCKED

- **实际操作**：静态审查 `capture()`（`Camera2Engine.kt:269-334`）：`TEMPLATE_STILL_CAPTURE` 仅 `addTarget(reader.surface)`（JPEG ImageReader），设置 `JPEG_ORIENTATION`（`301`，由 `1397-1405` 按传感器方向与显示旋转计算），沿用既有 AF/AE/闪光/变焦/EV 参数；AI 状态与 AI Surface 不参与拍照请求；拍照期间 AI 重配延后（`584-592`、`1245`、`1266`、`1271-1280`）。JVM `PhotoSaverTest` 10 条通过（非真机）。
- **未执行**：AI 开启拍 10 张、关闭拍 5 张、保存位置/方向/画面检查；照片样本 `NOT_AVAILABLE`。

### D10 权限与离线行为 — BLOCKED

- **实际操作（构建/代码层）**：APK Manifest 实测权限仅 `CAMERA` + 动态接收器权限（`apk-manifest-info.txt`）；APK 内 bundled 模型资产与 JNI 库存在（`apk-bundled-assets.txt`）；`strings` 检索 `android.permission.INTERNET` 结果为 0；主代码检索无 `HttpURLConnection`/OkHttp/Retrofit/`java.net`/`Socket`/Firebase/RemoteModel 调用；Manifest 用 `tools:node="remove"` 移除传递的 `INTERNET`/`ACCESS_NETWORK_STATE`。
- **未执行**：真机飞行模式启动、AI 运行、权限弹窗/拒绝场景与网络请求观察（`BLOCKED`）。

## 6. 截图、录屏和日志文件路径

| 证据类别 | 状态 | 路径 / 说明 |
|---|---|---|
| 设备信息截图 | `NOT_AVAILABLE` | 未连接设备，无截图 |
| 每项测试操作截图/录屏 | `NOT_AVAILABLE` | 未连接设备，未生成 |
| 真机 Logcat | `NOT_AVAILABLE` | 未连接设备，未采集 |
| 崩溃日志与异常堆栈 | `NOT_AVAILABLE` | 未运行真机，无真机崩溃日志 |
| 运行前后内存数据 | `NOT_AVAILABLE` | 未连接设备，无 `dumpsys meminfo` |
| 长时间运行温度数据 | `NOT_AVAILABLE` | 未连接设备，未采集温控数据 |
| 拍照结果样本 | `NOT_AVAILABLE` | 未拍摄，无样本文件 |
| 环境探测记录 | 已保存 | `docs/reports/evidence/P4-DEVICE-ACCEPTANCE-001/environment/device-connectivity-check.txt` |
| 基线 API 快照 | 已保存 | `.../baseline/`（`baseline-summary.txt`、`pr-4.json`、`run-52990701830.json`、`run-52990701830-artifacts.json`、`artifact-18339999761.json`、`artifact-18341040518.json`、`branches.json`） |
| APK 校验与解析 | 已保存 | `.../apk/apk-verification.txt`、`apk-manifest-info.txt`、`apk-bundled-assets.txt` |
| CI 自动化测试证据 | 已保存 | `.../ci/unit-test-summary.txt`、`.../ci/test-results/TEST-*.xml`（25 个测试类，来自 CI artifact `18341040518`） |
| CI Lint 证据 | 已保存 | `.../ci/lint-results-debug.txt`、`.../ci/lint-summary.txt` |
| 静态审查记录 | 已保存 | `.../static-review/static-review.md` |

以上证据根目录：`docs/reports/evidence/P4-DEVICE-ACCEPTANCE-001/`。**证据目录中没有也不应存在任何伪造的真机截图、Logcat、温度或拍照样本。**

## 7. 发现的问题及复现方式

- **真机缺陷**：**0 个已确认缺陷**。未执行真机测试，无法建立真机缺陷单或给出真机复现步骤。
- **静态审查观察项（非真机复现，不构成已确认缺陷）**：完整描述与代码位置见 `evidence/.../static-review/static-review.md`。

| 编号 | 类型 | 概述 | 代码位置 | 后续验证 |
|---|---|---|---|---|
| OBS-01 | 性能关注（静态） | GMS Tasks 无 executor 的 listener 默认在主线程回调；`onCompleted` 中执行 `aiRunner.analyze`，每帧（≤2 FPS）在主线程做亮度/光线/构图/水平线计算，存在 UI 掉帧风险 | `AiTaskChainRunner.kt:103-111`、`MlKitAiAssistant.kt:186-226`、`Camera2Engine.kt:1090-1109`、`AiAnalysisRunner.kt:25-70` | 真机 D02/D07 观察帧时间与卡顿；如确认可另立性能优化任务（本次未改代码） |
| OBS-02 | 已知限制（静态确认） | ML Kit Task 永久不终态时，watchdog 只标记 `expired`，不关闭 Image、不释放模型 lease、Reader 保持 DEFERRED；连续 3 次超时触发 AI 降级，但旧资源滞留到进程结束 | `AiTaskChainRunner.kt:69-81`、`AiFrameJob.kt:30-36`、`Camera2Engine.kt:1156-1165`；上轮报告 `P4-AUDIT-FIX-002-delivery-report.md:256` | 真机 D06/D07 观察是否出现卡死；受“不提前关闭仍被使用的 Image”约束，暂无法强制释放 |
| OBS-03 | 低风险（静态） | `AiReaderRegistry` 的 `IdentityHashMap` 只增不删，已关闭 Reader 的 Java 对象条目保留至引擎销毁（非 native 泄漏） | `AiReaderRegistry.kt:23`、`97-106`、`138-150` | 长时间高频重建时观察（预计影响小） |
| OBS-04 | 极低概率健壮性（静态） | `beginFrame` 成功到 `handedOff=true` 之间若抛异常（如极端 OOM），`finally` 只关闭 Image，未释放 Reader 租约 | `Camera2Engine.kt:1047-1067`、`1122-1126` | 理论路径，正常流程无已知异常源 |

- 静态审查**未发现** F-P4-03（Reader 生命周期）与 F-P4-05（模型关闭协调）在正常路径上的明显逻辑错误；相关设计结论与 JVM 测试一致。以上 OBS 是否升级为缺陷由主管 AI 评估，本次不擅自修改生产代码。

## 8. 内存、温度和运行稳定性数据

| 数据项 | 结果 |
|---|---|
| 运行前后内存（PSS/Java Heap/Native） | `NOT_AVAILABLE` |
| 运行期间温度 / 温控降频 | `NOT_AVAILABLE` |
| 预览掉帧 / 帧时间 | `NOT_AVAILABLE` |
| AI 是否持续工作（30 分钟） | `NOT_AVAILABLE`（未运行） |
| 崩溃 / ANR / 长时间稳定性 | `NOT_AVAILABLE`（未运行） |
| 运行开始/结束时间 | `NOT_AVAILABLE`（未运行） |

未采集任何设备端内存、温度或稳定性数据，未编造。可引用的仅有当前 HEAD 的 CI 结果：**JVM 单元测试 162/162 通过（0 失败、0 跳过，25 个测试类）**，**Lint 0 errors / 28 warnings**，`testDebugUnitTest`/`lintDebug`/`assembleDebug`/`assembleDebugAndroidTest` 的 CI Job 成功（run `52990701830`）。这些是**构建与 JVM 测试结果，不是真机结果**。

## 9. 未完成测试及原因

| 未完成项 | 状态 | 原因 |
|---|---|---|
| D01–D10 全部真机测试 | `BLOCKED` | 执行环境无 ADB、无 Android SDK、无 USB 设备节点，无法连接 vivo X300 Pro，无法安装/操作/采集 |
| Android 仪器测试 17 条（`CameraUiTest` 13、`MainActivityTest` 1、`PreviewTransformInstrumentedTest` 3） | 未执行（已编译） | 需要连接真机/模拟器运行 `connectedDebugAndroidTest`；本环境无设备 |
| 设备信息、启动耗时、每项截图/录屏、真机 Logcat、崩溃日志 | `NOT_AVAILABLE` | 未连接设备 |
| 30 分钟长稳运行、内存、温度、电量 | `NOT_AVAILABLE` | 未连接设备，未运行 |
| 拍照样本 | `NOT_AVAILABLE` | 未连接设备，未拍摄 |
| D08 真机故障注入/回退验证 | `BLOCKED` | 无设备；不修改生产 APK 或注入异常伪造结果 |

## 10. 最终测试结论

1. **准备项**：
   - 基线核对：**PASS** — 分支/HEAD/PR/`main`/工作区均与任务书一致，HEAD 未变化。
   - APK 校验：**PASS** — CI Artifact `18339999761` 来自 run `52990701830`（HEAD `bce4e9e`），`app-debug.apk` 大小 `112,632,713` 字节、SHA-256 `051ccf58…9f0c24`，与任务书基线完全匹配。
   - 当前 HEAD 的 CI：Android CI `success`、Secret Scan `success`；JVM 162/162 通过、Lint 0 errors/28 warnings（**非真机**）。
2. **真机验收**：**BLOCKED / 未完成** — D01–D10 全部未在 vivo X300 Pro 上执行；没有任何真机截图、录屏、Logcat、内存、温度或拍照证据。**本报告不能作为 P4 真机验收通过，也不代表 P4 获得最终验收或合并批准。**
3. **静态审查**：完成 F-P4-03、F-P4-05、D08 回退、D09 拍照隔离、D10 离线构建事实的代码审查；未发现正常路径的明显逻辑错误，记录 4 项待真机确认的观察项（OBS-01 ~ OBS-04）。
4. **Git / PR 状态**：本报告与证据仅提交到 `feat/p4-ai-assist-001`；未修改生产代码、未修改已有测试、未修改 `main`、未修改 PR #4 base、未合并 PR #4。提交后 PR #4 保持 **OPEN、未合并**，head 更新为本报告提交 SHA（见提交记录）。
5. **后续**：需由具备 vivo X300 Pro 真机的执行者按 D01–D10 复测并采集证据（命令参考附录 A），再交由主管 AI 独立审计。

---

## 附录 A：真机复测命令参考（本次未执行）

> 下列命令仅作为有设备环境时的操作参考，**本次均未执行**；执行前请确认 `adb devices` 已识别设备并核对 APK SHA-256。

```bash
# 0) 设备与 APK 校验
adb devices -l
sha256sum app-debug.apk   # 期望 051ccf580344dd2eb5a2c553ff234e86c72d95d0e5ad3bbea7d587f0319f0c24
adb install -r app-debug.apk
adb shell dumpsys package com.lingmou.aicamera | grep -E "versionName|versionCode|requested permissions|CAMERA|INTERNET"

# 1) 清空日志并开始采集（另开终端持续抓取）
adb logcat -c
adb logcat -v threadtime | grep -Ei "ImageReader|CameraCaptureSession|CameraDevice|MLKit|Task|RejectedExecutionException|IllegalStateException|already closed|OutOfMemoryError|CameraAccessException|FATAL EXCEPTION|AndroidRuntime"

# 2) 内存 / 电量 / 温度（运行前、运行中、运行后各采样一次）
adb shell dumpsys meminfo com.lingmou.aicamera
adb shell dumpsys battery
adb shell dumpsys thermalservice    # 或按设备权限读取 /sys/class/thermal/thermal_zone*/temp

# 3) 截图 / 录屏
adb exec-out screencap -p > d01_launch.png
adb shell screenrecord --time-limit 180 /sdcard/d02_ai_3min.mp4 && adb pull /sdcard/d02_ai_3min.mp4

# 4) 拍照样本（应用保存至系统相册后，按实际路径拉取）
adb shell content query --uri content://media/external/images/media --projection _display_name:relative_path
adb pull /sdcard/DCIM/ <local_dir>/
```

## 附录 B：证据文件清单

根目录：`docs/reports/evidence/P4-DEVICE-ACCEPTANCE-001/`

- `environment/device-connectivity-check.txt` — ADB/USB/SDK 缺失的环境实测记录
- `baseline/baseline-summary.txt`、`pr-4.json`、`run-52990701830.json`、`run-52990701830-artifacts.json`、`artifact-18339999761.json`、`artifact-18341040518.json`、`branches.json`
- `apk/apk-verification.txt`、`apk-manifest-info.txt`、`apk-bundled-assets.txt`
- `ci/unit-test-summary.txt`、`ci/lint-results-debug.txt`、`ci/lint-summary.txt`、`ci/test-results/TEST-*.xml`（25 个文件）
- `static-review/static-review.md`

**未包含（设备不可用）**：真机截图、录屏、Logcat、崩溃日志、内存/温度数据、拍照样本。
