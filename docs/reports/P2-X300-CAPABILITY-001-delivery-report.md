# P2-X300-CAPABILITY-001｜vivo X300 Pro 相机能力侦察工具交付报告

| 项目 | 内容 |
|---|---|
| 任务编号 | P2-X300-CAPABILITY-001 |
| 报告日期 | 2026-12-31（UTC+8） |
| 仓库 | https://github.com/giangnam728828-rgb/lingmou-ai-camera |
| 开发分支 | `feat/p2-x300-capability-probe` |
| 基线分支 / SHA | `main` / `dacaeb1b11b67cd845f216f793a02aa9b20a23be` |
| 启动前置条件 | `main` 的 Android CI run `52902334702` 已核实为 success |
| 功能提交 SHA（初版代码提交） | `8338e4324daf23cff65bbb2638e68798d8b8bbf5` |
| P2-AUDIT-FIX-001 修正提交 SHA（当前有效） | `4141d032f7dfc0b3c25653c8fa1eddc74e906dce` |
| 正式 PR | https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/2（`feat/p2-x300-capability-probe` → `main`） |
| 审计状态 | 已按 P2-AUDIT-FIX-001 修正 F-01～F-05，**待主管 AI 再次独立审计**；未合并 main，不宣称 P2 真机能力验收通过 |

> **版本说明（重要）**：本报告第 4、5 节中的 CI / Artifact / APK 数据为**初版诊断 APK（P2-AUDIT-FIX-001 修正前，功能提交 `8338e43`）**，仅作历史记录，**不得用于真机验收**。修正后的诊断 APK（当前有效版本）见第 8 节（提交 `4141d03`，APK SHA-256 `40f15aef…`）。真机验证必须使用修正后的 APK。

> 本报告记录的 CI 与 Artifact 数据对应各自列出的代码提交；后续仅文档/交付报告的提交不改变代码与 APK 产物，其检查结果以 PR #2 的 Checks 为准。

---

## 1. 交付要求完成情况

| # | 要求 | 状态 | 证据 |
|---|---|---|---|
| 1 | 新增独立诊断模块 `:camera-probe`，独立安装运行 | 完成 | `settings.gradle.kts` 注册；`camera-probe/build.gradle.kts`；APK 包名 `com.lingmou.aicamera.probe`、应用名“灵眸相机能力诊断” |
| 2 | 枚举 Camera ID、逻辑/物理摄像头映射、能力字段读取 | 完成（代码 + JVM 单测；真机数据待用户执行） | `Camera2Inspector.kt`、`CapabilityMapper.kt`、`ProbeModels.kt` |
| 3 | 逐个摄像头预览与 JPEG 拍摄验证 | 已实现（真机未执行） | `CameraRuntimeTester.runPreviewAndJpegTest`、`runAllPreviewJpeg`、UI“依次测试全部可打开摄像头” |
| 4 | AF / 手动曝光与 ISO 验证 | 已实现（真机未执行） | `runAfTest`、`runManualExposureTest`，读取 CaptureResult 实际值 |
| 5 | RAW / HDR 处理 | RAW 单次 DNG 测试已实现；HDR 仅记录公共 API 信息 | `runRawTest`、`HdrPayload`、`limitations` |
| 6 | Compose 诊断界面与导出 JSON / Markdown | 完成 | `MainActivity.kt`、`ProbeController.kt`、`ProbeMarkdown.kt`、SAF `CreateDocument` |
| 7 | JVM 单元测试与 CI | 完成 | 25 个 JVM 单测通过；CI 运行 `52904086629` success |
| 8 | 独立 APK Artifact `lingmou-camera-probe-debug-apk` | 完成 | Artifact ID `18303229949`（8,500,450 字节，14 天保留） |
| 9 | 不修改 `:app` 正式工程、不升级依赖、不添加网络权限 | 完成 | `git diff --name-only -- app/` 为空；`camera-probe` Manifest 仅 `CAMERA`；APK 权限实测无 `INTERNET` |

---

## 2. 变更文件清单

相对基线 `dacaeb1` 的功能提交 `8338e43`：

| 文件 | 变更 |
|---|---|
| `settings.gradle.kts` | 增加 `include(":camera-probe")` |
| `.github/workflows/android.yml` | Gradle 步骤执行 `:app` 与 `:camera-probe` 的单元测试、Lint、APK 构建；新增 `lingmou-camera-probe-debug-apk` 与 `camera-probe-test-lint-reports` 上传步骤；原有 Artifact 步骤与 Secret Scan 未改 |
| `camera-probe/build.gradle.kts` | 新模块构建配置（namespace/applicationId `com.lingmou.aicamera.probe`，沿用现有版本目录，无新增依赖坐标/无升级） |
| `camera-probe/src/main/AndroidManifest.xml` | 仅声明 `CAMERA` 权限与相机特性；未声明 `INTERNET` |
| `camera-probe/src/main/java/com/lingmou/aicamera/probe/ProbeModels.kt` | 报告数据模型与 JSON 顶层结构、默认 limitations |
| `camera-probe/src/main/java/com/lingmou/aicamera/probe/CapabilityMapper.kt` | 纯 Kotlin 枚举映射、逻辑/物理判定、手动测试参数选择、尺寸选择、能力评估 |
| `camera-probe/src/main/java/com/lingmou/aicamera/probe/JsonWriter.kt` | 无依赖 JSON 序列化（处理转义、null、NaN/Infinity→null） |
| `camera-probe/src/main/java/com/lingmou/aicamera/probe/ProbeMarkdown.kt` | Markdown 报告渲染 |
| `camera-probe/src/main/java/com/lingmou/aicamera/probe/Camera2Inspector.kt` | 公开 Camera2 能力枚举与逻辑/物理摄像头映射读取 |
| `camera-probe/src/main/java/com/lingmou/aicamera/probe/CameraRuntimeTester.kt` | 预览/JPEG、AF、手动曝光/ISO、RAW (DNG) 运行时测试与资源释放 |
| `camera-probe/src/main/java/com/lingmou/aicamera/probe/ProbeController.kt` | 状态管理、单线程执行、SAF 导出、预览 Surface 生命周期 |
| `camera-probe/src/main/java/com/lingmou/aicamera/probe/MainActivity.kt`、`ProbeTheme.kt` | Compose 界面与主题 |
| `camera-probe/src/main/res/**` | 应用名、主题、图标、data_extraction_rules（禁用备份/迁移）、权限说明 |
| `camera-probe/src/test/java/com/lingmou/aicamera/probe/**` | 25 个 JVM 单元测试（枚举映射、未知枚举、空字段/null、能力前提、尺寸选择、JSON 序列化与解析校验、Markdown、隐私限制） |
| `README.md` | 更新当前阶段为 P2、模块说明、构建命令、CI 命令、Artifact 列表与真机未验证声明 |
| `docs/tasks/P2-X300-CAPABILITY-001.md` | 任务书归档 |
| `docs/reports/P2-X300-CAPABILITY-001-delivery-report.md` | 本报告 |

未改动：`app/**`（0 文件变更）、根 `build.gradle.kts`、`gradle/libs.versions.toml`、Gradle Wrapper、`settings.gradle.kts` 的既有仓库配置、`secret-scan.yml`、P1 文档。未添加 LICENSE、未引入 CameraX/ML/AI SDK。

---

## 3. 实现说明

### 3.1 设备信息与隐私边界

