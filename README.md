# 灵眸相机｜LINGMOU AI CAMERA

独立 Android AI 摄影应用，使用 Kotlin、Jetpack Compose、Camera2 与 bundled ML Kit 本地模型构建。

## 项目边界

- 独立仓库、独立 `applicationId`：`com.lingmou.aicamera`
- 不调用或跳转 vivo 系统相机代替自身取景和拍摄流程
- AI 推理与相机控制分离，AI 异常时保留传统相机降级能力
- 默认本地分析优先，不默认上传用户照片
- vivo X300 Pro 的硬件能力以真实设备检测为准，未验证能力不作完成声明

## 当前阶段：P4｜本地 AI 场景识别与摄影辅助（堆叠于 P3）

- P3 分支 `feat/p3-camera2-engine`（当前 head `415c4ea`）尚未合并，保持 PR #3 OPEN。
- P4 开发分支 `feat/p4-ai-assist-001` 基于 P3 最新 head 创建，PR #4 目标分支暂为 `feat/p3-camera2-engine`（堆叠 PR）。
- P4 只做本地识别、分析与提示，**不自动修改 ISO/快门/EV/变焦/AF/AE，不自动拍照**。

### P4 已实现（本地 AI 辅助，bundled 模型）

- Camera2 新增独立 `YUV_420_888` 分析输出：通过 `SCALER_STREAM_CONFIGURATION_MAP` 获取设备支持的 YUV 尺寸，按预览比例优先选择约 `640×360` / `640×480`（`AiAnalysisSizeSelector`），`ImageReader` 队列 `maxImages=2`；仅作为预览重复请求的附加 target，不改变 JPEG 拍照请求路径。
- **P0 失败降级**：优先配置 `预览 + JPEG + AI YUV`；AI reader 创建失败、Session 配置失败/超时或模型初始化失败时，释放 AI 资源并自动重试 `预览 + JPEG` Session，传统相机继续可用，UI 仅显示“AI 分析暂不可用，传统相机继续可用”，不将普通相机判为启动失败。
- 独立 AI 工作线程 `lingmou-ai`；`acquireLatestImage()` 最新帧、最多一个推理在途、起始间隔 ≥500ms（≤2 FPS）、繁忙/超频帧立即关闭丢弃；generation token 丢弃切换/重建后的过期结果；成功/失败/异常/过期路径均关闭 `Image`；不保存分析帧、不保留高分辨率 Bitmap。
- 本地模型依赖（版本集中在 `gradle/libs.versions.toml`）：`com.google.mlkit:image-labeling:17.0.9`、`com.google.mlkit:face-detection:16.1.7`，均为 bundled 模式；APK 内含 `assets/mlkit_label_default_model` 与 `assets/models_bundled`，不依赖首次联网下载/Firebase。
- 无网络权限：从传递依赖 Manifest 移除 `INTERNET` 与 `ACCESS_NETWORK_STATE`，最终 APK 权限仅 `CAMERA`；不上传画面，不做人脸身份识别/情绪推断。
- 场景识别层：`SceneLabelMapper` 将原始标签映射为 人像/风景/食物/宠物/建筑·城市/植物/室内/天空·海岸·山景/夜景·低光/其他，`SceneConfidenceEvaluator` 做置信度/领先幅度与连续帧防抖，UI 只显示中文场景名或“正在识别/未识别”。
- 人脸与构图：仅获取人脸框，复用 P3 `PreviewTransformCalculator` 将源图人脸框映射到预览坐标（覆盖前后摄、镜像、旋转、居中裁剪）；人像构图提示覆盖主体过居中/偏离推荐区域/头顶留白不足/多人拥挤。非人像仅使用**亮度梯度显著性启发式**（明确标注非语义物体检测），低置信度不出提示。
- 光线分析：从低分辨率亮度网格计算均值/中位/对比度/标准差/暗部与高光比例/四象限亮度/人脸与背景差，输出“可能偏暗/可能过曝/暗部细节不足/可能逆光/光线不均/光线较好”等可配置阈值提示（逆光需人脸结果有效）。
- 水平线辅助：屏幕方向亮度网格梯度角度直方图估算近水平线角度；置信度不足或场景不适用时隐藏；倾斜阈值默认 1.5°，仅提示不改预览/JPEG 方向。
- UI：提供“AI 辅助”和“构图线”独立开关；顶部紧凑卡片显示场景与最重要一条建议；人脸框仅有效检测时绘制，水平参考线仅有效倾斜提示时绘制；三分线默认关闭可开启；AI 关闭后停止推理；叠加层不遮挡快门/变焦/EV。

### P3 基线能力（Camera2 引擎，已实现并经用户真机反馈确认）

开发分支 `feat/p3-camera2-engine` 从 `main`（`dacaeb1`）创建，实现正式应用的 Camera2 核心引擎：

### 已实现

