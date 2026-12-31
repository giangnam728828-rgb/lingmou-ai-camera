# P4-AI-ASSIST-001 交付报告｜本地 AI 场景识别与摄影辅助

- 项目：灵眸相机 LINGMOU AI CAMERA
- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- 分支：`feat/p4-ai-assist-001`
- P4 基线（P3 最新 head）：`415c4ea3742cc55ca3ebf4ac82ec41fdc21144d8`
- P3 文档收尾提交：`415c4ea3742cc55ca3ebf4ac82ec41fdc21144d8`（`docs(p3): record user-reported vivo X300 Pro acceptance pass for FIX-005`）
- P4 代码提交：`5a4d1f8dd995aa59413edcbf0bb39e53857fbd86`（`feat(p4): add bundled local ai scene, composition, light and horizon assistance`）
- PR #4：https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/4（**OPEN、未合并**，base `feat/p3-camera2-engine`，堆叠 PR）
- `main`：`dacaeb1b11b67cd845f216f793a02aa9b20a23be`（未修改）
- P2 分支 / PR #2：head `a12084cda7e1423960f7a3e77b8c660705e17fea`，未修改，未合并
- PR #3：仍 OPEN、未合并

## 1. P3 文档收尾（P4 前置）

| 项目 | 内容 |
|---|---|
| 提交 | `415c4ea3742cc55ca3ebf4ac82ec41fdc21144d8` |
| 修改文件 | `docs/reports/P3-CAMERA2-ENGINE-001-delivery-report.md`、`README.md` |
| 内容 | 写入 FIX-005 代码 `10180cd`、文档 `f73c922`、APK SHA-256 `76c865cb…`；记录用户确认此前列出的 P3 真机验收项目正常，证据类型 **`USER_REPORTED_DEVICE_PASS`**（无伪造日志/截图）；保留 Android 仪器测试“已编译、未执行”；更新 PR #3 标题与描述 |
| CI / Secret Scan | Android CI PR `52938200164` success / push `52938191794` success；Secret Scan PR `52938200198` success / push `52938192167` success |

## 2. P4 实现范围

### 2.1 模型依赖与离线边界

- `gradle/libs.versions.toml` 集中声明版本：`mlkitImageLabeling = "17.0.9"`、`mlkitFaceDetection = "16.1.7"`；`app/build.gradle.kts` 仅引用版本目录别名：
  - `com.google.mlkit:image-labeling:17.0.9`（bundled）
  - `com.google.mlkit:face-detection:16.1.7`（bundled）
- APK 内已确认包含 bundled 模型资产：`assets/mlkit_label_default_model/mobile_ica_8bit_with_metadata_tflite`、`assets/models_bundled/*`（blazeface/fssd 等）及 `libface_detector_v2_jni.so`、`libmlkitcommonpipeline.so`；不依赖首次联网下载，不使用 Firebase 托管模型。
- ML Kit 传递依赖 Manifest 自带 `INTERNET` 与 `ACCESS_NETWORK_STATE`；已在 `app/src/main/AndroidManifest.xml` 使用 `tools:node="remove"` 移除。最终合并 Manifest 与 `aapt2` 权限仅 `android.permission.CAMERA`（以及系统自动生成的 `com.lingmou.aicamera.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`），**无 INTERNET / ACCESS_NETWORK_STATE / 存储权限**。
- 不上传画面，不保存分析帧，不保留高分辨率 Bitmap；仅人脸检测，不做身份识别/身份匹配/情绪推断；未引入依赖 Google Play Services 下载的物体框模型；非人像构图使用亮度梯度显著性/边缘启发式并明确标注非语义物体检测。
- 模型初始化或推理失败抛出 `AiModelUnavailableException`，引擎转入 AI 不可用回退，不影响传统相机。

### 2.2 Camera2 分析输出与降级