- 仅记录 `Build.MANUFACTURER/BRAND/MODEL/DEVICE/PRODUCT`、`Build.VERSION.RELEASE/SDK_INT`、`Build.DISPLAY` 与报告时间/schemaVersion。
- 未读取或写入 IMEI、序列号、Android ID、账户、定位等标识。
- 诊断 Manifest 仅 `android.permission.CAMERA`；`aapt2 dump permissions` 实测输出仅 `CAMERA` 与 AndroidX 自动生成的 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`，**无 `INTERNET`**。
- 测试图片写入应用私有目录 `cacheDir/probe_outputs/`，不写入公共相册、不上传；报告只记录格式/尺寸/字节数/SHA-256/文件名，不嵌入照片内容。
- 导出使用 Storage Access Framework（`ActivityResultContracts.CreateDocument`），未申请旧式存储权限。

### 3.2 Camera ID 与逻辑/物理摄像头

- 通过 `CameraManager.cameraIdList` 枚举；每个 ID 读取 `LENS_FACING`、`INFO_SUPPORTED_HARDWARE_LEVEL`、`REQUEST_AVAILABLE_CAPABILITIES`、焦距、光圈、传感器物理尺寸、像素阵列/有效阵列、`CONTROL_ZOOM_RATIO_RANGE`、`physicalCameraIds`、闪光灯等。
- 逻辑摄像头：检查 `LOGICAL_MULTI_CAMERA` capability，读取 `physicalCameraIds`，对每个物理 ID 调用 `getCameraCharacteristics(physicalId)` 读取其 Characteristics；`openable` 仅当该物理 ID 实际出现在 `cameraIdList` 时为 `true`，否则明确 `false`，**不会**对不在 `cameraIdList` 的物理 ID 调用 `openCamera`。
- 不做 Camera ID 与镜头角色的硬编码推断；未出现“主摄/超广角/长焦”等推断字段，所有字段来自设备实际返回（缺失为 `null` / Markdown 显示 `not_reported`）。
- 未知枚举统一输出 `UNKNOWN(<value>)`（如 `UNKNOWN(99)`），未知错误码输出 `ERROR_UNKNOWN(<value>)`，不猜测语义。

### 3.3 能力字段

读取并序列化：曝光时间范围、ISO 范围、最大模拟增益、AF/AE/AWB 模式、OIS 模式、视频防抖模式、曝光补偿范围与步长、场景模式、可用 Request Keys / Result Keys（`getAvailableCaptureRequestKeys()` / `getAvailableCaptureResultKeys()`）、输出格式与尺寸（遍历 `StreamConfigurationMap.getOutputFormats()`，对每个格式记录全部尺寸与最大尺寸的 `getOutputMinFrameDuration`）、RAW 能力与 `RAW_SENSOR` 格式可用性、`CameraExtensionCharacteristics.getSupportedExtensions()`（API 31+，失败时记录 `extensionsQueryError`）。缺失字段保留 `null`，不填推测值。

### 3.4 运行时测试（真实设备执行逻辑）

- **预览 + JPEG**：每个摄像头逐个打开（同一时刻只打开一个），使用 `TextureView` 的 `SurfaceTexture` 作为真实预览 Surface + `ImageReader(JPEG)`；设置缓冲尺寸到设备公布的支持尺寸（≤2.5MP 的最大预览尺寸、≤12MP 的最大 JPEG 尺寸），建立 `SessionConfiguration`，`setRepeatingRequest` 等待至少一帧 `CaptureResult`，再 `session.capture` 拍摄一次 JPEG；读取 `CaptureResult`（`SENSOR_EXPOSURE_TIME`、`SENSOR_SENSITIVITY`、`CONTROL_AE_MODE/STATE`、`CONTROL_AF_STATE`、`CONTROL_MODE`、`LENS_STATE`）并记录输出格式/尺寸/字节数/SHA-256。`finally` 中关闭 `Image`、停止重复请求、关闭 Session、ImageReader、CameraDevice（等待 `onClosed` 至多 800ms）。
- **AF**：先检查发布的 AF 模式；仅存在非 OFF 模式时执行。选择 `AUTO`/`MACRO`/`CONTINUOUS_PICTURE`/`CONTINUOUS_VIDEO` 中可用模式，`TEMPLATE_PREVIEW` 建立预览后发送 `CONTROL_AF_TRIGGER=START`；记录请求值、观察到的 AF 状态序列、最终 `CaptureResult.CONTROL_AF_STATE`；`FOCUSED_LOCKED` 记 success，`NOT_FOCUSED_LOCKED` 记 failed 并保留实际状态，4.5s 超时记 timeout；无可用模式记 `unsupported`。
- **手动曝光 / ISO**：要求 `MANUAL_SENSOR`、AE 模式含 `OFF`、可用 Request Keys 含 `SENSOR_SENSITIVITY`/`SENSOR_EXPOSURE_TIME`/`CONTROL_AE_MODE`、ISO 与曝光范围有效，否则记 `unsupported`。满足条件后使用保守参数（ISO 目标 200、曝光目标 10ms，按设备范围 clamp），测试前在请求中设 `CONTROL_AE_MODE=OFF` 并记录该前提，关闭闪光灯（`FLASH_MODE=OFF`，仅在设备支持该 key 时设置），拍摄单张 JPEG；**以 CaptureResult 实际返回的 `SENSOR_SENSITIVITY`、`SENSOR_EXPOSURE_TIME` 与请求值是否一致判定成功**，不一致记 failed 并记录两者；测试后发送 `CONTROL_AE_MODE=ON` 的恢复请求并记录是否收到 AE ON 的 CaptureResult。
- **RAW / DNG**：先检查 `RAW` capability 与 `RAW_SENSOR` 输出格式；选择 ≤32MP 的 RAW 尺寸（保守限制避免 OOM），仅 `RAW_SENSOR` + `TEMPLATE_STILL_CAPTURE` 单次捕获，使用 `DngCreator.writeImage()` 写入应用私有目录 `.dng`；若格式支持但尺寸超过 32MP，记 `not_executed` 并明确原因；失败保留异常类型/消息，不将格式声明写成“DNG 拍摄成功”。
- **HDR**：仅记录公共 API 可确认的 Scene Modes 与 `CameraExtensionCharacteristics` 声明，并附注“不代表 vivo 系统相机私有 HDR/夜景/人像算法可被第三方 APP 调用”；未做 Extension 拍摄，`limitations` 中明确说明。
- 所有运行时测试由用户在界面主动点击触发；不存在后台自动拍摄。

### 3.5 界面与导出

Compose 单页（可滚动）包含：隐私与离线说明、权限与扫描、设备信息、实时预览（TextureView）、Camera ID 列表、所选 Camera 详细信息、测试与导出按钮、运行时测试结果、进度与错误日志、限制说明。`导出 JSON` / `导出 Markdown` 通过 SAF `CreateDocument` 由用户选择保存位置。JSON 顶层键顺序固定为：`schemaVersion`、`generatedAtUtc`、`device`、`cameraInventory`、`logicalPhysicalMapping`、`capabilityTests`、`runtimeTests`、`errors`、`limitations`。

---

## 4. 本地验证

环境：Linux x86_64 审计沙箱，OpenJDK 20（CI 为 Temurin 17，源码目标 Java 17），Android SDK 35（platform android-35、build-tools 35.0.0、platform-tools 37.0.3），Gradle 8.9 Wrapper。

执行任务要求的完整命令（本地）：

```bash
./gradlew \
  :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest \
  :camera-probe:testDebugUnitTest :camera-probe:lintDebug :camera-probe:assembleDebug \
  --continue --stacktrace --no-daemon