- Camera2 引擎与 Compose UI 分离；独立 `HandlerThread` 串行处理全部相机操作
- 统一相机状态机：`NO_PERMISSION / IDLE / OPENING / CONFIGURING_SESSION / PREVIEWING /
  CAPTURING / SWITCHING / RECOVERING / ERROR / CLOSED`
- 动态枚举相机，按 `LENS_FACING` 选择前后摄（后摄优先逻辑多摄），不硬编码 Camera ID
- TextureView 实时预览 + ImageReader JPEG 拍照；MediaStore pending 写入 `DCIM/Lingmou`
- JPEG 方向计算、拍照中防重复、失败恢复预览
- 连续 AF、单次 AF Trigger、AF 帧边界判定、CaptureFailure 权威优先、超时恢复
- 预览变换链：`buffer → platformTextureTransform（SurfaceTexture.getTransformMatrix 实测）→
  displayTransform（应用视图矩阵）→ view`；应用不假设 TextureView 已完成传感器旋转，而是读取
  真实平台纹理变换并按需补齐。期望总变换遵循 AOSP 平台规则（CameraUtils + GLConsumer）：前后摄均
  按 `SENSOR_ORIENTATION` 顺时针旋转，前摄平台 `FLIP_H` 在旋转前作用于 buffer，等价于顺时针旋转后
  在自然方向水平镜像一次；API 33+ 显式 `MIRROR_MODE_AUTO`，API 30–32 使用
  应用镜像策略并以实测矩阵为准（无隐藏 API；Android 16 / vivo X300 Pro 由用户真机反馈正常，
  API 30–32 路径未真机验证）。显示与触摸对焦共用同一变换及其
  逆变换；触摸映射读取 `CaptureResult.SCALER_CROP_REGION`，支持非 full-array 裁剪
- 触摸对焦：Compose/预览坐标 → sensor active array（含当前裁剪区域），提交 AF/AE 区域（不支持时降级普通 AF）
- 变焦：优先 `CONTROL_ZOOM_RATIO`，回退 `SCALER_CROP_REGION` 并校验边界
- 曝光补偿：运行时读取范围与步进
- 物理摄像头路由诊断：逻辑相机 + `OutputConfiguration.setPhysicalCameraId`，
  逐项记录 Session / 预览帧 / JPEG / 物理 CaptureResult，输出 JSON 报告；
  诊断权限与面板已移出普通拍摄界面，**长按拍摄界面左上角“灵眸相机”标题**进入独立诊断页
- 生命周期：权限拒绝与设置恢复、前后台、旋转/锁屏、切换、占用/断连/错误重试

### 主要代码

```
app/src/main/java/com/lingmou/aicamera/
  ai/        SceneLabelMapper, SceneConfidenceEvaluator, LightAnalyzer,
             CompositionAdvisor, HorizonAnalyzer, FaceOverlayMapper,
             AiFrameGate, AiSessionFallbackPolicy, AiUiReducer,
             MlKitAiAssistant, AiAnalysisRunner, LumaFrame
  camera/    Camera2Engine, CameraEngine, CameraState, CameraCatalog,
             CameraHardwareReader, CameraSizeSelector, CameraAfTracker,
             PreviewTransform, PlatformTextureTransform, PhysicalRouteTester,
             ResourceRaceGuard, CameraThread, ...
  media/     PhotoSaver
  ui/camera/ CameraScreen, CameraViewModel, CameraPreview, CameraControls,
             CameraDiagnostics
```

### 验收状态与边界

- **P3 vivo X300 Pro 真机验收**：用户已完成真机测试并确认此前列出的 P3 真机验收项目正常
  （验收证据类型：`USER_REPORTED_DEVICE_PASS`，由用户反馈确认；仓库未附设备日志、截图或自动化报告）。
- **P4 真机与离线运行验收**：本环境未连接 vivo X300 Pro，P4 全部真机项目（人像/风景/食物/宠物/室内/建筑/夜景/逆光/构图/水平线/前后摄切换/横竖屏/AI 关闭拍照/配置失败降级/连续稳定性、飞行模式离线运行、性能与发热）标记为 `NOT_TESTED`，详见 `docs/reports/P4-AI-ASSIST-001-delivery-report.md`；不得宣称真机或离线实测通过。
- P4 的离线能力由构建事实支持（模型 assets 随 APK 打包、最终 Manifest 无 `INTERNET`/`ACCESS_NETWORK_STATE` 权限），但首次启动离线不下载仍需真机验证。
- `connectedDebugAndroidTest` 仍为**已编译、未执行**（无连接设备/模拟器）；仪器测试通过与否不能由 CI 推断。
- API 30–32 平台默认镜像路径仍为 `not_tested`；物理 ID 2/3/4 路由诊断未单独提供真机复验证据，保持 `not_tested`。
- 物理路由测试只有在真实输出与对应 `CaptureResult` 证据同时存在时才判定 `success`；
  `unsupported` 表示该设备/ HAL 不支持该物理输出路线。
- P4 不包含自动参数控制（ISO/快门/EV/变焦/AF/AE/自动拍照），不包含语义物体检测模型（非人像构图明确为显著性/边缘启发式），不包含私有 HDR/夜景算法、RAW/DNG UI。