- `CameraHardwareReader` 从 `SCALER_STREAM_CONFIGURATION_MAP.getOutputSizes(YUV_420_888)` 读取 `analysisSizes`；`AiAnalysisSizeSelector` 按预览宽高比优先选择约 `640×360`（16:9）或 `640×480`（4:3），无固定尺寸假设，尺寸缺失/非法安全回退/返回 null。
- `Camera2Engine` 在预览 + JPEG 之外按 AI 开关与能力创建 `ImageReader(YUV_420_888, maxImages=2)`；分析 Surface 仅加入预览重复请求的 target 列表，不改 JPEG 拍照请求目标/方向/参数。
- **P0 降级**（`AiSessionFallbackPolicy` + 引擎实现）：
  1. 优先配置 `预览 + JPEG + AI YUV`；
  2. 分析 reader 创建失败 / Session `onConfigureFailed` / 超时 / 异常时，释放 AI reader 与资源，`aiAvailable=false`，记录原因并自动以 `预览 + JPEG` 重建 Session；
  3. 传统预览与拍照继续可用；UI 显示“AI 分析暂不可用，传统相机继续可用”，**不调用通用相机错误处理、不关闭整个相机**；
  4. 非 AI Session 再失败才走原有 `handleFailure`。
- 帧处理与资源：
  - `ImageReader.acquireLatestImage()` 取最新帧；
  - 独立单线程 `lingmou-ai` 执行 ML Kit 推理，不阻塞 `CameraThread`/主线程；
  - `AiFrameGate`：同一时间最多一个推理在途、起始间隔 ≥500ms（上限 2 FPS）、繁忙/超频帧直接丢弃，不积压队列；
  - generation token 在 Session 重建/切换/开关/停止时递增，过期回调与结果被丢弃；
  - 所有路径（成功、异常、取消、过期、交接前丢弃）通过 `AiResourceGuard` / `finally` 关闭 `Image`；
  - 推理后仅发布小体积结果对象到主线程，不保存全分辨率帧。
- AI 开关：`setAiAssistEnabled` 关闭时递增 generation、清空 UI AI 状态并重配为无 AI Session（若当前在拍照则延迟到拍照结束）；开启时在设备支持时重配 `预览 + JPEG + AI YUV`；不支持或回退时 UI 显示不可用。

### 2.3 场景、构图、光线、水平线模块