```

结果：**exit 0，BUILD SUCCESSFUL**（131 actionable tasks）。

| 项目 | 结果 |
|---|---|
| `:app` 单元测试 | 1 条通过，0 失败 |
| `:app` Lint | 0 errors, 3 warnings（本地依赖索引缓存；CI 为 28 warnings） |
| `:camera-probe` 单元测试 | **25 条通过**（CapabilityMapper 10、JsonWriter 5、ProbeMarkdown 4、ProbeReportSerialization 6），0 失败 / 0 跳过 / 0 错误 |
| `:camera-probe` Lint | 本地 `No issues found`（CI 为 0 errors, 1 warning，见第 5 节） |
| 本地 APK | `app-debug.apk` 24,193,230 字节；`camera-probe-debug.apk` 24,828,278 字节（SHA-256 `18ead0be133077b965becd05779abbf18f8c25d946d95d89fd128032ac1c4f18`） |
| `:app` 源码变更 | 0 文件（`git diff --name-only -- app/` 为空） |
| `connectedDebugAndroidTest` | **未执行**（无真机、无 `/dev/kvm` 模拟器） |

本地 APK 校验（`aapt2`）：包名 `com.lingmou.aicamera.probe`，versionCode 1 / versionName 0.1.0，minSdk 30，targetSdk 35，应用名“灵眸相机能力诊断”，权限仅 `CAMERA`（无 `INTERNET`）。

---

## 5. CI 验证与 Artifact（初版，修正前，功能提交 8338e43）

功能提交 `8338e4324daf23cff65bbb2638e68798d8b8bbf5` 的 push 运行：

| 工作流 | 运行编号 | 结果 | 时间（UTC） |
|---|---|---|---|
| Android CI | `52904086629` | **success**（步骤 6/7/8/9/10 均 success） | 2026-12-31 04:50:00 – 04:52:01 |
| Secret Scan | `52904086716` | **success** | 2026-12-31 04:50 前后 |

Android CI 运行页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52904086629

Artifact（run `52904086629`，均保留至 2027-01-14 04:51 UTC，14 天）：

| Artifact | ID | 压缩包大小 | 内容 |
|---|---|---|---|
| `lingmou-camera-probe-debug-apk` | `18303229949` | 8,500,450 字节 | `camera-probe-debug.apk`（24,488,114 字节） |
| `camera-probe-test-lint-reports` | `18303484551` | 35,233 字节 | 单元测试 XML/HTML、Lint HTML/TXT |
| `lingmou-debug-apks` | `18305260392` | 9,214,381 字节 | 正式 APP `app-debug.apk`（24,193,230 字节）、`app-debug-androidTest.apk`（2,134,084 字节） |
| `test-lint-reports` | `18303499802` | 30,199 字节 | 正式 APP 单元测试与 Lint 报告 |

**诊断 APK 最终实测**（从 Artifact `18303229949` 解压）：

| 文件 | 大小（字节） | SHA-256 |
|---|---|---|
| `camera-probe-debug.apk` | 24,488,114 | `8c2063a318d37f473b7ddcac22e58a9ddb29e467872c0c93a2b8d5a22c0a5f7e` |

Artifact 压缩包 SHA-256：`lingmou-camera-probe-debug-apk` zip = `26a4aa26c847297326a6a97097cb53581e12ae4e60f1311ba02abe67eff95b50`；`camera-probe-test-lint-reports` zip = `0bf266d2ced8108e91c76ab0b78c9a2286a522b3fa9ec864a112a61803c28e03`。

**下载入口**：

- 页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52904086629 （底部 Artifacts）；
- 命令行：`gh run download 52904086629 -n lingmou-camera-probe-debug-apk`；报告：`gh run download 52904086629 -n camera-probe-test-lint-reports`；
- API：`GET https://api.github.com/repos/giangnam728828-rgb/lingmou-ai-camera/actions/artifacts/18303229949/zip`（需认证）。

**CI 测试结果（从 Artifact 核对）**：

- 诊断模块单元测试：25 条通过（10+5+4+6），0 失败 / 0 跳过 / 0 错误；
- 诊断模块 Lint：`0 errors, 1 warnings`（`OldTargetApi`：`camera-probe/build.gradle.kts:14` targetSdk 35 非最新；按任务不得升级 targetSdk，记录为非阻塞）；
- 正式 APP 单元测试：1 条通过；Lint：`0 errors, 28 warnings`（依赖版本更新提示 + OldTargetApi，与 P1 基线一致）；
- APK 校验（CI 产物）：包名 `com.lingmou.aicamera.probe`、versionCode 1 / 0.1.0、minSdk 30 / targetSdk 35、应用名“灵眸相机能力诊断”、权限仅 `CAMERA`（`aapt2 dump permissions` 无 `INTERNET`）；
- 正式 APP 原有 Artifact 与 Secret Scan 正常产出，未受破坏。

> debug 签名每次 CI 运行自动生成 debug keystore，APK SHA-256 每次运行不同；上表哈希对应 run `52904086629`。同一代码的 APK 大小一致。

---

## 6. 真机未执行项目列表（必须保留为“未验证”）

截至本报告，诊断 APK 仅在沙箱完成构建与静态/单元验证，**未在 vivo X300 Pro 或任何真实 Android 设备上安装运行**。以下项目均为“未验证”，需要在真机运行本工具后导出 JSON/Markdown 报告，再由主管 AI 审计：

| 项目 | 状态 |
|---|---|
| vivo X300 Pro 完整 Camera ID 列表 | 未验证（未在真机扫描） |
| 逻辑摄像头与物理摄像头映射、物理 ID 的 `openable` 真实值 | 未验证 |
| 各摄像头焦距、传感器尺寸、像素阵列/有效阵列、变焦范围等真机返回值 | 未验证 |
| 后置摄像头逐个预览 + JPEG 拍摄（成功/失败、尺寸、字节数） | 未验证 |
| 前置摄像头预览 + JPEG 拍摄 | 未验证 |
| AF 触发与实际 AF 状态 | 未验证 |
| 手动 ISO / 快门（真实是否支持 MANUAL_SENSOR 及 CaptureResult 生效值） | 未验证 |
| RAW / 单次 DNG 拍摄 | 未验证 |
| HDR / Camera Extensions 公共声明（真机支持列表） | 未验证 |
| 真机导出的 JSON / Markdown 报告 | 未验证 |
| `connectedDebugAndroidTest` | 未执行（无真机/模拟器） |

---

## 7. 风险与已知限制