> P2 的 `:camera-probe` 为独立诊断应用，位于未合并的 PR #2 分支，不在 `main` 当前基线中。

## 本地开发

使用 JDK 17 和 Android SDK 35。通过 `ANDROID_HOME` 或本机 `local.properties` 中的 `sdk.dir` 指定 SDK 路径。仓库自带 Gradle 8.9 Wrapper，首次下载会校验发行包的 SHA-256。

```bash
./gradlew --version
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
./gradlew assembleDebugAndroidTest
```

如果工作目录禁止直接执行脚本，可改用 `sh ./gradlew`。在 Linux ARM64 上需要兼容 SDK 35 的原生 AAPT2，可通过命令行的 `-Pandroid.aapt2FromMavenOverride=/path/to/aapt2` 指定。请勿提交本机路径。

## CI 与测试

Android CI（`.github/workflows/android.yml`）在 push 到 `main` / `feat/**` 以及指向 `main` 的 Pull Request 上运行，执行：

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest --continue --stacktrace --no-daemon
```

设备端仪器测试（`connectedDebugAndroidTest`）需要连接并授权 Android 设备或启动模拟器后手动执行：

```bash
./gradlew connectedDebugAndroidTest
```

**CI 成功仅代表 JVM 单元测试、lint 与 APK 编译通过，不代表仪器测试或真机验收通过。**
P3 的真机测试清单（R01～R17）与验收记录见交付报告 `docs/reports/P3-CAMERA2-ENGINE-001-delivery-report.md`（用户反馈验收证据：`USER_REPORTED_DEVICE_PASS`）。

## Artifact 下载

每次 Android CI 运行在步骤末尾上传两份 Artifact，保留 **14 天**；上传步骤使用 `if: always()`，Gradle 失败时也会尽力保留已生成的产物：

| Artifact 名称 | 内容 |
| --- | --- |
| `lingmou-debug-apks` | `app/build/outputs/apk/debug/app-debug.apk`、`app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`（缺失时上传步骤报错） |
| `test-lint-reports` | 单元测试报告（`app/build/reports/tests/testDebugUnitTest`、`app/build/test-results/testDebugUnitTest`）与 Lint 报告（`app/build/reports/lint-results-debug.html` / `.txt`） |

下载方式（任选其一）：

- 打开对应 Actions 运行页面，在页面底部 **Artifacts** 区域下载；
- 命令行：`gh run download <run-id> -n lingmou-debug-apks`（或 `-n test-lint-reports`）；
- REST API：`GET /repos/giangnam728828-rgb/lingmou-ai-camera/actions/runs/<run-id>/artifacts` 获取下载地址（需认证）。

`Secret Scan` 工作流（`.github/workflows/secret-scan.yml`）同样在 push 与 PR 上运行，产物 `gitleaks-results.sarif` 由 gitleaks action 上传。

## PR 与分支保护

- `main` 分支受保护：**必须通过 Pull Request 合并**；合并前必须通过必需检查 `build`（Android CI）与 `gitleaks`（Secret Scan）；**禁止 force push 与删除分支**；`enforce_admins` 为开启状态，管理员同样受保护规则约束。
- 开发在独立分支（`feat/...`）进行，不直接向 `main` 提交。
- 项目采用单人维护模式，不要求独立审批人；PR 由用户批准后合并，编码 AI 不得自行合并。
- PR 描述需包含：变更范围、测试命令与结果、未验证项、风险与影响。

## 已知未验证项与警告

- `connectedDebugAndroidTest` 未在真机/模拟器执行（无可用设备）；P4 仪器测试源码仅完成编译。
- vivo X300 Pro 上的 P3 相机功能已由用户真机反馈正常（证据类型 `USER_REPORTED_DEVICE_PASS`，无仓库内日志/截图）；物理 ID 2/3/4 路由诊断与 API 30–32 路径仍缺少独立真机证据（`not_tested`）。
- P4 本地 AI 功能全部真机场景、飞行模式离线运行、性能/内存/发热均未在设备上验证（`NOT_TESTED`）；模型为 bundled 且 APK 无网络权限，但设备端运行结果仍需真机确认。
- Lint 基线保留依赖版本提示（`ui-test-manifest 1.7.5 → 1.7.6`），不擅自升级；其余警告以 CI 报告为准。
- 仓库暂无 `LICENSE`（用户决定暂不添加）。

具体验收边界见 [P1 任务书](docs/tasks/P1-001-android-foundation.md)、
[P3 任务书](docs/tasks/P3-CAMERA2-ENGINE-001.md)、
[P3 交付报告](docs/reports/P3-CAMERA2-ENGINE-001-delivery-report.md)、
[P4 任务书](docs/tasks/P4-AI-ASSIST-001.md) 与
[P4 交付报告](docs/reports/P4-AI-ASSIST-001-delivery-report.md)。未经阶段验收，不进入下一阶段。