| 模块 | 文件 | 实现要点 |
|---|---|---|
| 场景映射 | `ai/SceneLabelMapper.kt` | 原始标签仅内部映射为人像/风景/食物/宠物/建筑·城市/植物/室内/天空·海岸·山景/夜景·低光/其他；词组规则（street light、living room、blue sky 等）；加权聚合不向 UI 输出原始标签 |
| 场景防抖 | `ai/SceneConfidenceEvaluator.kt` | 最低分 0.55、领先幅度 0.06、连续 2 帧确认、置信度平滑、连续 3 帧不确定清空；单帧不切换；人脸检测加人像强信号；不确定显示“正在识别/未识别”；`reset()` 清状态 |
| ML Kit 适配 | `ai/MlKitAiAssistant.kt` | bundled `ImageLabeler` + `FaceDetector`（FAST、无 landmark/contour/classification）；`InputImage.fromMediaImage(image, rotation)`；仅返回标签、人脸框与亮度网格；处理超时 4s |
| 人脸坐标 | `ai/FaceOverlayMapper.kt` | 复用 P3 `PreviewTransformCalculator` 链（前摄镜像、display 旋转、等比 Center Crop）将自然源图人脸框映射到预览归一化坐标；提供源→原始 buffer 映射辅助 |
| 亮度提取/方向 | `ai/LumaFrame.kt` | 从 Y plane 按 rowStride/pixelStride 子采样，按 sensor orientation 旋转到自然源方向；`LumaViewTransformer` 再用 P3 变换生成屏幕方向（前摄镜像/旋转/裁剪）的小亮度网格 |
| 光线分析 | `ai/LightAnalyzer.kt` | 均值/中位/p10-p90 对比度/标准差/暗部与高光比例/上下左右/中心边缘/人脸-背景均值；提示 偏暗/可能过曝/暗部细节不足/可能逆光/光线不均/光线较好；阈值集中在 `LightConfig`；逆光需背景≥165 且背景-人脸≥25（边界可测） |
| 人像构图 | `ai/CompositionAdvisor.kt` | 多人拥挤（≥3 且平均距离<0.24）、头顶留白<0.07、主体过居中死区（±0.08/±0.12）、偏离三分线（容差 0.11）并给出左/右调整建议 |
| 非人像构图 | `ai/CompositionAdvisor.kt` | `SaliencyAnalyzer` 亮度梯度加权质心/边界/置信度；低于阈值不出建议；偏左/偏右/上方留白规则；代码与文档均标注**显著性启发式，非语义物体检测** |
| 水平线 | `ai/HorizonAnalyzer.kt` | 屏幕方向亮度网格梯度角度直方图（±25°、1° bin、邻居加权平均）；置信度<0.16 或边缘证据不足 valid=false；`HorizonAdvisor` 要求场景∈{风景, 天空/海岸/山景, 建筑/城市}、置信度达标、|tilt|∈[1.5°, 20°] 才提示；不修改预览旋转/JPEG 方向 |
| 帧管线/状态 | `ai/AiFrameGate.kt`、`ai/AiSessionFallbackPolicy.kt`、`ai/AiUiReducer.kt`、`ai/AiAnalysisRunner.kt`、`ai/AiResourceGuard.kt` | 可单测的节流/代际/降级/UI 状态流转/帧聚合/资源关闭 |

### 2.4 UI

- 保持现有灵眸相机深色取景设计；顶部右侧新增两个独立开关：`AI 辅助：开启/关闭`、`构图线：开启/关闭`（`testTag`：`ai-toggle-button`、`grid-toggle-button`）。
- 顶部左侧标题下保留镜头标签；AI 开启时显示紧凑状态卡（`ai-status-panel`）：“当前场景：…”、以及当前最重要的一条建议（构图建议/光线提示/水平提示/拍摄建议）；AI 不可用显示“AI 分析暂不可用，传统相机继续可用”；AI 关闭时不显示卡片且停止推理。
- 叠加层：三分线 `composition-grid` 默认关闭；人脸框 `ai-face-overlay` 仅在 AI 启用且有人脸结果时绘制；水平参考线 `ai-horizon-overlay` 仅在 AI 启用且有有效倾斜提示时绘制；无检测不显示空白框。
- 叠加层位于预览容器内、底部控制区（快门/变焦/EV/切换）之上且不拦截点击；AI 信息集中在顶部，不遮挡快门/EV/变焦。
- 删除了 P3 的“AI 分析将在后续阶段接入”占位文案。

## 3. 修改文件清单（相对 415c4ea）

新增（主代码）：

- `app/src/main/java/com/lingmou/aicamera/ai/AiModels.kt`
- `.../ai/SceneLabelMapper.kt`
- `.../ai/SceneConfidenceEvaluator.kt`
- `.../ai/LightAnalyzer.kt`
- `.../ai/CompositionAdvisor.kt`
- `.../ai/HorizonAnalyzer.kt`
- `.../ai/LumaFrame.kt`
- `.../ai/FaceOverlayMapper.kt`
- `.../ai/AiFrameGate.kt`
- `.../ai/AiSessionFallbackPolicy.kt`
- `.../ai/AiUiReducer.kt`
- `.../ai/AiAnalysisRunner.kt`
- `.../ai/AiResourceGuard.kt`
- `.../ai/MlKitAiAssistant.kt`

新增（测试/文档）：