| 风险/限制 | 说明 |
|---|---|
| 真机能力未知 | 未在 vivo X300 Pro 实测；所有真机能力结论必须以用户运行诊断工具后导出的报告为准，禁止以此报告推断“三摄可用/支持某参数” |
| 厂商限制 | vivo 可能只暴露部分 Camera ID、限制物理摄像头独立打开、不开放 vendor tag/扩展；工具会记录失败原因与真实返回，不做绕过 |
| 预览尺寸与画面比例 | 预览尺寸按支持尺寸选择，TextureView 未做等比变换，仅用于诊断，不代表正式取景体验 |
| RAW 安全阈值 | RAW 测试仅在最小 RAW 尺寸 ≤32MP 时尝试，避免高像素传感器（如 2 亿像素）单次 RAW 导致 OOM；超过阈值记 `not_executed` 并记录原因 |
| JPEG 测试尺寸上限 | 选择 ≤12MP 的最大 JPEG 尺寸以控制内存；完整支持的尺寸仍全部列在 `cameraInventory` |
| debug 构建 | 诊断 APK 为 debug 签名，仅用于侧载诊断，不可作为正式发布包 |
| APK 哈希不可跨 run 复现 | 每次 CI 运行自动生成 debug keystore |
| Artifact 过期 | 保留 14 天，需长期留存请及时下载归档 |
| CI 无真机测试 | CI 不执行 `connectedDebugAndroidTest`；单元测试仅覆盖纯 Kotlin 映射/序列化/Markdown，不验证 Camera2 真机行为 |
| 手动曝光判定严格 | 仅当 CaptureResult 的 ISO 与曝光时间与请求值完全一致才记 success；实际设备可能量化/夹取，会如实记为 failed 并给出两者数值，不视为工具缺陷成功伪造 |
| 扩展（Extensions）未实测 | HDR/夜景/人像扩展仅查询支持列表，未执行 Extension Session 拍摄 |
| 权限拒绝/无相机 | 未授予 CAMERA 时界面禁用扫描与测试；`openCamera` 前有权限检查并捕获异常 |

---

## 8. P2-AUDIT-FIX-001 修正记录（当前有效版本）

### 8.1 修正提交与 CI

- 修正提交：`4141d032f7dfc0b3c25653c8fa1eddc74e906dce`（`fix(p2): correct camera2 key matching, AF monitoring, timeout cleanup and size caps`）
- 父提交：`488b8ae3758a1b49ec42be8c9c9e121779b7cf05`；分支：`feat/p2-x300-capability-probe`；PR #2 保持 open、未合并
- 修改文件：`camera-probe/src/main/**`（`CameraRuntimeTester.kt`、`CapabilityMapper.kt`、`TimeoutRaceGuard.kt` 新增、`ProbeModels.kt`、`ProbeMarkdown.kt`、`ProbeController.kt`）与 `camera-probe/src/test/**`（`CapabilityMapperTest.kt`、`ProbeReportSerializationTest.kt`、`ProbeMarkdownTest.kt`、`TestFixtures.kt`、`TimeoutRaceGuardTest.kt` 新增）；未修改 `app/**`、Gradle/Kotlin/依赖版本、`main`、Secret Scan
- CI（修正提交 `4141d03`）：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52906494923` | success（步骤 6/7/8/9/10 均成功） |
| Android CI | push | `52906488929` | success |
| Secret Scan | pull_request | `52906494919` | success |
| Secret Scan | push | `52906488914` | success |

PR 必需检查 `build`、`gitleaks` 均通过。

### 8.2 修正内容

| 编号 | 修正内容 |
|---|---|
| F-01 | Camera2 Key 名称比较改用 `key.name` 返回的规范名（`android.sensor.sensitivity`、`android.sensor.exposureTime`、`android.control.aeMode`、`android.control.afMode`、`android.control.afTrigger`、`android.control.mode`、`android.flash.mode`），不再使用大写 Java 常量名。`CapabilityMapper.hasManualExposureRequestKeys()` 改按规范名匹配；`availableKeys()` 返回设备上报的规范名集合；`setIfAvailable()` 改为 `trySetKey()`，直接比较 `key.name`；可用 Key 为 `null`/读取失败/不含目标 Key 时返回未设置并记录 `requestNotSet`，绝不默认可用。`requestValues` 仅记录真正成功 `builder.set` 的参数；`requestStatus` 记录 `applied` / `not_set (...)` / `set_failed (...)`，请求被拒绝记录 `operation:* = request_rejected (...)`；`notes` 对应 `requestNotSet:` / `requestSetFailed:` / `requestRejected:`。AF 测试检查并记录 `android.control.afMode`、`android.control.afTrigger` 的设置条件；手动曝光检查 `android.sensor.sensitivity`、`android.sensor.exposureTime`、`android.control.aeMode`。 |
| F-02 | AF 触发改为一次性：重复预览请求不设置 `CONTROL_AF_TRIGGER`；`CONTROL_AF_TRIGGER=START` 仅通过单次 `session.capture()` 发送一次；触发后由持续运行的重复请求回调持续收集 `CaptureResult.CONTROL_AF_STATE` 序列；AF 完成只接受触发后收到的 `CaptureResult` 中的 `FOCUSED_LOCKED` / `NOT_FOCUSED_LOCKED`；状态区分 `success`（FOCUSED_LOCKED）、`failed`（NOT_FOCUSED_LOCKED）、`continuous_scanning`（连续 AF 模式观察到扫描状态但未锁定，未声称锁定）、`timeout`（无终态/无结果）；`notes` 记录 `deviceAfModes`、`selectedAfMode`、`continuousOnlyDevice`、`observedAfStates`、`previewRepeatingRequestContainsAfTrigger=false`、`afTriggerIssuedAsSingleCapture=true`。 |
| F-03 | 新增 `TimeoutRaceGuard`：等待线程超时/失败时调用 `abandon()`，若回调已提前交付资源则由等待线程关闭，后续迟到回调返回 `closeNow=true` 并由回调立即关闭；`openCamera()` 超时后迟到的 `onOpened()` 立即关闭 `CameraDevice`；`createSession()` 超时后迟到的 `onConfigured()` 立即关闭 `CameraCaptureSession`；并处理 `onError`/`onConfigureFailed` 后的迟到回调与重复回调。`TimeoutRaceGuardTest` 含 500 次并发竞态测试，验证资源恰好关闭一次。 |
| F-04 | JPEG 测试尺寸必须 ≤12MP、预览必须 ≤2.5MP：所有公布尺寸都超过上限时选择函数返回 `null`，不再回退到最小超限尺寸；运行时测试返回 `not_executed`（`errorType=SizeCapExceeded`）并在 message/notes 写入实际公布尺寸与原因；RAW 保持 32MP 上限。新增 12MP / 2.5MP / 32MP 精确边界（恰好等于上限允许、+1 像素拒绝）与全超限返回 null 的单元测试。 |
| F-05 | 手动曝光 success 判定要求：CaptureResult 实际 `SENSOR_SENSITIVITY` 与 `SENSOR_EXPOSURE_TIME` 均存在且等于请求值、且实际 `CONTROL_AE_MODE` 为 `OFF`；任一缺失/AE 未关闭/不匹配均记 `failed`（区分 `ManualAeModeNotOff` / `ManualResultMissing` / `ManualExposureMismatch`）。测试结束发送 `CONTROL_AE_MODE=ON` 恢复请求，并在 `requestStatus`（`restoreRequest:*`、`restoreResult:*`）与 `notes`（`aeRestoreRequest:`、`aeRestoreResult: actualControlAeMode=...; acknowledged=...`）同时记录请求应用情况与实际恢复结果。 |

### 8.3 修正版诊断 APK 与 Artifact（当前有效）

CI 运行：Android CI **`52906494923`**（PR 事件，success）；运行页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52906494923

| Artifact | ID | 压缩包大小 | 到期时间（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-camera-probe-debug-apk` | `18305532041` | 8,513,964 字节 | 2027-01-14 05:12:00 | `camera-probe-debug.apk`（24,520,882 字节） |
| `camera-probe-test-lint-reports` | `18305921221` | 37,870 字节 | 2027-01-14 05:12:01 | 诊断单测 XML/HTML、Lint HTML/TXT |
| `lingmou-debug-apks` | `18305946127` | 9,214,379 字节 | 2027-01-14 05:11:57 | 正式 APP APK 与测试 APK（原 Artifact 正常） |
| `test-lint-reports` | `18306045989` | 30,197 字节 | 2027-01-14 05:11:59 | 正式 APP 单测与 Lint 报告 |

