# P2-X300-CAPABILITY-001｜vivo X300 Pro 相机能力侦察工具任务书（归档）

| 项目 | 内容 |
|---|---|
| 任务编号 | P2-X300-CAPABILITY-001 |
| 仓库 | https://github.com/giangnam728828-rgb/lingmou-ai-camera |
| 目标分支 | `feat/p2-x300-capability-probe` |
| 基线分支 | `main` |
| 基线 Commit SHA | `dacaeb1b11b67cd845f216f793a02aa9b20a23be` |
| 目标设备 | vivo X300 Pro |
| 执行角色 | 编码 AI；主管 AI 审计；独立 PR，不自行合并 |
| 启动前置条件 | `main` 合并提交 `dacaeb1b…` 的 Android CI run `52902334702` 成功（已核实：success） |

## 1. 本阶段唯一目标

制作独立安装的 Android 相机能力诊断 APP，在 vivo X300 Pro 真机上侦察 Android Camera2 对外公开的硬件能力，并验证部分能力是否真实可用。本阶段不开发正式相机功能、不开发 AI、不修改正式 APP 拍摄流程。

诊断工具必须能够：

1. 枚举设备公开的 Camera ID。
2. 识别逻辑摄像头与物理摄像头的对应关系。
3. 读取镜头、传感器、焦距、输出格式、曝光、ISO、AF、OIS、RAW 等能力。
4. 对可以独立打开的摄像头逐个进行预览及 JPEG 拍摄验证。
5. 在条件允许时，实际测试手动曝光和 ISO。
6. 导出完整 JSON 和可读 Markdown 诊断报告。

## 2. 工程与分支约束

- 从 `main` SHA `dacaeb1b…` 创建新分支 `feat/p2-x300-capability-probe`，禁止直接修改 `main`。
- 技术基线：AGP 8.7.3、Kotlin 2.0.21、Gradle 8.9、compileSdk 35、minSdk 30、targetSdk 35、Java/JVM 17、Jetpack Compose；既有模块 `:app`。
- 新增独立 Android Application 模块：`:camera-probe`；namespace/applicationId：`com.lingmou.aicamera.probe`；应用名称：灵眸相机能力诊断。正式 APP 与诊断 APP 必须能独立安装和运行。
- 允许修改：`settings.gradle.kts`、`camera-probe/**`、`.github/workflows/android.yml`、`README.md`、`docs/tasks/P2-X300-CAPABILITY-001.md`、`docs/reports/`。
- 禁止修改：直接修改 `main`、`app/**`、正式 APP 的 `applicationId`、升级 AGP/Kotlin/Gradle/compileSdk 或现有依赖、引入大型相机框架或 AI SDK、添加网络权限、上传用户拍摄内容、使用隐藏 API/反射绕过/厂商私有接口/逆向工程、以系统相机替代取景或拍摄。
- 优先使用 Android 原生 Camera2 API。

## 3. 诊断功能要求

### 3.1 设备信息

记录 Manufacturer、Brand、Model、Device、Product；Android 版本与 API Level；Build Display 等公开系统版本信息；诊断时间、报告 schemaVersion。禁止读取 IMEI、序列号、Android ID、用户账户、定位等无关个人信息。

### 3.2 Camera ID 与逻辑/物理摄像头

通过 `CameraManager.cameraIdList` 枚举；每个 Camera ID 读取 Lens Facing、Supported Hardware Level、Available Capabilities、Available Focal Lengths、Sensor Physical Size、Pixel Array Size、Active Array Size、Zoom Ratio 范围、Physical Camera IDs、Flash Availability。

逻辑摄像头特别处理：检查 `REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA`；读取 `getPhysicalCameraIds()`；分别读取物理摄像头 Characteristics；判断物理 ID 是否存在于 `cameraIdList`；明确记录 `openable=true/false`；不把无法独立打开的物理 ID 当作普通 Camera ID 尝试打开；不将 Camera ID 0、1、2 硬编码为主摄、超广角或长焦；所有结果以设备实际返回数据为准。

### 3.3 传感器与拍摄参数

读取 Exposure Time Range、Sensitivity Range、Max Analog Sensitivity、Available AF/AE/AWB Modes、OIS Modes、Video Stabilization Modes、Exposure Compensation Range 和 Step、Available Scene Modes、Available Request Keys、Available Result Keys、Available Output Formats 和 Sizes、Minimum Frame Duration、RAW/YUV/JPEG/PRIVATE 输出能力、设备公开的 HDR 或 Camera Extensions 信息（若系统 API 可读取）。没有返回的字段明确记录 `null` 或 `not_reported`，不填推测值。