- `app/src/test/java/com/lingmou/aicamera/ai/SceneLabelMapperTest.kt`（3）
- `.../ai/SceneConfidenceEvaluatorTest.kt`（4）
- `.../ai/LightAnalyzerTest.kt`（5）
- `.../ai/CompositionAdvisorTest.kt`（4）
- `.../ai/HorizonAnalyzerTest.kt`（3）
- `.../ai/FaceOverlayMapperTest.kt`（5）
- `.../ai/LumaExtractorTest.kt`（3）
- `.../ai/AiPipelineTest.kt`（6）
- `app/src/test/java/com/lingmou/aicamera/camera/AiAnalysisSizeSelectorTest.kt`（2）
- `docs/tasks/P4-AI-ASSIST-001.md`

修改：

- `gradle/libs.versions.toml`、`app/build.gradle.kts`：新增 bundled ML Kit 依赖（版本集中管理）
- `app/src/main/AndroidManifest.xml`：移除传递 `INTERNET` / `ACCESS_NETWORK_STATE`
- `app/src/main/java/com/lingmou/aicamera/camera/CameraModels.kt`：`CameraCapabilities.analysisSizes`
- `.../camera/CameraHardwareReader.kt`：读取 YUV_420_888 尺寸
- `.../camera/CameraSizeSelector.kt`：`AiAnalysisSizeSelector`
- `.../camera/CameraEngine.kt`：`onAiStateChanged`、`setAiAssistEnabled`
- `.../camera/Camera2Engine.kt`：AI YUV 输出、Session 降级、帧节流/代际/资源关闭、AI 开关重配
- `.../ui/camera/CameraViewModel.kt`：AI 状态与开关、构图线状态
- `.../ui/camera/CameraScreen.kt`：AI 面板/开关/构图线/人脸框/水平线叠加
- `app/src/androidTest/java/com/lingmou/aicamera/CameraUiTest.kt`：更新占位文案断言并新增 3 条 AI UI 测试
- `README.md`：更新 P4 阶段说明、功能边界与验收状态

未修改：`main`、P2 分支/PR #2、PR #3、`applicationId`、compileSdk/minSdk/targetSdk、AGP/Kotlin/Gradle/Compose 版本、`:camera-probe`、JPEG 方向逻辑、CI 工作流。

## 4. JVM 单元测试结果

测试总数：**118**；通过：**118**；失败：**0**；跳过：**0**。

| 测试类 | 数量 | 结果 |
|---|---:|---|
| SceneLabelMapperTest | 3 | 通过 |
| SceneConfidenceEvaluatorTest | 4 | 通过 |
| LightAnalyzerTest | 5 | 通过 |
| CompositionAdvisorTest | 4 | 通过 |
| HorizonAnalyzerTest | 3 | 通过 |
| FaceOverlayMapperTest | 5 | 通过 |
| LumaExtractorTest | 3 | 通过 |
| AiPipelineTest | 6 | 通过 |
| AiAnalysisSizeSelectorTest | 2 | 通过 |
| PreviewTransformTest（原有） | 21 | 通过 |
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
| **合计** | **118** | **118 通过 / 0 失败** |

覆盖要求对应：