**修正版 APK 实测**（从 Artifact `18305532041` 解压）：

| 文件 | 大小（字节） | SHA-256 |
|---|---|---|
| `camera-probe-debug.apk` | 24,520,882 | `40f15aef571faffdcd371f344ea03162bb87f7d0ee57e0c3c2ce88d66df68e66` |

- 修正版 Artifact 压缩包 SHA-256：`4ce85cf22c17197b673fef3fdc02f5726ccd767f5426326de5fcc71e68b1e323`（`camera-probe-test-lint-reports` zip = `aeb6cdd66ad40c275cf77819d97b40a403733315ec00cc100ca88f0797ce1de0`）
- 下载：`gh run download 52906494923 -n lingmou-camera-probe-debug-apk`；API：`GET https://api.github.com/repos/giangnam728828-rgb/lingmou-ai-camera/actions/artifacts/18305532041/zip`
- `aapt2` 实测：包名 `com.lingmou.aicamera.probe`、versionCode 1 / 0.1.0、minSdk 30 / targetSdk 35、应用名“灵眸相机能力诊断”、权限仅 `CAMERA`（无 `INTERNET`）
- CI 测试结果（Artifact `18305921221` 实测）：诊断模块单元测试 **36 条全部通过**（CapabilityMapper 14、JsonWriter 5、ProbeMarkdown 4、ProbeReportSerialization 8、TimeoutRaceGuard 5），0 失败 / 0 跳过 / 0 错误；诊断模块 Lint `0 errors, 1 warning`（`OldTargetApi`，非阻塞）；正式 APP 单测 1 条通过、Lint `0 errors, 28 warnings`
- 本地同命令验证：exit 0，131 actionable tasks；诊断模块单测 36/36；诊断 Lint `No issues found`；`:app` 0 文件变更

### 8.4 旧 APK 与修正版 APK 对照（防止误用）

| 版本 | 提交 | CI 运行 | Artifact（ID / 压缩包大小） | APK 大小（字节） | APK SHA-256 | 诊断单测 | 状态 |
|---|---|---|---|---|---|---|---|
| 初版（修正前，勿用于真机验收） | `8338e43` | `52904086629` | `18303229949` / 8,500,450 | 24,488,114 | `8c2063a318d37f473b7ddcac22e58a9ddb29e467872c0c93a2b8d5a22c0a5f7e` | 25 | 已被修正版取代 |
| **修正版（当前有效）** | `4141d03` | `52906494923`（PR）/ `52906488929`（push） | `18305532041` / 8,513,964 | 24,520,882 | `40f15aef571faffdcd371f344ea03162bb87f7d0ee57e0c3c2ce88d66df68e66` | 36 | 等待主管 AI 再次审计 |

> 两版 APK 均由各自 CI 运行重新构建；debug keystore 每次运行自动生成，哈希不同属正常现象。真机检测必须使用修正版 APK（SHA-256 `40f15aef571faffdcd371f344ea03162bb87f7d0ee57e0c3c2ce88d66df68e66`）。真机未执行项目仍与第 6 节相同，全部未验证。

---

## 9. P2-AUDIT-FIX-002 修正记录（AF 触发帧边界，当前有效版本）

### 9.1 修正提交与 CI

- 修正提交：`44bfe6d4a5b04d72e006a3ed1be3eab30bc1ea16`（`fix(p2): bind AF verdicts to trigger frame boundary numbers`）
- 父提交：`1598764b51b12ff3f838c9b774776bf7b28f61cd`；分支：`feat/p2-x300-capability-probe`；PR #2 保持 open、未合并
- 修改文件：
  - 修改 `camera-probe/src/main/java/com/lingmou/aicamera/probe/CameraRuntimeTester.kt`（仅 `runAfTest` 的 AF 触发/监听/判定部分）
  - 新增 `camera-probe/src/main/java/com/lingmou/aicamera/probe/AfFrameBoundaryTracker.kt`
  - 新增 `camera-probe/src/test/java/com/lingmou/aicamera/probe/AfFrameBoundaryTrackerTest.kt`（10 条单测）
