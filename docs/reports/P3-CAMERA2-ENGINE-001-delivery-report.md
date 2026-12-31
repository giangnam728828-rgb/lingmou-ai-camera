# P3-CAMERA2-ENGINE-001 交付报告｜灵眸相机 Camera2 引擎

- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- 开发分支：`feat/p3-camera2-engine`
- `main` 基线 SHA：`dacaeb1b11b67cd845f216f793a02aa9b20a23be`
- 最终代码提交 SHA：`49c355548f217d2ca62ead8525e377d6775308e2`（`feat(p3): add camera2 preview capture engine and camera ui`）
- 交付文档提交：添加本报告与 README 更新的后续文档提交（最新 head 见 PR #3）
- PR：#3 https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/3（open，未合并，等待主管 AI 独立审计）
- 基线核对：`git fetch origin` 后 `origin/main = dacaeb1b11b67cd845f216f793a02aa9b20a23be`，与任务书一致；P2 / PR #2 未改动、未合并、未 cherry-pick

## 1. 修改文件列表（相对基线 dacaeb1）

新增：

- `app/src/main/java/com/lingmou/aicamera/camera/CameraState.kt`（状态枚举、状态机、焦点 UI 状态）
- `.../camera/CameraCapabilities.kt`（Camera2 枚举/常量纯映射）
- `.../camera/CameraModels.kt`（SizeI/SensorRect/EV/Zoom/Capabilities 数据模型）
- `.../camera/CameraCatalog.kt`（相机枚举候选与前后摄选择，纯逻辑）
- `.../camera/CameraHardwareReader.kt`（读取公开 CameraCharacteristics）
- `.../camera/CameraSizeSelector.kt`（预览/JPEG 尺寸选择、曝光与变焦数学、触摸对焦映射）
- `.../camera/CameraAfTracker.kt`（AF 帧边界、失败优先判定、失败诊断）
- `.../camera/ResourceRaceGuard.kt`（超时与迟到回调资源归属）
- `.../camera/CameraThread.kt`（专用 HandlerThread）
- `.../camera/CameraEngine.kt`（引擎接口与监听器）
- `.../camera/Camera2Engine.kt`（Camera2 引擎实现）
- `.../camera/PhysicalRoute.kt`（物理路由结果模型、判定器、JSON 报告）
- `.../camera/PhysicalRouteTester.kt`（单物理 ID 路由测试执行器）
- `.../camera/CameraError.kt`（错误码与用户提示、设备错误映射）
- `.../media/PhotoSaver.kt`（MediaStore DCIM/Lingmou 保存、诊断 JPEG 私有保存）
- `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraViewModel.kt`
- `.../ui/camera/CameraScreen.kt`
- `.../ui/camera/CameraPreview.kt`
- `.../ui/camera/CameraControls.kt`
- `app/src/test/java/com/lingmou/aicamera/camera/*`（8 个测试类，共 51 条；加上原有 `ProjectIdentityTest` 共 52 条）
- `app/src/androidTest/java/com/lingmou/aicamera/CameraUiTest.kt`（8 条 Compose UI 仪器测试）
- `docs/tasks/P3-CAMERA2-ENGINE-001.md`

修改：

- `app/src/main/java/com/lingmou/aicamera/MainActivity.kt`（切换为真正相机页面）
- `app/src/androidTest/java/com/lingmou/aicamera/MainActivityTest.kt`（权限首屏测试）
- `README.md`（P3 阶段说明与验收边界）
- `docs/reports/P3-CAMERA2-ENGINE-001-delivery-report.md`（本报告）

未修改：`applicationId`、`compileSdk 35 / minSdk 30 / targetSdk 35`、AGP/Kotlin/Gradle/Compose 依赖版本、`AndroidManifest.xml`（仅保留 CAMERA 权限，无 INTERNET/存储权限）、`.github/workflows/*`（沿用现有 Android CI 与 Secret Scan）、P2 分支与 PR #2。