- 原始标签映射：`SceneLabelMapperTest`（全类别、大小写/标点/词组、未知、聚合权重、不输出原始标签）
- 场景置信度与防抖：`SceneConfidenceEvaluatorTest`（首帧不切换、连续帧确认、单帧不切换、不确定清空、人脸人像优先、reset）
- 亮度直方图与亮暗判定：`LightAnalyzerTest`（均值/中位/对比度/标准差/暗部高光比例、低光/过曝/暗部/均匀/较好、阈值可配）
- 逆光判定边界：`LightAnalyzerTest`（delta=25 边界命中、24 不命中、背景 164 不命中、无脸不推断、自定义阈值）
- 人脸位置到预览坐标/前后摄/旋转/镜像/裁剪：`FaceOverlayMapperTest`（独立参考实现遍历前后摄×0/90/180/270、前摄镜像对称、4:3/非竖屏居中裁剪、越界 clamp、非法输入、源→buffer 映射）
- 水平线角度：`HorizonAnalyzerTest`（0°/±3.5°/-4° 反走样斜线、纯色/对角纹理/弱边缘无效、置信度/1.5° 阈值/场景门控）
- 构图建议：`CompositionAdvisorTest`（过居中、三分线、偏左/偏右、头顶留白、多人拥挤、显著性左右/低置信度隐藏）
- AI 开关与状态流转：`AiPipelineTest`（UiReducer 开关/不可用/结果/关闭后忽略结果）
- 帧节流/单帧在途/旧帧丢弃：`AiPipelineTest`（500ms 节流、busy 拒绝、对齐边界）
- generation token 与过期回调：`AiPipelineTest`（新 generation 使旧 token 失效、旧完成不阻塞新代际、新代际重置节流）
- Image 资源关闭和异常路径：`AiPipelineTest`（`AiResourceGuard` 成功/异常/close 抛异常均关闭且不掩盖主异常；引擎内所有 Image 路径经 finally/AiResourceGuard 关闭）
- AI Session 失败后回退传统相机：`AiPipelineTest`（Session 失败→去 AI 输出、reader 失败、模型不可用、不支持、不循环、用户重新开启重置）
- 分析尺寸选择：`AiAnalysisSizeSelectorTest`（16:9→640×360、4:3→640×480、仅大尺寸回退、空/非法、竖屏预览比例）

### Android 仪器测试

- 源码 17 条：`CameraUiTest` 13（含新增 3 条 AI UI 测试）、`MainActivityTest` 1、`PreviewTransformInstrumentedTest` 3。
- 状态：**已编译、未执行**。本环境未运行 `connectedDebugAndroidTest`，不得视为通过。

## 5. Gradle 与 Lint 结果

```bash
ANDROID_HOME=/opt/android-sdk ./gradlew :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleDebugAndroidTest --continue --stacktrace --no-daemon
```

- 本地结果：`BUILD SUCCESSFUL`，80 actionable tasks；JVM 118/118；Lint **0 errors, 3 warnings**（既有依赖版本提示，如 `ui-test-manifest 1.7.5→1.7.6` 等）；Debug APK 与 AndroidTest APK 构建成功。
- `git diff --check`：通过。
- CI 结果：Lint **0 errors, 28 warnings**（与历史 CI 基线一致）；JVM 118/118；AndroidTest 编译成功。

## 6. CI 与 Secret Scan

| 工作流 | 分支/提交 | 事件 | 运行编号 | 结果 |
|---|---|---|---|---|
| Android CI | `feat/p4-ai-assist-001` / `5a4d1f8` | push | `52940608332` | **success** |
| Secret Scan | `feat/p4-ai-assist-001` / `5a4d1f8` | push | `52940608504` | **success** |

说明：现有工作流 `pull_request` 仅监听 `main`；PR #4 的 base 为 `feat/p3-camera2-engine`（堆叠 PR），因此 P4 的构建与 Secret Scan 通过 `push` 到 `feat/**` 触发并已成功；未修改 CI 工作流。

## 7. APK、体积变化与下载