- 未修改 `app/**`、`applicationId`、Gradle/Kotlin/AGP/依赖、`main`、Secret Scan 策略、其他非 AF 功能
- CI（修正提交 `44bfe6d`）：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52908110990` | success |
| Android CI | push | `52908105096` | success |
| Secret Scan | pull_request | `52908110956` | success |
| Secret Scan | push | `52908105209` | success |

PR 必需检查 `build`、`gitleaks` 均通过。

### 9.2 修正内容（仅 F-02 AF 帧边界）

| 项目 | 修正 |
|---|---|
| 触发帧识别 | 单次 `session.capture(triggerRequest, triggerCallback, ...)` 使用独立 `triggerCallback`；其 `onCaptureStarted(session, request, timestamp, frameNumber)` 记录该 START 请求的真实帧号作为 AF trigger frame boundary（`afTriggerFrameBoundary`）。若 `onCaptureStarted` 未送达，同一 trigger 请求的 `onCaptureCompleted` 帧号也可作为边界证据并记录 `boundarySource`。 |
| 结果归属 | 新增纯 Kotlin `AfFrameBoundaryTracker`：持续记录预览与触发请求的全部 `CaptureResult`（`observedStates`），但只有 `frameNumber >= triggerFrameBoundary`（含触发帧本身）的结果计入 `postTriggerStates` 并允许产生终态；旧实现仅用 `triggerIssued` 布尔值判断先后，已移除。 |
| 触发前结果 | 触发帧边界尚未确定时收到的任何结果、边界之前帧号的延迟预览结果、缺失或非法帧号（`null` / 负值）的结果，均只记录不参与判定；迟到结果不会在边界确定后被追溯提升。 |
| 终态判定 | 仅接受边界帧及之后帧的 `FOCUSED_LOCKED`（success）或 `NOT_FOCUSED_LOCKED`（failed），记录 `terminalAfState`、`terminalFrame`、`terminalOrigin`；重复或乱序终态不覆盖首个已接受判定。 |
| 触发无效 | 触发请求未产生有效边界或结果（无 `onCaptureStarted` 且无 trigger `CaptureResult`，或 trigger `onCaptureFailed`）时返回 `failed`、`errorType=AfTriggerNotObserved`、`timedOut=true`（未被设备拒绝时），明确标记未验证，不假造终态。 |
| 连续 AF | 保留 `continuous_scanning`：仅当所选模式为 `CONTINUOUS_PICTURE`/`CONTINUOUS_VIDEO` 且边界之后观察到扫描状态时记录，不声称锁定成功；否则 `timeout`。 |
| 约束保持 | 仍仅发送一次 `CONTROL_AF_TRIGGER=START`（单次 `capture`）；重复预览请求不包含 `AF_TRIGGER`；`requestValues/requestStatus` 与既有 Key 规范名校验逻辑未改。 |
| 诊断字段 | `notes` 新增 `afTriggerFrameBoundary`、`boundarySource`、`triggerStartFrame`、`triggerResultFrame`、`triggerResultFrameMismatch`、`postTriggerAfStates`、`terminalFrame`、`ignoredBeforeBoundary`、`ignoredMissingFrameNumber`、`ignoredBeforeBoundaryEstablished`。 |

### 9.3 单元测试

新增 `AfFrameBoundaryTrackerTest`（10 条）：

1. 触发帧未确定时，预览 `FOCUSED_LOCKED` 不能宣称完成（`Outcome.TRIGGER_NOT_OBSERVED`）。
2. 边界之前的 `FOCUSED_LOCKED` / `NOT_FOCUSED_LOCKED` 被拒绝，记入 `ignoredBeforeBoundary`。
3. 触发帧本身的终态被接受（`terminalFrame == boundary`）。
4. 触发帧之后的 `FOCUSED_LOCKED` 被接受，`Outcome.SUCCESS`。
5. 触发帧之后的 `NOT_FOCUSED_LOCKED` 判 `Outcome.FAILED`。
6. 只有扫描状态时连续模式得 `CONTINUOUS_SCANNING`、非连续模式得 `TIMEOUT`，永不为 `SUCCESS`；触发前扫描不计入。
7. 缺失 / 负帧号不归属触发之后；边界确定前的预览结果不追溯；乱序与重复终态不覆盖首个判定。
8. 无 `onCaptureStarted` 时 trigger 自身 `CaptureResult` 可建立边界；边界前结果仍被拒绝。
9. 重复 `START` 不替换首个边界；帧号不一致记录 `triggerResultFrameMismatch`；非法起始帧号被忽略。
10. 无任何 trigger 启动/结果时保持 `TRIGGER_NOT_OBSERVED`，不产生终态。

合计 `:camera-probe` 单测 **46 条全部通过**（AfFrameBoundaryTracker 10、CapabilityMapper 14、JsonWriter 5、ProbeMarkdown 4、ProbeReportSerialization 8、TimeoutRaceGuard 5），0 失败 / 0 跳过 / 0 错误。本地完整验证命令 exit 0（131 tasks），`:camera-probe` Lint `No issues found`，`:app` 0 文件变更。

### 9.4 重新生成的诊断 APK 与 Artifact（当前有效，取代 9.5 及第 8 节版本）

CI 运行：Android CI **`52908110990`**（PR 事件，success）；运行页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52908110990

| Artifact | ID | 压缩包大小 | 到期时间（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-camera-probe-debug-apk` | `18306551304` | 8,519,289 字节 | 2027-01-14 05:24:59 | `camera-probe-debug.apk`（24,520,882 字节） |
| `camera-probe-test-lint-reports` | `18305927716` | 40,335 字节 | 2027-01-14 05:25:01 | 诊断单测 XML/HTML、Lint HTML/TXT |
| `lingmou-debug-apks` | `18306895483` | 9,214,379 字节 | 2027-01-14 05:24:54 | 正式 APP APK 与测试 APK（原 Artifact 正常） |
| `test-lint-reports` | `18305768132` | 30,204 字节 | 2027-01-14 05:24:57 | 正式 APP 单测与 Lint 报告 |

**P2-AUDIT-FIX-002 诊断 APK 实测**（从 Artifact `18306551304` 解压）：

| 文件 | 大小（字节） | SHA-256 |
|---|---|---|
| `camera-probe-debug.apk` | 24,520,882 | `77f12a5d16d7732355108e28ff80396a8cdb7a45957e16c4257eeac148681015` |

- Artifact zip SHA-256：`3d6223b66f34b5b278333c3be5b82e1e32e7ec5559baf92a39bab17ea891f2b8`；报告 zip SHA-256：`0814400b14ea20e5d1b87f2a91502aeeb9de6b7d4df3e7ac7519dfb94626bbcd`
- 下载：`gh run download 52908110990 -n lingmou-camera-probe-debug-apk`；API：`GET https://api.github.com/repos/giangnam728828-rgb/lingmou-ai-camera/actions/artifacts/18306551304/zip`
- `aapt2` 实测：包名 `com.lingmou.aicamera.probe`、应用名“灵眸相机能力诊断”、权限仅 `CAMERA`（无 `INTERNET`）
- CI 测试：诊断模块单测 **46 条全部通过**；诊断 Lint `0 errors, 1 warning`（`OldTargetApi`）；正式 APP 单测 1 条通过、Lint `0 errors, 28 warnings`

### 9.5 诊断 APK 版本对照（防止误用）

| 版本 | 提交 | CI 运行 | Artifact（ID / 压缩包大小） | APK 大小（字节） | APK SHA-256 | 诊断单测 | 状态 |
|---|---|---|---|---|---|---|---|
| 初版（修正前） | `8338e43` | `52904086629` | `18303229949` / 8,500,450 | 24,488,114 | `8c2063a318d37f473b7ddcac22e58a9ddb29e467872c0c93a2b8d5a22c0a5f7e` | 25 | 已被取代 |
| P2-AUDIT-FIX-001 | `4141d03` | `52906494923` | `18305532041` / 8,513,964 | 24,520,882 | `40f15aef571faffdcd371f344ea03162bb87f7d0ee57e0c3c2ce88d66df68e66` | 36 | 已被取代 |
| **P2-AUDIT-FIX-002（当前有效）** | `44bfe6d` | `52908110990`（PR）/ `52908105096`（push） | `18306551304` / 8,519,289 | 24,520,882 | `77f12a5d16d7732355108e28ff80396a8cdb7a45957e16c4257eeac148681015` | 46 | 等待主管 AI 再次独立审计 |

> 真机检测必须使用 **P2-AUDIT-FIX-002** 版本 APK（SHA-256 `77f12a5d…`）。更早版本的 APK 均不得用于真机验收。真机未执行项目仍与第 6 节相同，全部未验证；`connectedDebugAndroidTest` 未执行。

---

## 10. P2-AUDIT-FIX-002 补充修正：失败回调权威性（当前有效版本）

### 10.1 修正提交与 CI

- 修正提交：`76bcae1431ad14a0edd3cbc0915519eebedfd7c8`（`fix(p2): make af trigger capture failure authoritative over later results`）
- 父提交：`522ff578cdf92add599382ec0a8dca614c240105`；分支：`feat/p2-x300-capability-probe`；PR #2 保持 open、未合并
- 修改文件：
  - `camera-probe/src/main/java/com/lingmou/aicamera/probe/AfFrameBoundaryTracker.kt`（新增 `onTriggerCaptureFailed()` / `isTriggerCaptureFailed()` / `ignoredAfterTriggerFailureCount()`；失败后拒绝所有后续终态）
  - `camera-probe/src/main/java/com/lingmou/aicamera/probe/CameraRuntimeTester.kt`（仅 `runAfTest` 的 `onCaptureFailed` 接入 tracker 与 FAILED 分支）
  - `camera-probe/src/test/java/com/lingmou/aicamera/probe/AfFrameBoundaryTrackerTest.kt`（新增 5 条单测）