## 2. 实现说明

### 2.1 架构与线程

- `Camera2Engine` 实现 `CameraEngine` 接口；Compose / ViewModel 只持有状态与调用接口，不接触 `CameraDevice` 或 `CameraCaptureSession`。
- 所有 Camera2 调用与回调运行于专用 `CameraThread`（`HandlerThread`）；UI 回调经主线程 `Handler` 派发。
- 统一状态机 `CameraStateMachine`：`NO_PERMISSION / IDLE / OPENING / CONFIGURING_SESSION / PREVIEWING /
  CAPTURING / SWITCHING / RECOVERING / ERROR / CLOSED`，非法事件保持原状态。
- 每次打开/切换/重试递增 `generation`；回调与超时任务核对 generation，旧相机回调不会修改新状态。
- `ResourceRaceGuard` 处理 `openCamera` / `createCaptureSession` / `close` 超时与迟到回调的竞态，保证资源恰好关闭一次；`CameraDevice`、Session、ImageReader、Surface 在 `closeCameraResources` / `finally` 路径显式释放。
- 打开、会话配置、拍照、对焦均有超时与可重试错误状态；`onDisconnected` / `onError` / `onConfigureFailed` 转为 ERROR 并提供“重试”。

### 2.2 相机枚举与选择

- 启动时读取 `CameraManager.cameraIdList`，逐个读取 `LENS_FACING`、`INFO_SUPPORTED_HARDWARE_LEVEL`、`REQUEST_AVAILABLE_CAPABILITIES`。
- 后摄优先 `LOGICAL_MULTI_CAMERA` 逻辑相机，否则第一个后摄；前摄取第一个前摄；不硬编码 ID "0"/"1"。
- 能力读取：预览/JPEG 输出尺寸、AF/AE 模式、EV（`CONTROL_AE_COMPENSATION_RANGE` + `STEP`）、变焦（`CONTROL_ZOOM_RATIO_RANGE` + `SCALER_AVAILABLE_MAX_DIGITAL_ZOOM` + `SCALER_CROP_REGION`）、AF/AE 最大区域数、active array、sensor orientation、物理相机 ID 集合、可用请求 Key。读不到的能力保持空/`unavailable`，不补值。
- 尺寸选择：预览优先 cap 内接近 16:9 的最大尺寸（上限 2.5MP），JPEG 取 cap 内最大尺寸（上限 12MP）；无效尺寸忽略；全部超限时回退到最小合法尺寸（降级仍可用）；无可用尺寸报错。

### 2.3 预览与拍照

- 预览选用 **TextureView**：与 Compose 叠加层（对焦框、按钮、调试面板）组合方便，生命周期回调直接给出 SurfaceTexture，便于在旋转/前后台/切换时确定性挂载与释放。
- 预览容器按当前预览尺寸与屏幕方向计算宽高比（竖屏用 `height/width`），避免拉伸；TextureView 随相机状态保持挂载（ERROR 除外），确保启动阶段就提供真实 preview Surface，避免“无 Surface 无法开会话”的死锁。
- JPEG：`ImageReader`（JPEG，maxImages=2）+ `TEMPLATE_STILL_CAPTURE` 请求；设置 `JPEG_ORIENTATION`（按 sensor orientation 与 display rotation 计算，前摄镜像方向按前摄规则计算）、EV、变焦；拍照中状态为 `CAPTURING`，UI 禁用快门防止重复提交；收到 JPEG 后在保存线程写入 MediaStore `DCIM/Lingmou`（`IS_PENDING` pending 写入，成功后公开），及时关闭 Image；失败时恢复到 `PREVIEWING` 并显示可理解错误。
- 保存位置：`MediaStore.Images.Media.EXTERNAL_CONTENT_URI`，`RELATIVE_PATH = DCIM/Lingmou`，`minSdk 30` 无需存储权限；文件名 `IMG_LINGMOU_yyyyMMdd_HHmmss_SSS_<seq>.jpg` 防止覆盖。