### 3.4 真机预览和 JPEG 拍摄测试

对可独立打开的 Camera ID 按顺序打开，不同时占用多个摄像头；建立预览 Session；显示真实预览画面；测试一次 JPEG 拍摄；记录预览/拍摄是否成功、输出格式、尺寸、文件字节数；记录 CameraDevice、CameraCaptureSession 错误和超时；测试结束正确关闭 CameraDevice、Session、ImageReader 和 Surface。测试图片仅用于当前诊断，不上传或写入公共相册，不将照片内容嵌入报告。

### 3.5 AF、ISO 和快门验证

AF：检查公布模式；支持时触发一次自动对焦；记录请求状态、实际 AF 状态及超时。

手动 ISO/快门：先判断 `MANUAL_SENSOR` 等必要能力；检查 CaptureRequest Keys 与合法数值范围；满足条件才执行；使用保守参数、不启用闪光灯；测试前关闭 AE 并记录；分别记录请求值与 CaptureResult 实际返回值；测试结束恢复自动曝光；不具备能力时记录 `unsupported`，不得伪造成功。

### 3.6 RAW 与 HDR

RAW：检查 RAW Capability、RAW_SENSOR 输出格式和尺寸；能力与条件允许时执行单次 DNG 测试；失败保留异常类型与原因；不得把元数据支持写成实际 DNG 拍摄成功。

HDR：只记录 Android 公共 API 可确认的 Scene Modes、Extensions；不得把系统相机具备 HDR/夜景/厂商算法等同于第三方 APP 可调用；不得宣称接入 vivo VS1、V3+ 或厂商私有影像算法。

## 4. 界面与导出

Compose 界面包含：设备信息、扫描摄像头能力、Camera ID 列表、单个 Camera ID 详细信息、逐个摄像头预览和拍摄测试、AF/手动曝光/RAW 测试入口、当前测试进度和错误日志、导出 JSON、导出 Markdown。所有拍摄测试由用户主动点击启动。

导出使用 Storage Access Framework，不申请旧式存储权限。JSON 顶层至少包含：`schemaVersion`、`generatedAtUtc`、`device`、`cameraInventory`、`logicalPhysicalMapping`、`capabilityTests`、`runtimeTests`、`errors`、`limitations`。Markdown 供主管 AI 阅读审查。界面明确说明数据仅本机采集、不上传照片、不需要互联网、报告不包含设备唯一标识；Manifest 不得声明 `INTERNET` 权限。

## 5. 测试与 CI

为数据解析、能力映射、未知枚举、空字段和 JSON 序列化编写 JVM 单元测试。CI 至少执行：

```bash
./gradlew \
  :app:testDebugUnitTest \
  :app:lintDebug \
  :app:assembleDebug \
  :app:assembleDebugAndroidTest \
  :camera-probe:testDebugUnitTest \
  :camera-probe:lintDebug \
  :camera-probe:assembleDebug \
  --continue --stacktrace --no-daemon
```

新增独立 APK Artifact：`lingmou-camera-probe-debug-apk`。正式 APP 原有 Artifact 和 Secret Scan 不得被破坏。无真机 CI 环境不得虚报 `connectedDebugAndroidTest` 通过。

## 6. 真机测试阶段（待用户执行）

编码 AI 交付诊断 APK 后不合并 PR，由用户在 vivo X300 Pro 安装并运行诊断工具，至少完成：扫描导出完整 Camera ID 列表；确认逻辑/物理映射；可独立访问后置摄像头逐个预览和拍摄；测试前置摄像头；记录焦距、传感器尺寸、输出尺寸；验证 AF；验证手动 ISO/快门（有能力时）；检查 RAW/HDR 相关支持；导出 JSON 与 Markdown。无真实设备结果的项目保留为“未验证”。

## 7. 验收标准（主管 AI 审计）

构建、Lint、单元测试和 CI 通过；`:app` 保持未改动；正确识别 Camera ID 与逻辑/物理摄像头；不存在把未公开能力误判为可用的情况；真正读取 CaptureResult 而非只记录 CaptureRequest；正确释放摄像头资源；报告完整、可读、可复现；遵守离线和隐私边界。审计结论采用 PASS / PASS WITH FINDINGS / FAIL。

P2 编码完成不等于 vivo X300 Pro 真机能力验收通过。只有取得真实设备诊断报告并经主管 AI 审计，才允许进入 P3 Camera2 正式引擎开发。