- 未修改 `app/**`、`applicationId`、Gradle/Kotlin/AGP/依赖、`main`、Secret Scan 策略、其他非 AF 功能
- CI（修正提交 `76bcae1`）：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52910587503` | success |
| Android CI | push | `52910582729` | success |
| Secret Scan | pull_request | `52910587475` | success |
| Secret Scan | push | `52910582795` | success |

### 10.2 修正内容

| 问题 | 修正 |
|---|---|
| 失败回调后再收到 `FOCUSED_LOCKED` 预览结果可能覆盖失败 | `triggerCallback.onCaptureFailed` 调用 `AfFrameBoundaryTracker.onTriggerCaptureFailed()` 置位失败标志；置位后 `onCaptureResult` 只记录状态、不再接受任何终态（`ignoredAfterTriggerFailure` 计数）；`classify()` 首先判断失败标志并返回 `Outcome.FAILED`，同时拒绝 `SUCCESS` 与 `CONTINUOUS_SCANNING`。失败回调本身也以 `completionLatch` 提前结束等待。 |
| 失败回调后再收到连续扫描状态不得输出 `continuous_scanning` | `classify()` 中 `triggerFailed` 为最高优先级，直接返回 `Outcome.FAILED`；`runAfTest` 对应映射为 `failed`、`errorType=AfCaptureFailed`，不再进入连续扫描/超时分支。 |
| 正常触发成功路径仍为 SUCCESS | 未置位失败标志时逻辑不变：边界帧及之后的 `FOCUSED_LOCKED` 仍判 `Outcome.SUCCESS`，由新测试与既有测试覆盖。 |

`runAfTest` 的 FAILED 分支现区分两种情况：触发捕获失败（`AfCaptureFailed`，`captureResult=null`）与 `NOT_FOCUSED_LOCKED` 终态（`AfNotFocused`）；`notes` 新增 `triggerCaptureFailed`、`ignoredAfterTriggerFailure` 字段。

### 10.3 单元测试

新增 5 条（`AfFrameBoundaryTrackerTest` 共 15 条）：

1. 失败回调后再收到 `FOCUSED_LOCKED` 预览结果：`onCaptureResult` 返回 false，`terminalAfState=null`，`classify` 为 `FAILED`（任何 AF 模式），失败通知幂等。
2. 失败回调后再收到连续扫描状态（`ACTIVE_SCAN` / `PASSIVE_SCAN` / `PASSIVE_UNFOCUSED`）：`classify` 在 `CONTINUOUS_PICTURE`、`CONTINUOUS_VIDEO`、`AUTO` 下均为 `FAILED`，不输出 `CONTINUOUS_SCANNING`；状态仅记录于 `postTriggerStates`。
3. 已接受终态后收到失败回调：`classify` 为 `FAILED`，后续 `FOCUSED_LOCKED` 不再被接受。
4. 边界尚未建立时失败：`classify` 为 `FAILED`（不是 `TRIGGER_NOT_OBSERVED` 或 `CONTINUOUS_SCANNING`）。
5. 正常触发成功路径：无失败回调时 `FOCUSED_LOCKED` 在边界后仍得 `Outcome.SUCCESS`，`isTriggerCaptureFailed=false`。

合计 `:camera-probe` 单测 **51 条全部通过**（AfFrameBoundaryTracker 15、CapabilityMapper 14、JsonWriter 5、ProbeMarkdown 4、ProbeReportSerialization 8、TimeoutRaceGuard 5），0 失败 / 0 跳过 / 0 错误。本地完整验证命令 exit 0（131 tasks），`:camera-probe` Lint `No issues found`，`:app` 单测 1/1、0 文件变更。

### 10.4 重新生成的诊断 APK 与 Artifact（当前有效）

CI 运行：Android CI **`52910587503`**（PR 事件，success）；运行页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52910587503

| Artifact | ID | 压缩包大小 | 到期时间（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-camera-probe-debug-apk` | `18308060135` | 8,519,544 字节 | 2027-01-14 05:46:07 | `camera-probe-debug.apk`（24,520,882 字节） |
| `camera-probe-test-lint-reports` | `18306583530` | 40,714 字节 | 2027-01-14 05:46:09 | 诊断单测 51 条 XML/HTML、Lint HTML/TXT |
| `lingmou-debug-apks` | `18306638331` | 9,214,376 字节 | 2027-01-14 05:46:05 | 正式 APP APK 与测试 APK |
| `test-lint-reports` | `18307790715` | 30,204 字节 | 2027-01-14 05:46:06 | 正式 APP 单测与 Lint 报告 |

**当前有效诊断 APK 实测**（从 Artifact `18308060135` 解压）：

| 文件 | 大小（字节） | SHA-256 |
|---|---|---|
| `camera-probe-debug.apk` | 24,520,882 | `a56caeaf362ca7bbbb9afd6ddf88dae63b8670680ab97478823ac59e9bd9667e` |

- Artifact zip SHA-256：`db36625c2fb4c45997ee5bc6c07fffa58a61b38e0a1eadf39e148db24c4f7de8`；报告 zip SHA-256：`f80f842eee21d1647f564ea8df460599afa29d1d48907dc923aa86568ba84424`
- 下载：`gh run download 52910587503 -n lingmou-camera-probe-debug-apk`；API：`GET https://api.github.com/repos/giangnam728828-rgb/lingmou-ai-camera/actions/artifacts/18308060135/zip`
- `aapt2`：包名 `com.lingmou.aicamera.probe`、应用名“灵眸相机能力诊断”、权限仅 `CAMERA`（无 `INTERNET`）
- CI 测试：诊断单测 51 条全部通过；诊断 Lint `0 errors, 1 warning (OldTargetApi)`；正式 APP 单测 1 条通过
- 此前 P2-AUDIT-FIX-002 版（SHA-256 `77f12a5d…`）与更早版本均已被本版本取代，不得用于真机验收

---

## 11. P2-AUDIT-FIX-004 修正记录：CaptureFailure 诊断信息完整性（当前有效版本）

### 11.1 修正提交与 CI

- 修正提交：`2a3441de5cfa1392f4665a62214bb64e1c53a07e`（`feat(p2): record capture failure diagnostics in af probe`）
- 父提交：`66606af8aabbce67c1a96e049f962a126ab81de8`；分支：`feat/p2-x300-capability-probe`；PR #2 保持 open、未合并
- 修改文件：
  - 新增 `camera-probe/src/main/java/com/lingmou/aicamera/probe/CaptureFailureMapper.kt`（`CaptureFailureInfo` 纯 Kotlin 数据结构 + `CaptureFailureMapper`）
  - 修改 `camera-probe/src/main/java/com/lingmou/aicamera/probe/CameraRuntimeTester.kt`（仅 `runAfTest` 的 `triggerCallback.onCaptureFailed`、notes 与 `AfCaptureFailed` errorMessage）
  - 新增 `camera-probe/src/test/java/com/lingmou/aicamera/probe/CaptureFailureMapperTest.kt`（6 条单测）