### 2.4 AF / 触摸对焦 / 曝光 / 变焦

- 预览 repeating request 使用连续 AF 模式（`CONTINUOUS_PICTURE` 优先，其次 `CONTINUOUS_VIDEO` / `AUTO` / `OFF`），**不包含** `CONTROL_AF_TRIGGER`。
- 触摸对焦：独立 `FocusSession` + 独立 trigger 回调；`onCaptureStarted` 的 frameNumber 作为 AF trigger frame boundary；仅 `frameNumber >= boundary` 的预览/触发 `CaptureResult` 可产生终态；`onCaptureFailed` 置位失败后为最高优先级，后续帧不能覆盖；超时 2.8s 恢复；状态 `IDLE / FOCUSING / FOCUSED / FAILED` 驱动对焦框颜色，1.6s 后复位。
- 触摸坐标：`TouchFocusMapper` 将预览归一化点按 sensor orientation / display rotation / 前摄镜像映射到 sensor active array，生成 `MeteringRectangle`；仅在设备公布 AF/AE regions 能力且可用 Key 包含对应 Key 时提交 `CONTROL_AF_REGIONS` / `CONTROL_AE_REGIONS`，否则安全降级为普通 AF。
- EV：范围与步进运行时读取，Slider 索引映射 EV，通过 `CONTROL_AE_EXPOSURE_COMPENSATION` 提交到预览和静态拍照请求。
- 变焦：运行时读取范围；若 `CONTROL_ZOOM_RATIO` 在可用请求 Key 中，使用 `CONTROL_ZOOM_RATIO`；否则回退 `SCALER_CROP_REGION`（`ZoomMath.cropRectForZoom` 居中裁剪并限制在 active array 内、比例限制在 `1..maxDigitalZoom`）。参数更新通过重建 repeating request 实时生效。

### 2.5 物理摄像头路由验证（P3-MultiCamera）

- 仅通过**逻辑后摄 CameraDevice** 测试物理 ID：逻辑相机已打开后，测试时关闭普通会话/设备并重新打开逻辑相机 ID，使用
  `OutputConfiguration(previewSurface).setPhysicalCameraId(physicalId)` + `OutputConfiguration(jpegReader.surface).setPhysicalCameraId(physicalId)` 与 `SessionConfiguration` 创建会话；**绝不以 `openCamera("2"/"3"/"4")` 冒充物理路由**。
- 每个物理 ID 测试记录：Session 是否配置、是否收到真实预览 `CaptureResult`、是否捕获 JPEG、JPEG 是否保存（应用私有目录 `files/physical-route/`，诊断用途，不写入相册）、JPEG 尺寸/字节数/路径、`TotalCaptureResult` 物理结果证据（API 31+ `getPhysicalCameraTotalResults()`；API 30 `getPhysicalCameraResults()`；并记录 `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID`）、错误信息。
- 状态判定：`sessionConfigured=false` 且配置失败/异常 → `unsupported`；未尝试/未完成 → `not_tested`；会话建立后预览帧、JPEG 捕获、JPEG 保存、物理结果证据全部具备且无错误 → `success`；其他 → `failed`。不会把“提交了 OutputConfiguration”当作成功。
- UI 默认不显示虚假的 0.5×/1×/3× 按钮，也不把物理 ID 命名为主摄/长焦/超广角；仅在“诊断”面板显示逻辑相机声明的物理 ID、焦距信息与测试状态及“测试”按钮。测试结果写入 JSON 报告：`getExternalFilesDir(null)/physical-route-report.json`。
- 本次交付**未在真机测试**：三个物理 ID 初始状态均为 `not_tested`，见第 4 节。

### 2.6 生命周期与异常