| Artifact | ID | 压缩包大小 | 到期（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-debug-apks` | `18318873808` | 49,853,277 字节 | 2027-01-14 09:36:57 | `app-debug.apk`、`app-debug-androidTest.apk` |
| `test-lint-reports` | `18318019933` | 76,805 字节 | 2027-01-14 09:37:01 | JVM 测试报告、Lint 报告 |

- 下载：`gh run download 52940608332 -n lingmou-debug-apks`；运行页：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52940608332
- `app-debug.apk`：**112,583,561 字节**（约 107.4 MiB），SHA-256 **`0e395af8c6dc9229ec11f0ac4ff52ecc0e8146bf2108c6547dbb1abbfd32c31f`**
- `app-debug-androidTest.apk`：**2,176,168 字节**，SHA-256 **`b83ba015eacc47009ed4d4af633e473854d303d9ddd3a644e438a7662b51050b`**
- `lingmou-debug-apks` zip SHA-256：`16a6e9b720ea1946b06ab2408a92c2a75bbe9a3fc261b1bb54ba25d217e85013`
- `test-lint-reports` zip SHA-256：`4651ac5939246799a22345f809111444f176b194bb3e243092f6bdfc97b91f7e`
- 体积变化：P3/FIX-005 Debug APK 为 24,603,004 字节；P4 Debug APK 为 112,583,561 字节，**+87,980,557 字节（约 +357.6%）**。原因：bundled ML Kit 图像标签模型 assets、face detector 模型 assets，以及 `arm64-v8a/armeabi-v7a/x86/x86_64` 四套 `libface_detector_v2_jni.so` 与 `libmlkitcommonpipeline.so`（各 ABI 约 19–23MB 原生库）；debug 全 ABI APK 未做 ABI 拆分/裁剪。未为减小包体擅自修改 ABI 配置。
- `aapt2` 校验：包名 `com.lingmou.aicamera`、应用名“灵眸相机”、versionName `0.1.0`、权限仅 `CAMERA` + 系统自动生成的 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`；**无 INTERNET / ACCESS_NETWORK_STATE / 存储权限**；native-code 包含四 ABI。

## 8. 真机功能测试记录

**本环境未连接 vivo X300 Pro（V2502A / PD2502），未执行任何真机测试，以下全部为 `NOT_TESTED`，不得宣称通过。**

| 编号 | 验收项 | 状态 |
|---|---|---|
| D01 | 人像识别 | NOT_TESTED |
| D02 | 风景识别 | NOT_TESTED |
| D03 | 食物识别 | NOT_TESTED |
| D04 | 宠物识别 | NOT_TESTED |
| D05 | 室内与建筑识别 | NOT_TESTED |
| D06 | 夜景与低光分析 | NOT_TESTED |
| D07 | 逆光提示 | NOT_TESTED |
| D08 | 人脸构图提示 | NOT_TESTED |
| D09 | 三分线显示与隐藏 | NOT_TESTED |
| D10 | 水平线与倾斜提示 | NOT_TESTED |
| D11 | 前后摄切换 | NOT_TESTED |
| D12 | 横屏与竖屏 | NOT_TESTED |
| D13 | AI 关闭后拍照 | NOT_TESTED |
| D14 | AI 输出配置失败时传统拍照降级 | NOT_TESTED |
| D15 | 连续运行与频繁切换稳定性 | NOT_TESTED |
| D16 | 飞行模式首次启动 AI / 无模型下载 / 无上传 | NOT_TESTED |
| D17 | 预览流畅度、拍照延迟、内存增长、设备发热 | NOT_TESTED |

## 9. 离线运行结果

- **设备端飞行模式离线运行测试：`NOT_TESTED`**（无连接设备）。
- 构建事实证据：
  - APK 内包含 `assets/mlkit_label_default_model/mobile_ica_8bit_with_metadata_tflite` 与 `assets/models_bundled/*`（face detection bundled 模型资产）及对应 JNI 原生库；
  - 最终合并 Manifest / `aapt2` 显示无 `INTERNET`、无 `ACCESS_NETWORK_STATE`；
  - 代码路径未实现任何网络请求、上传或 Firebase 远程模型调用；ML Kit 依赖为 bundled 版本。
- 仍需在真机开启飞行模式后首次启动 AI 辅助验证运行结果；在完成前不得宣称离线实测通过。

## 10. 资源占用与稳定性观察