- 未修改 `app/**`、`applicationId`、Gradle/Kotlin/AGP/依赖、`main`、现有 AF 帧边界判定规则、Secret Scan 策略
- CI（修正提交 `2a3441d`）：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52911975566` | success |
| Android CI | push | `52911970562` | success |
| Secret Scan | pull_request | `52911975558` | success |
| Secret Scan | push | `52911970607` | success |

### 11.2 修正内容

在 `triggerCallback.onCaptureFailed(session, request, failure)` 中读取并记录 Android 公开 `CaptureFailure` 字段：

| 字段 | 读取 API | 记录位置 |
|---|---|---|
| 失败原因 | `failure.reason` → `CaptureFailureMapper.reasonName()`：`0 → REASON_ERROR`、`1 → REASON_FLUSHED`、其他 → `UNKNOWN(<原始数值>)` | `CaptureFailureInfo.reason`、`reasonCode`；notes `captureFailure=...`；errorMessage `captureFailureReason` / `captureFailureReasonCode` |
| 失败帧号 | `failure.frameNumber` | `CaptureFailureInfo.frameNumber`；notes 与 errorMessage 的 `frameNumber` / `captureFailureFrameNumber` |
| 请求序列 ID | `failure.sequenceId` | `CaptureFailureInfo.sequenceId`；notes 与 errorMessage 的 `sequenceId` / `captureFailureSequenceId` |
| 是否已捕获图像 | `failure.wasImageCaptured()` | `CaptureFailureInfo.imageCaptured`；notes 与 errorMessage 的 `imageCaptured` / `captureFailureImageCaptured` |

- 诊断信息存入 `RuntimeTestResult.notes`（`captureFailure=...` 或未收到失败回调时 `captureFailure=none`），并写入 `status=failed`、`errorType=AfCaptureFailed` 的 `errorMessage`。
- 失败判定规则保持不变：`afTracker.onTriggerCaptureFailed()` 仍使 `classify()` 返回 `Outcome.FAILED`，后续预览的 `FOCUSED_LOCKED` 不被接受；已有 trigger frame boundary 不变；失败帧号仅用于诊断，不作为对焦结果；正常 `FOCUSED_LOCKED` 成功路径不受影响。

**报告中的 CaptureFailure 诊断示例**（由 `CaptureFailureMapper.fromRaw` 生成）：

- `REASON_ERROR` 示例（reasonCode=0，frameNumber=123456，sequenceId=7，imageCaptured=false）：

  - notes：`captureFailure=reason=REASON_ERROR; reasonCode=0; frameNumber=123456; sequenceId=7; imageCaptured=false`
  - errorMessage：`triggerCaptureFailed=true; captureFailureReason=REASON_ERROR; captureFailureReasonCode=0; captureFailureFrameNumber=123456; captureFailureSequenceId=7; captureFailureImageCaptured=false; triggerFrameBoundary=...; terminalAfState=none; ...`

- `REASON_FLUSHED` 示例（reasonCode=1，frameNumber=987654，sequenceId=42，imageCaptured=true）：

  - notes：`captureFailure=reason=REASON_FLUSHED; reasonCode=1; frameNumber=987654; sequenceId=42; imageCaptured=true`
  - errorMessage：`...captureFailureReason=REASON_FLUSHED; captureFailureReasonCode=1; captureFailureFrameNumber=987654; captureFailureSequenceId=42; captureFailureImageCaptured=true;...`

- 未识别原因示例（reasonCode=9）：

  - notes：`captureFailure=reason=UNKNOWN(9); reasonCode=9; frameNumber=100; sequenceId=3; imageCaptured=false`
  - errorMessage 中含 `captureFailureReason=UNKNOWN(9); captureFailureReasonCode=9`

### 11.3 单元测试

新增 `CaptureFailureMapperTest` 6 条：

1. `REASON_ERROR` 映射与记录（reason、reasonCode、frameNumber、sequenceId、imageCaptured、notes 文本）。
2. `REASON_FLUSHED` 映射与记录。
3. 未知原因 `9` / `-1` 保留原始数值并标记为 `UNKNOWN(...)`，notes 与 errorMessage 均包含原始 code。
4. 帧号、序列 ID、imageCaptured 正确传递到 notes 与 errorMessage。
5. 已失败的 AF 在失败帧号与后续 `FOCUSED_LOCKED` 预览同帧时仍保持 `Outcome.FAILED`（任何 AF 模式），`terminalAfState=null`。
6. 正常 `FOCUSED_LOCKED` 成功路径仍为 `Outcome.SUCCESS`。

合计 `:camera-probe` 单测 **57 条全部通过**（CaptureFailureMapper 6、AfFrameBoundaryTracker 15、CapabilityMapper 14、JsonWriter 5、ProbeMarkdown 4、ProbeReportSerialization 8、TimeoutRaceGuard 5），0 失败 / 0 跳过 / 0 错误。本地完整验证命令 exit 0（131 tasks），`:camera-probe` Lint `No issues found`，`:app` 单测 1/1、0 文件变更。

### 11.4 重新生成的诊断 APK 与 Artifact（当前有效，取代第 10 节及更早版本）

CI 运行：Android CI **`52911975566`**（PR 事件，success）；运行页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52911975566

| Artifact | ID | 压缩包大小 | 到期时间（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-camera-probe-debug-apk` | `18306919921` | 8,520,190 字节 | 2027-01-14 05:57:16 | `camera-probe-debug.apk`（24,537,266 字节） |
| `camera-probe-test-lint-reports` | `18308346095` | 42,862 字节 | 2027-01-14 05:57:18 | 诊断单测 57 条 XML/HTML、Lint HTML/TXT |
| `lingmou-debug-apks` | `18307044414` | 9,214,383 字节 | 2027-01-14 05:57:14 | 正式 APP APK 与测试 APK |
| `test-lint-reports` | `18307864183` | 30,199 字节 | 2027-01-14 05:57:16 | 正式 APP 单测与 Lint 报告 |

**当前有效诊断 APK 实测**（从 Artifact `18306919921` 解压）：

| 文件 | 大小（字节） | SHA-256 |
|---|---|---|
| `camera-probe-debug.apk` | 24,537,266 | `e4e993f75d64d33460d072f4a8dc9964aff3ae6605c4faee74ecfdcd46d60a78` |

- Artifact zip SHA-256：`60cef376c2660ae679eb4c9683ec6bb95071a696975e891f4ccdd081d031449a`；报告 zip SHA-256：`3deb7d68ba381697f2c10336fb1b80df93c6a1bf4fa7e84f4a22d3358e01c514`
- 下载：`gh run download 52911975566 -n lingmou-camera-probe-debug-apk`；API：`GET https://api.github.com/repos/giangnam728828-rgb/lingmou-ai-camera/actions/artifacts/18306919921/zip`
- `aapt2`：包名 `com.lingmou.aicamera.probe`、应用名“灵眸相机能力诊断”、权限仅 `CAMERA`（无 `INTERNET`）
- CI 测试：诊断单测 57 条全部通过；诊断 Lint `0 errors, 1 warning (OldTargetApi)`；正式 APP 单测 1 条通过
- 此前 `a56caeaf…`（第 10 节）及更早版本均已被取代，不得用于真机验收

---

## 12. 审计与合并状态





- 代码与文档提交在 `feat/p2-x300-capability-probe`，PR 目标为 `main`；`main` 未被直接修改，PR 未合并。
- 状态：已完成 P2-AUDIT-FIX-001（F-01～F-05）、P2-AUDIT-FIX-002（AF 帧边界及失败回调权威性）、P2-AUDIT-FIX-004（CaptureFailure 诊断信息）修正，**待主管 AI 再次独立审计**；编码 AI 不自行合并，不宣称 P2 验收通过。
- 只有取得真实 vivo X300 Pro 导出的诊断报告（使用修正版 APK）并经主管 AI 审计通过后，才允许进入 P3 Camera2 正式引擎开发。