- 首次进入无权限显示权限引导页（授予权限 / 前往系统设置）；拒绝后展示 rationale；从系统设置返回时 ON_RESUME 重新检查权限并启动。
- ON_PAUSE 停止并释放相机与 Surface；ON_RESUME 重新打开；TextureView 销毁/重建对应 detach/attach；旋转导致 Activity 重建时 ViewModel 保留、相机重新连接。
- 处理：相机被占用/最大相机数（`CameraDevice.StateCallback` onError/onDisconnected）、设备错误、Session configure failed、Session/打开超时、CaptureFailed、拍照超时、保存失败、对焦超时；错误状态显示原因与“重试”按钮。
- 错误时若预览 Surface 被移除，`detachPreviewSurface` 不会覆盖 ERROR 状态，保证错误卡片与重试入口可见。

## 3. 构建、测试与 CI

### 3.1 本地验证

执行命令：

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest \
  --continue --stacktrace --no-daemon
git diff --check
```

结果：

- Gradle exit 0（80 actionable tasks）
- JVM 单元测试 **52/52 通过**，0 失败 / 0 跳过 / 0 错误：

| 测试类 | 数量 | 覆盖 |
|---|---|---|
| CameraCatalogTest | 6 | Camera ID/朝向映射、能力模型、逻辑相机优先、无 ID 硬编码 |
| CameraSizeSelectorTest | 6 | 预览/JPEG 尺寸选择、上限边界、全超限降级、异常尺寸 |
| CameraControlMathTest | 5 | EV 范围/步进/索引、变焦 clamp、裁剪区域边界、变焦能力构造 |
| TouchFocusMapperTest | 8 | 0/90/180/270 旋转、前摄镜像、display rotation、偏移、对焦框边界、无效 active array |
| CameraAfTrackerTest | 10 | 触发帧边界、旧帧拒绝、缺失帧号、连续 AF、CaptureFailure 优先、失败原因映射、成功路径 |
| CameraStateMachineTest | 6 | 打开/预览/拍照/切换/错误恢复/权限/释放、非法事件忽略 |
| ResourceRaceGuardTest | 4 | 超时与迟到回调、所有权转移、重复回调、300 次并发竞态恰好释放一次 |
| PhysicalRouteTest | 6 | unsupported/failed/not_tested/success 判定、摘要、JSON 报告转义与字段 |
| ProjectIdentityTest | 1 | applicationId 未变 |
| **合计** | **52** | |

- Lint：本地 `0 errors, 3 warnings`（均为 `ui-test-manifest 1.7.5 → 1.7.6` 依赖更新提示；CI 因依赖索引报告 `0 errors, 28 warnings`，与 P1 基线同类非阻塞提示）。
- Debug APK 与 androidTest APK 构建成功。
- Android 仪器测试源码（`MainActivityTest` 1 条 + `CameraUiTest` 8 条）随 `assembleDebugAndroidTest` 编译成功；覆盖权限首屏、预览/控制按钮、拍照中快门禁用、切换镜头 UI、错误与重试、预览组件随 ERROR 移除、对焦/拍照状态显示、物理路由诊断面板。**`connectedDebugAndroidTest` 未执行**（无真机/模拟器），不得视为通过。
- `aapt2` 校验自定义构建 APK：包名 `com.lingmou.aicamera`、versionName 0.1.0、targetSdk 35、应用名“灵眸相机”、权限仅 `android.permission.CAMERA`（另有系统自动注入的 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`），无 INTERNET、无存储权限。

### 3.2 GitHub Actions

代码提交 `49c3555`：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52915977899` | success |
| Android CI | push | `52915963857` | success |
| Secret Scan | pull_request | `52915977932` | success |
| Secret Scan | push | `52915963774` | success |

PR #3 必需检查 `build`、`gitleaks` 均通过（`gh pr checks` 记录见交付评论）。

### 3.3 CI 产物与 APK

来自 PR run `52915977899`：

| Artifact | ID | 压缩包大小 | 到期（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-debug-apks` | `18309417501` | 9,360,460 字节 | 2027-01-14 06:29:15 | `app-debug.apk`、`app-debug-androidTest.apk` |
| `test-lint-reports` | `18309519071` | 48,601 字节 | 2027-01-14 06:29:17 | JVM 测试报告、Lint 报告 |