- **真机资源占用/稳定性观察：`NOT_TESTED`**（无连接设备，无帧时间、内存、温度、电量数据；不伪造数据）。
- 架构层面已做的约束：分析尺寸 ≤640 长边、亮度网格 ≤320/220 长边、最多 1 个推理在途、≤2 FPS、`acquireLatestImage` 丢旧帧、不保留高分辨率帧/Bitmap、AI 关闭即停推理并重配无 AI Session、AI 线程独立于 CameraThread/主线程。
- 风险提示：高端机上 2 FPS 的 ML Kit 两模型串行推理仍可能带来 CPU/功耗/发热上升，需真机校准频率与阈值；Debug APK 含四 ABI 与 bundled 模型，包体显著增大。

## 11. 未完成项、限制与风险

1. **未执行真机测试与离线飞行模式测试**：D01–D17 全部 NOT_TESTED；`connectedDebugAndroidTest` 未执行（17 条仪器测试仅编译）。
2. **阈值未在 vivo X300 Pro 校准**：场景置信度/防抖帧数、光线阈值（尤其逆光 165/25）、水平线置信度 0.16 与 1.5° 提示阈值均来自默认配置，需真机场景校准。
3. **水平线检测边界**：仅检测屏幕方向 ±25° 内近水平线，依赖场景类别（风景/天空海岸山景/建筑城市）；纹理复杂或低对比场景可能无结果（按设计隐藏而非强行提示）。
4. **非人像构图局限**：仅为亮度梯度显著性启发式，不是语义物体检测/主体分割；背景杂乱或低对比时置信度低，不出建议；已标注局限，不宣称通用物体识别。
5. **人像构图局限**：依赖 ML Kit 人脸框（非肖像/侧脸/遮挡可能漏检）；多人场景按平均距离规则近似判断拥挤；不做人脸身份/情绪。
6. **模型运行时行为未真机验证**：bundled ML Kit 在 Android 16 / vivo X300 Pro 上的初始化耗时、首次推理延迟、内存占用、线程与生命周期表现未知；模型失败降级路径已单测策略但未在设备触发验证。
7. **移除传递网络权限的影响**：通过 Manifest `tools:node="remove"` 移除 ML Kit 传递依赖的 `INTERNET`/`ACCESS_NETWORK_STATE`；本地 bundled 推理不依赖网络，但若 ML Kit 内部可选遥测尝试访问网络状态，可能被系统拒绝；已按离线要求移除，需真机确认模型初始化/推理不受影响。
8. **Session 重配开销**：切换 AI 开关或模型失败时会重建 CaptureSession；拍照中切换会延迟到拍照完成。连续频繁切换的流畅度/延迟未真机测量。
9. **APK 体积**：Debug APK 约 107.4 MiB（较 P3 +~84 MiB），四 ABI 未裁剪；Release 未验证，也未做 ABI split/裁剪或模型压缩。
10. **API 30–32 与物理路由**：仍沿用 P3 边界，未新增真机验证；P4 功能在 API 30–32 上仅做兼容性编译，无设备证据。
11. **UI 视觉与可读性**：AI 卡片/开关在窄屏/横屏/超大字体下的排版、遮挡与对比度未真机视觉验收。
12. **未合并**：PR #4 保持 OPEN、未合并；P4 最终验收需主管 AI 独立检查代码/测试/CI/APK 与真机结果。

## 12. 交付结论

- P4 第一阶段四项能力已实现并接入 Camera2 真实分析链（bundled 模型真实参与推理、真实 YUV 帧进入管线、场景/光线/构图/水平线均有真实计算、非占位 UI）。
- 本地与 CI 的 JVM 单测 118/118、Lint 0 error、Debug/AndroidTest APK 构建、Android CI 与 Secret Scan 均通过；APK 内 bundled 模型资产与无网络权限已核实。
- **真机功能测试、飞行模式离线运行、性能/内存/发热：全部 `NOT_TESTED`**；PR #4 保持 OPEN，等待用户真机复测与主管 AI 独立审计。