APK 实测（从 Artifact 解压）：

| 文件 | 大小（字节） | SHA-256 |
|---|---|---|
| `app-debug.apk` | **24,521,084** | **`69a017bd7347f7fc91542fd4af264a60b18ca382a087e6e92814511a388b4d9b`** |
| `app-debug-androidTest.apk` | 2,155,828 | `a9aa10ac528863a5e7fb2dd9bf52f5abdfee80afc28e3752edc1d250cfbe3aac` |

- `lingmou-debug-apks` zip SHA-256：`bc1fc0f6c8d89e6a88ef3038774f934a32253fdbe4684f957b0ac55172d3d71d`
- `test-lint-reports` zip SHA-256：`cbea85642b4af16866da46edb7e88d8b1ea21033680e22c1d02f7b27ecb7dc71`
- 下载：`gh run download 52915977899 -n lingmou-debug-apks`，或 https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52915977899 Artifacts
- CI 测试：JVM 52/52 通过；Lint `0 errors, 28 warnings`。

## 4. vivo X300 Pro 真机验收状态（全部未执行）

**本交付未连接真机，`connectedDebugAndroidTest` 与以下 R01～R17 全部为 `not_tested`，没有用模拟数据填充。**

| 编号 | 测试项目 | 状态 | 验收要求 |
|---|---|---|---|
| R01 | 首次启动 | not_tested | 正确请求相机权限 |
| R02 | 后摄预览 | not_tested | 有连续真实画面 |
| R03 | 后摄拍照 | not_tested | 连续拍摄 10 张 JPEG |
| R04 | 相册保存 | not_tested | JPEG 出现在系统相册 |
| R05 | 前摄切换 | not_tested | 前摄预览正常 |
| R06 | 前摄拍照 | not_tested | 连续拍摄 10 张 JPEG |
| R07 | 对焦 | not_tested | 近距离、远距离目标均可测试 |
| R08 | 触摸对焦 | not_tested | 对焦位置与点击位置一致 |
| R09 | 变焦 | not_tested | 画面真实变化且范围正确 |
| R10 | EV | not_tested | 曝光补偿真实生效 |
| R11 | 后摄物理 ID 2 | not_tested | 独立记录路由结果 |
| R12 | 后摄物理 ID 3 | not_tested | 独立记录路由结果 |
| R13 | 后摄物理 ID 4 | not_tested | 独立记录路由结果 |
| R14 | 后台恢复 | not_tested | 返回应用后预览恢复 |
| R15 | 前后摄反复切换 | not_tested | 至少 20 次，无崩溃 |
| R16 | 连续运行 | not_tested | 连续预览至少 5 分钟，无明显异常 |
| R17 | 相机占用异常 | not_tested | 有可理解的错误和恢复入口 |

### 4.1 物理摄像头路由结论

| 逻辑相机 | 物理 ID | 报告焦距（P2 数据） | 当前状态 | 结论 |
|---|---|---|---|---|
| 逻辑后摄（待真机确认为当前设备逻辑相机 ID） | 2 | 7.00mm | not_tested | 未验证；不得据此认定为主摄/长焦/超广角 |
| 同上 | 3 | 22.48mm | not_tested | 未验证 |
| 同上 | 4 | 2.32mm | not_tested | 未验证 |

- 测试入口：应用“诊断”面板 → 逐个点击物理 ID 旁的“测试”；结果状态与摘要显示在面板，并写入应用外部文件目录 `physical-route-report.json`。
- 当前**没有**任何物理 ID 被标记为 `success`，界面也未显示 0.5×/1×/3× 镜头按钮或镜头名称。
- P3 仍保留逻辑后摄自动工作模式；即使某个物理 ID 返回 `unsupported`，逻辑相机预览/拍照仍继续工作。
- P3-MultiCamera 未验收，不得用逻辑相机预览成功掩盖物理路由未验证的事实。

## 5. 未验证项目与当前风险

- **真机功能全部未验证**：vivo X300 Pro 上预览方向/比例、拍照 JPEG 方向与内容、连续拍照稳定性、触摸对焦位置映射、AF 状态跳转、EV/变焦实际效果、重复切换、长时间运行、后台恢复、相机占用错误均未实测。
- **物理路由未验证**：ID 2/3/4 的 `OutputConfiguration.setPhysicalCameraId` 是否被 vivo HAL 支持、Session 是否建立、是否产生对应物理 `CaptureResult` 未知；不宣称任何物理镜头可用。
- 预览变换：采用“按预览尺寸保持纵横比的 TextureView + 系统相机 buffer transform”，未在真机验证不同旋转/分屏/挖孔屏下的最终构图；如真机发现旋转方向或裁切异常需在 P3-MultiCamera 验证后调整矩阵。
- `CONTROL_ZOOM_RATIO` 与 `SCALER_CROP_REGION` 的可用性、EV Key 可用性依赖 `availableCaptureRequestKeys`；若 OEM 未上报，则相关控制可能不生效（但已 try/catch，不会导致崩溃）。变焦/EV 的 UI 目前按能力显示，真机实际生效需验收确认。
- 触摸对焦坐标映射只做了逻辑单元测试，未在真机与照片/取景器对齐校准；`MeteringRectangle` 坐标系按 active array 处理。
- JPEG 测试尺寸上限（预览 2.5MP / JPEG 12MP）为稳定性保护；全部尺寸超限时回退到最小合法尺寸，真机若报出异常尺寸需观察。
- 物理路由诊断 JPEG 保存于应用私有目录，不进入相册；结果需通过面板/JSON 报告查看（外部文件目录路径依赖设备）。
- `connectedDebugAndroidTest` 未执行；Compose 仪器测试仅编译，UI 运行时行为未在设备验证。
- 未变更依赖；Lint 仍有既有依赖版本提示（非阻塞）。
- 真机调试若需导出 `physical-route-report.json`，可使用 `adb shell run-as`（仅 debug 包）或从应用外部文件目录读取。

## 6. 下一阶段建议

1. 由用户安装 CI Debug APK（SHA-256 `69a017bd…`）到 vivo X300 Pro，按 R01～R17 执行真机验收并记录实际结果；`connectedDebugAndroidTest` 在真机连接后执行。
2. 优先验证 P3-Core：后摄预览/拍照/相册保存/前后摄切换/触摸对焦/变焦/EV；根据真机结果修正预览旋转矩阵、JPEG 方向或对焦坐标。
3. 单独验证 P3-MultiCamera：逐个测试物理 ID 2/3/4，记录 `unsupported` / `failed` / `success` 及 `TotalCaptureResult` 证据；只有真实输出与物理结果同时存在才视为支持。
4. 根据真机测试结果决定是否需要补充物理路由导出增强（例如应用内分享 JSON 报告）或稳定性修正。
5. P3-Core 与 P3-MultiCamera 均需主管 AI 独立审计后，方可进入 P4 AI 视觉模块；本阶段不开始 P4。

## 7. 结论

- P3-Core（Camera2 基础引擎与相机页面）：代码、JVM 单元测试、Lint、Debug/AndroidTest APK 构建与 CI 已完成；**真机验收未执行（not_tested）**。
- P3-MultiCamera（物理路由）：诊断实现已完成；**物理 ID 2/3/4 均未验证（not_tested）**。
- 本报告不宣称 P3 通过最终验收；最终状态由主管 AI 独立审计与用户真机验证结果确定。
