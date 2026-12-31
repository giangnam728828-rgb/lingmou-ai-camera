# P3-CAMERA2-ENGINE-001 交付报告｜灵眸相机 Camera2 引擎

- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- 开发分支：`feat/p3-camera2-engine`
- `main` 基线 SHA：`dacaeb1b11b67cd845f216f793a02aa9b20a23be`
- 初始代码提交 SHA：`49c355548f217d2ca62ead8525e377d6775308e2`
- P3-AUDIT-FIX-001 修复提交 SHA：`68cf12185f951060689474e8d523bd8f9cdd8a00`
- P3-DEVICE-FIX-001 修复提交 SHA：`c9c4b96ee0a898ea845e2d9344488d9a61a7ee64`
- P3-DEVICE-FIX-002 修复提交 SHA：`e8cc43fc34e84fdd8ab7b90f7bc58939e5d1f881`
- P3-DEVICE-FIX-003 修复提交 SHA：`f743ad5e8b13a54655be2b3f384e99359f347f5c`
- P3-DEVICE-FIX-004 修复提交 SHA：`3844b4d3c15587e5159f7c02895e17f4a7539fca`（`fix(p3): read real surface texture transform and compose preview chain`）
- P3-DEVICE-FIX-005 修复提交 SHA（当前有效代码）：`10180cd3545c1f3ca73425cf6c309bbba33cbd3f`（`fix(p3): use AOSP front rotation and mirror order to fix upside-down selfie preview`）
- P3-DEVICE-FIX-005 最新文档提交 SHA：`f73c922d67ea43f6e55e53199d72b548126b3c7e`（本节验收收尾文档另计后续提交）
- 当前有效 APK SHA-256：`76c865cbb779b1011ac1194b43bc051e0975501974a13539314a35a42f1ecf52`（见第 13.4 节）
- 最新 head：包含本报告更新的文档提交（最新 head 与 CI 见 PR #3）；当前有效代码/APK/CI 见第 13 节
- 说明：第 9/10 节中关于“应用假设 TextureView 已完成传感器旋转”的模型已被第 11 节（P3-DEVICE-FIX-004）取代；第 12 节“真机验收未执行”的历史结论已被第 13/14 节取代：FIX-005 修正前摄方向后，用户已完成 vivo X300 Pro 真机测试并确认正常（证据类型 `USER_REPORTED_DEVICE_PASS`，无仓库内设备日志/截图）。
- PR：#3 https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/3（open，未合并；等待主管 AI 独立审计与用户批准合并）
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

## 7. P3-AUDIT-FIX-001 修复记录（三个独立审计问题，当前有效版本）

### 7.1 基本信息

1. 仓库地址：https://github.com/giangnam728828-rgb/lingmou-ai-camera
2. 分支名称：`feat/p3-camera2-engine`
3. 修改前 HEAD：`89a11eac7a36b50142a50e925a2510e1e5f3ae61`
4. 修改后代码 HEAD：`68cf12185f951060689474e8d523bd8f9cdd8a00`（后续仅文档提交，最新 head 见 PR #3）
5. 修改文件清单（相对 `89a11ea`）：

| 状态 | 文件 | 说明 |
|---|---|---|
| A | `app/src/main/java/com/lingmou/aicamera/camera/PreviewTransform.kt` | 纯 Kotlin 仿射矩阵、预览方向/镜像/裁剪缩放/TextureView 矩阵、触摸逆变换 |
| M | `app/src/main/java/com/lingmou/aicamera/camera/CameraSizeSelector.kt` | 移除旧独立旋转映射，`TouchFocusMapper` 只接收统一变换后的缓冲坐标并生成对焦区域 |
| M | `app/src/main/java/com/lingmou/aicamera/camera/CameraEngine.kt` | 增加 `updateDisplayRotation`、`updatePreviewViewport` |
| M | `app/src/main/java/com/lingmou/aicamera/camera/Camera2Engine.kt` | 触摸对焦改用与预览同一套变换的逆变换；显示旋转/视口同步；JPEG 方向复用同一旋转规则 |
| M | `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraPreview.kt` | 实际调用 `TextureView.setTransform()`，在 Surface 创建/尺寸变化/参数或屏幕方向变化时更新 |
| M | `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraScreen.kt` | 预览改为全屏容器由矩阵裁剪；注册 DisplayListener 同步屏幕方向；传递预览视口尺寸 |
| M | `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraViewModel.kt` | 保存/同步 `displayRotationDegrees` 与预览视口尺寸 |
| M | `app/src/main/java/com/lingmou/aicamera/media/PhotoSaver.kt` | 抽象 `MediaStoreGateway`；校验 `updatePending` 返回值；发布失败清理 Pending 记录并保留原始/清理异常 |
| M | `app/src/main/java/com/lingmou/aicamera/camera/PhysicalRoute.kt` | 新增 `attempted`、`failureStage`、`failureType`、`explicitUnsupported` 与 `PhysicalRouteEvidence` |
| M | `app/src/main/java/com/lingmou/aicamera/camera/PhysicalRouteTester.kt` | 仅明确 API 不支持异常判 `unsupported`；普通 `onConfigureFailed`/打开失败/超时/捕获失败判 `failed`；保留失败阶段/类型/消息 |
| A | `app/src/test/java/com/lingmou/aicamera/camera/PreviewTransformTest.kt` | 预览变换与触摸正逆向测试 11 条 |
| M | `app/src/test/java/com/lingmou/aicamera/camera/TouchFocusMapperTest.kt` | 改为缓冲坐标到 sensor 坐标/边界/无效输入测试 5 条 |
| M | `app/src/test/java/com/lingmou/aicamera/camera/PhysicalRouteTest.kt` | 路由状态分类与报告字段测试 7 条 |
| A | `app/src/test/java/com/lingmou/aicamera/media/PhotoSaverTest.kt` | MediaStore 发布校验与清理失败测试 10 条 |
| M | `app/src/androidTest/java/com/lingmou/aicamera/CameraUiTest.kt` | 适配新 `PhysicalRouteResult` 字段（仅编译，未执行） |
| M | `docs/reports/P3-CAMERA2-ENGINE-001-delivery-report.md` | 本修复记录 |

未修改 `main`、P2 分支/PR #2、Gradle/Kotlin/AGP/依赖、Manifest 权限、CI 工作流；未重构 Camera2 引擎主体结构。

### 7.2 F-P3-01 修复说明及测试结果（TextureView 预览变换矩阵）

- 新增纯 Kotlin `PreviewTransformCalculator` / `PreviewTransform` / `AffineMatrix`：
  - `relativeRotationDegrees`：后摄 `sensorOrientation - displayRotation`，前摄 `sensorOrientation + displayRotation`，归一化 0/90/180/270。
  - 按旋转后 buffer 尺寸与 view 尺寸计算 `scale = max(viewW/orientedW, viewH/orientedH)`（等比 center-crop），生成包含旋转、前摄水平镜像、缩放、居中平移的 `bufferToView` 仿射矩阵及逆矩阵 `viewToBuffer`。
  - 生成供 `TextureView.setTransform` 使用的 `textureViewMatrix`（把 buffer 像素直接映射与默认拉伸视图空间组合），并在单测中验证其与正向映射一致。
- `CameraPreview` 在 `onSurfaceTextureAvailable`、`onSurfaceTextureSizeChanged`、`onSizeChanged`、参数变化（摄像头切换/旋转/前后摄）与 `AndroidView.update` 时调用 `setTransform` 更新矩阵。
- `CameraScreen` 通过 `DisplayManager.DisplayListener` 监听真实屏幕方向并同步到 ViewModel/引擎与预览组件；预览区域改为全屏容器，由矩阵完成裁剪和缩放，不再靠容器宽高比代替 Camera2 变换。
- 触摸对焦：UI 点击坐标 → `CameraPreview` 上报的实际视口像素 → 引擎使用**同一** `PreviewTransformCalculator` 计算出的 `viewToBuffer` 逆变换 → `TouchFocusMapper.bufferPointToSensor` 映射到 sensor active array → `focusRect` → `MeteringRectangle`。移除了旧独立旋转/镜像映射函数，避免两套变换不一致。
- 测试结果：`PreviewTransformTest` **11/11 通过**，覆盖后摄 0/90/180/270、前摄各方向镜像、横竖屏 display rotation、16:9/4:3/竖屏长画幅裁剪缩放、TextureView 矩阵一致性、触摸正向/逆向与 sensor 往返、边界坐标、无效尺寸与无效 active array；`TouchFocusMapperTest` 5/5 通过（缓冲坐标映射、越界 clamp、NaN/非法尺寸、focusRect 边界）。
- 说明：真实设备上的预览方向/镜像/对焦落点仍需 vivo X300 Pro 实测，见第 7.6 节；本修复仅提供软件与单测证据。

### 7.3 F-P3-02 修复说明及测试结果（MediaStore 发布结果检查）

- `PhotoSaver` 重构为依赖 `MediaStoreGateway`（生产实现 `ContentResolverMediaStoreGateway`，测试使用 FakeGateway），`saveToGallery` 流程：
  1. insert 返回 null 直接抛 `IOException`，不写入/发布/删除；
  2. 写入 JPEG 后调用 `gateway.updatePending(uri, false)` 检查返回值，**`<= 0` 视为发布失败**并抛 `IOException("MediaStore publish failed...")`；
  3. 任一步骤失败（写入、发布返回 0、发布抛异常、非 IO 异常）都在 catch 中删除本次 Pending 记录；
  4. 删除失败时把清理异常 `addSuppressed` 到原始异常，再抛出原始异常（非 IO 异常包装为 IOException 并保留 cause 与清理 suppressed）；
  5. 只有发布成功（update > 0）才返回 `SavedPhoto`。
- 测试结果：`PhotoSaverTest` **10/10 通过**，覆盖插入成功/写入成功/发布成功、插入返回 null、输出流打开失败、写入失败、发布返回 0、发布抛 IOException、非 IO 发布异常包装、发布失败后的 Pending 记录清理、清理失败时保留原始异常并记录 suppressed 清理异常、连续保存文件名唯一。

### 7.4 F-P3-03 修复说明及测试结果（物理路由失败分类）

- `PhysicalRouteEvidence` / `PhysicalRouteDecider.decide` 新规则：
  - `attempted=false` → `not_tested`（初始状态，未执行不得标记成功）；
  - `sessionConfigured && previewFrameObserved && jpegCaptured && jpegSaved && physicalResultPresent && error为空` → `success`；
  - 仅 `explicitUnsupported=true`（`IllegalArgumentException` / `UnsupportedOperationException` 来自 `OutputConfiguration.setPhysicalCameraId` 或 `createCaptureSession` 等明确 API 参数/操作不支持）→ `unsupported`；
  - 其他所有失败（`onConfigureFailed`、CameraDevice 打开失败/断连/onError、Session/预览/拍照/保存失败、各类超时、取消、未知原因）→ `failed`。
- `PhysicalRouteTester` 保留 `failureStage`（`open` / `output_configuration` / `session_create` / `session_configure` / `preview` / `capture` / `save` / `timeout` / `cancelled` / `validation`）、`failureType`（异常类名、`SessionConfigureFailed`、`CaptureFailed`、`Timeout`、`CameraDeviceError` 等）与原始 `error` 消息；JSON 报告与摘要同步输出这些字段。
- 未把任何未测试物理 ID 标记为 `success`；引擎对未声明物理 ID 的校验结果为 `unsupported`（`failureStage=validation`、`failureType=PhysicalCameraIdNotDeclared`）。
- 测试结果：`PhysicalRouteTest` **7/7 通过**，覆盖明确不支持异常→UNSUPPORTED、普通 Session 配置失败→FAILED、CameraDevice 打开失败→FAILED、路由超时→FAILED、证据完整→SUCCESS、缺失任一证据→FAILED、未执行→NOT_TESTED、摘要/JSON 保留失败阶段/类型/原始消息与转义。

### 7.5 新增/修改测试清单与本地验证

- 新增测试：`PreviewTransformTest` 11 条、`PhotoSaverTest` 10 条；更新：`PhysicalRouteTest` 7 条、`TouchFocusMapperTest` 5 条；`CameraUiTest` 适配新字段（仪器测试）。
- 全量 JVM 单测 **71/71 通过**：CameraAfTracker 10、CameraCatalog 6、CameraControlMath 5、CameraSizeSelector 6、CameraStateMachine 6、PhysicalRoute 7、PreviewTransform 11、ResourceRaceGuard 4、TouchFocusMapper 5、PhotoSaver 10、ProjectIdentity 1；0 失败 / 0 跳过 / 0 错误。
- 执行命令：

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest   --continue --stacktrace --no-daemon
git diff --check
```

结果：Gradle exit 0（80 actionable tasks）；`git diff --check` exit 0；本地 Lint `0 errors, 3 warnings`（3 条 `ui-test-manifest 1.7.5 → 1.7.6` 的既有依赖更新提示，无新增严重错误）；CI Lint `0 errors, 28 warnings`。
Debug APK 与 AndroidTest APK 均构建成功；AndroidTest 仅编译，未执行 `connectedDebugAndroidTest`。

### 7.6 CI、APK 与真机状态

代码提交 `68cf121` 的 CI：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52919765653` | success |
| Android CI | push | `52919763939` | success |
| Secret Scan | pull_request | `52919765631` | success |
| Secret Scan | push | `52919760851` | success |

产物（PR run `52919765653`）：

| Artifact | ID | 压缩包大小 | 到期（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-debug-apks` | `18311531384` | 9,379,665 字节 | 2027-01-14 07:00:22 | `app-debug.apk`、`app-debug-androidTest.apk` |
| `test-lint-reports` | `18311675965` | 55,502 字节 | 2027-01-14 07:00:24 | JVM 单测报告、Lint 报告 |

- 下载：`gh run download 52919765653 -n lingmou-debug-apks`，或 https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52919765653 Artifacts
- **当前有效 Debug APK**：`app-debug.apk` **24,570,236 字节**，SHA-256 **`830588d0fe4c3a799a5af93a6d99193dc0d18c9a362127f67e5183a54311f534`**
- `app-debug-androidTest.apk`：2,156,076 字节，SHA-256 `4328a6f39ffd202df97f2b572c75509ea78a9417c5223eb4b1ca087bdfaa56b8`
- `lingmou-debug-apks` zip SHA-256：`1de9ef04430ea65f894260a2b30d87c5dee667541419f98bc87bd838b9167168`
- `test-lint-reports` zip SHA-256：`6354e599f41a612d2d24ddaffe47decc0b66d227553292e8068beceb69b4ef6b`
- `aapt2`：包名 `com.lingmou.aicamera`、权限仅 `CAMERA`（无 INTERNET/存储权限）；版本/应用名未变

**真机测试状态（全部 NOT_TESTED）**：

| 项目 | 状态 |
|---|---|
| 后置预览方向 | NOT_TESTED |
| 前置预览方向与镜像 | NOT_TESTED |
| 触摸对焦实际落点 | NOT_TESTED |
| 横竖屏切换预览 | NOT_TESTED |
| JPEG 拍摄与系统图库可见性 | NOT_TESTED |
| 保存失败时的错误反馈 | NOT_TESTED |
| 物理摄像头 ID 2 / 3 / 4 实际路由 | NOT_TESTED |

`connectedDebugAndroidTest` 未执行；真机 R01～R17 仍未执行。不得将 AndroidTest 编译成功或 CI 通过视为真机验收通过。

### 7.7 边界、状态与未解决问题

- `main` 未修改（仍为 `dacaeb1b11b67cd845f216f793a02aa9b20a23be`）；P2 分支与 PR #2 未改动（head 仍为 `a12084cda7e1423960f7a3e77b8c660705e17fea`，open）；未创建替代分支；未合并 PR #3。
- PR #3 状态：**open、未合并**（修复提交后 CI 与最新文档提交 CI 全部成功，详见 PR 评论）。
- 三个审计问题在代码、测试与报告层面均已处理，当前未发现未解决代码项；真机效果需后续实机验证。
- 建议改进项（物理路由报告 SAF/分享导出）本次未实现，仍属非阻塞后续项；未引入额外权限或依赖。
- 未开始 P4，未引入 CameraX/隐藏 API/厂商私有接口，未伪造任何物理摄像头成功结果。

---

## 8. P3-DEVICE-FIX-001 真机预览方向、比例与诊断 UI 修复（当前有效版本）

### 8.1 基线核对与根因

- 执行前核对：分支 `feat/p3-camera2-engine`，HEAD `e183e7be6342f038fa5cef03a24370e04c8a5ee0`，`origin/main = dacaeb1b11b67cd845f216f793a02aa9b20a23be`，PR #3 open/未合并，PR #2 open/未合并，工作区干净；与任务书一致。
- **真机症状**：vivo X300 Pro 竖屏预览横向显示、比例压缩/拉伸；普通拍摄界面出现物理摄像头路由诊断面板与开发字段。
- **根因（F-01/F-02）**：Android Camera2 在 TextureView 上会先按 `SENSOR_ORIENTATION` 将输出缓冲区旋转到设备自然方向（平台已完成传感器方向旋转），应用只需再补偿 `Display Rotation`。P3-AUDIT-FIX-001 的矩阵把 `SENSOR_ORIENTATION` 再次叠加到平台已对齐的内容上，形成双重旋转，导致竖屏横向/拉伸；同时 `textureViewMatrix` 用原始 buffer 尺寸而非平台对齐后的 source 尺寸推导，矩阵与实际显示映射不一致。
- **根因（F-04）**：诊断按钮与 `PhysicalRoutePanel` 直接放在普通拍摄界面底部，且物理路由结果通过全局 `message` 显示在普通拍摄状态栏。

### 8.2 修改文件清单（相对 e183e7b）

| 状态 | 文件 | 说明 |
|---|---|---|
| M | `app/src/main/java/com/lingmou/aicamera/camera/PreviewTransform.kt` | 按平台语义重写：source 尺寸（sensor 90/270 交换）、display 补偿=`-displayRotation`、前摄镜像、等比 Center Crop、buffer↔source↔view 双向矩阵、TextureView 矩阵与触摸逆变换 |
| M | `app/src/main/java/com/lingmou/aicamera/camera/Camera2Engine.kt` | 触摸对焦继续使用统一逆变换；移除会显示在普通拍摄界面的物理路由诊断消息 |
| M | `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraScreen.kt` | 移除“诊断”按钮、物理路由面板、普通界面的 camera ID 显示；改为长按应用标题打开独立诊断页；保留预览/EV/变焦/切换/快门/状态反馈 |
| M | `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraViewModel.kt` | 物理路由测试不再向普通拍摄状态写入诊断消息，仍维护诊断状态供独立诊断页使用 |
| A | `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraDiagnostics.kt` | 独立开发诊断页：物理 ID/路由结果/失败阶段/测试按钮/返回；仅在此展示 session/preview/jpeg/saved/physicalResult 等诊断字段 |
| M | `app/src/test/java/com/lingmou/aicamera/camera/PreviewTransformTest.kt` | 重写为 16 条新语义测试：0/90/180/270、前后摄镜像、16:9/4:3、TextureView 矩阵一致性、触摸正逆向、切换、边界、无效输入 |
| M | `app/src/androidTest/java/com/lingmou/aicamera/CameraUiTest.kt` | 新增普通界面不显示诊断面板/字段、长按标题进入诊断、诊断页仍可执行测试、空状态等 UI 测试（仅编译，未执行） |
| M | `README.md` | 更新预览变换说明与长按标题进入诊断页入口 |
| M | `docs/reports/P3-CAMERA2-ENGINE-001-delivery-report.md` | 本节记录 |

未修改 `CameraScreen` 之外的架构主体、`Camera2Engine` 生命周期/状态机/拍照/AF 主体、Manifest 权限、Gradle/依赖版本、`main`、P2/PR #2、CI 工作流；未引入 CameraX/隐藏 API/P4 功能。

### 8.3 F-01/F-02/F-03 实现说明

- **平台对齐 + Display 补偿模型**：
  - `sourceWidth × sourceHeight`：`sensorOrientation ∈ {90,270}` 时交换为 `bufferHeight × bufferWidth`（平台已将缓冲对齐自然方向），`0/180` 时不交换。
  - `displayCompensationDegrees = normalize(-displayRotationDegrees)`（display 90 → 270 = 逆时针 90°），只对平台对齐后的 source 应用；竖屏自然方向 display 0 时该旋转为 0，TextureView 矩阵退化为等比缩放/居中裁剪（尺寸匹配时为 identity），不再重复叠加传感器旋转。
  - 前摄镜像在显示空间（旋转、缩放后）沿视口垂直中轴水平翻转，不依赖旋转方向。
  - `scale = max(viewW/orientedW, viewH/orientedH)`（oriented 为 source 经 display 补偿后的宽高），统一缩放、**Center Crop**、无任何非等比拉伸；16:9、4:3 等不同 buffer/视口比例均由同一公式处理。
  - `textureViewMatrix = defaultStretch⁻¹ ∘ sourceToView`，其中 defaultStretch 为平台 source 默认拉伸填满视图的映射；`CameraPreview` 将该矩阵传入 `TextureView.setTransform()`。
  - 触摸映射：`viewToBuffer = bufferToSource⁻¹ ∘ sourceToView⁻¹`，把点击视口像素逆变换到原始 sensor buffer，再映射到 active array；与 `CameraPreview` 显示使用同一 `PreviewTransformCalculator.compute`。
  - `CameraPreview` 在 Surface 创建、`onSurfaceTextureSizeChanged`、Compose 尺寸变化、相机切换（sensor/frontFacing 参数变化）、屏幕方向变化（`DisplayListener` → 状态/参数变化）与 `AndroidView.update` 时更新矩阵；`Camera2Engine` 同步接收 display rotation 与预览视口尺寸，AF 触摸最终使用同一变换。
  - JPEG 尺寸选择与 JPEG 方向计算未通过修改拍照尺寸来规避预览问题；`computeJpegOrientation` 保留原有方向公式。
- **测试结果**：`PreviewTransformTest` **16/16 通过**，覆盖后摄 0/90/180/270（含自然竖屏 identity 断言）、前摄各方向镜像、16:9/4:3 与横竖视口 Center Crop/等比缩放、TextureView 矩阵与 sourceToView 一致性、buffer↔view↔sensor 正逆向、竖屏点击角落映射、前摄镜像逆映射、方向切换重算与一致性、边界与无效尺寸；`TouchFocusMapperTest` 5/5 通过。

### 8.4 F-04/F-05 实现说明与 UI 测试

- 普通拍摄界面只保留：实时预览、曝光补偿、变焦、前后摄切换、快门、必要的拍摄状态/错误反馈；移除了“诊断”按钮、物理路由面板、物理 ID/物理字段、普通界面 camera ID 展示，以及物理路由测试状态写入普通消息栏的路径。
- 独立开发诊断入口：普通拍摄界面**长按左上角“灵眸相机”标题区域**打开全屏 `CameraDiagnosticsScreen`（不占用普通拍摄控件）；诊断页显示逻辑相机 ID、物理 ID 列表、结果字段（session/preview/jpeg/saved/physicalResult/stage/type/error）与逐 ID“测试”按钮、返回拍摄按钮；物理路由测试底层能力保持不变（`PhysicalRouteTester` 未删除）。
- UI 测试（仅编译，`connectedDebugAndroidTest` 未执行）：
  - `previewingStateShowsPreviewAndCameraControlsWithoutDiagnostics`：断言普通拍摄界面存在预览/快门/切换/变焦/EV，且不存在 `physical-route-panel`、`physical-route-test-*`、诊断文字、`physicalResult`/`session` 字段与 camera ID 文本。
  - `longPressOnAppTitleOpensIsolatedDiagnosticsEntry`：长按标题触发独立诊断入口。
  - `diagnosticsScreenDisplaysRouteDetailsAndRunsTests`、`diagnosticsScreenEmptyStateAndTestingIndicator`：诊断页展示路由字段、可触发测试、返回与空状态提示。

### 8.5 本地验证与 CI

- 执行：
  ```bash
  ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest \
    --continue --stacktrace --no-daemon
  git diff --check
  ```
  结果：exit 0（80 actionable tasks）；`git diff --check` exit 0。
- JVM 单测 **76/76 通过**：PreviewTransform 16、PhotoSaver 10、CameraAfTracker 10、CameraCatalog 6、CameraControlMath 5、CameraSizeSelector 6、CameraStateMachine 6、PhysicalRoute 7、ResourceRaceGuard 4、TouchFocusMapper 5、ProjectIdentity 1；0 失败 / 0 跳过。
- Lint：本地 `0 errors, 3 warnings`（3 条 `ui-test-manifest 1.7.5 → 1.7.6` 既有依赖提示）；CI `0 errors, 28 warnings`；无新增严重错误。
- AndroidTest 源码（`MainActivityTest` 1 条 + `CameraUiTest` 10 条）随 `assembleDebugAndroidTest` 编译成功；**未执行 `connectedDebugAndroidTest`，不得视为 UI 真机测试通过**。
- 代码提交 `c9c4b96` 的 CI：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52925810095` | success |
| Android CI | push | `52925804248` | success |
| Secret Scan | pull_request | `52925810108` | success |
| Secret Scan | push | `52925804138` | success |

- 产物（run `52925810095`）：

| Artifact | ID | 压缩包大小 | 到期（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-debug-apks` | `18312913505` | 9,392,463 字节 | 2027-01-14 07:47:03 | `app-debug.apk`、`app-debug-androidTest.apk` |
| `test-lint-reports` | `18313677174` | 55,964 字节 | 2027-01-14 07:47:05 | JVM 测试报告、Lint 报告 |

- 下载：`gh run download 52925810095 -n lingmou-debug-apks`
- **当前有效 Debug APK**：`app-debug.apk` **24,586,620 字节**，SHA-256 **`5af2e7f6e62b229b0b1d9a3293c29963c2a0f78d7f0626c27bd0b690d41a06cb`**
- `app-debug-androidTest.apk`：2,163,736 字节，SHA-256 `e8f0e52c9f026226c99062e221bb84723eb7c6737daf9e92ffae80130140094b`
- `lingmou-debug-apks` zip SHA-256：`acd38dbd8a1e6d9e8c908e75749be42f1420337c6319c24974ebdf6df985c98a`
- `test-lint-reports` zip SHA-256：`0eb3cabb9f3c14d7e76accc6b26169ff0b159b371b66da0f600cfafd23c7bf61`
- `aapt2`：包名 `com.lingmou.aicamera`，权限仅 `CAMERA`（无 INTERNET/存储权限）

### 8.6 vivo X300 Pro 真机验收状态（本次全部未执行）

**编码 AI 未连接 vivo X300 Pro，以下 R01～R12 对本修复版本均为 `NOT_TESTED`，无真机截图/证据；不得宣称预览方向/比例问题已在真机解决。**

| 编号 | 测试项目 | 状态 | 验收要求 |
|---|---|---|---|
| R01 | 竖屏后摄预览方向 | NOT_TESTED | 预览方向正确 |
| R02 | 竖屏无非等比拉伸 | NOT_TESTED | 圆形/文字不变形 |
| R03 | 主体比例正常 | NOT_TESTED | 画面主体比例正常 |
| R04 | 横屏预览方向 | NOT_TESTED | 横屏方向正确 |
| R05 | 横屏恢复竖屏 | NOT_TESTED | 恢复正常 |
| R06 | 前摄方向与镜像 | NOT_TESTED | 前置方向/镜像正常 |
| R07 | 触摸对焦位置 | NOT_TESTED | 对焦框/焦点落点一致 |
| R08 | 切换镜头后预览 | NOT_TESTED | 前后摄切换预览正常 |
| R09 | JPEG 方向 | NOT_TESTED | 拍摄结果方向正确 |
| R10 | JPEG 比例与分辨率 | NOT_TESTED | 比例/分辨率正确 |
| R11 | 普通界面无诊断面板 | NOT_TESTED（仅编译 UI 测试） | 不显示物理路由面板/字段 |
| R12 | 独立诊断入口可测试 | NOT_TESTED（仅编译 UI 测试） | 长按标题进入诊断页并执行物理路由测试 |

- 需用户安装新 APK（SHA-256 `5af2e7f6…`）实测并附截图证据；`connectedDebugAndroidTest` 未执行。
- 真机未验证前，P3-Core/P3-MultiCamera 仍不能标记验收通过；只能标记为“待主管 AI 审计 + 待真机复测”。

### 8.7 状态与边界

- `main` 未修改（`dacaeb1…`）；P2 分支与 PR #2 未修改（head `a12084c…`，open）；PR #3 保持 open、未合并。
- 未引入 CameraX、隐藏 API、厂商私有标签或 P4 功能；未改 Manifest 权限与依赖版本。
- 当前无已知未解决代码问题；真机验证与独立审计仍待完成；建议项（物理路由报告 SAF/分享导出）仍未实现。

---

## 9. P3-DEVICE-FIX-002 前摄方向与触摸对焦坐标专项审计修复（当前有效版本）

### 9.1 基线核对

- 分支：`feat/p3-camera2-engine`；修复前 HEAD：`b6160333a5dcfdf65495d7580eaa1ea002f41905`（与任务书基线一致）；工作区干净。
- `origin/main = dacaeb1b11b67cd845f216f793a02aa9b20a23be` 未改动；P2 分支 `feat/p2-x300-capability-probe` 与 PR #2 未改动（head `a12084cda7e1423960f7a3e77b8c660705e17fea`，open/未合并）；PR #3 保持 open、未合并。
- 修复代码提交：`e8cc43fc34e84fdd8ab7b90f7bc58939e5d1f881`（`fix(p3): model platform front mirror once and align touch inverse mapping`），父提交 `b616033`。

### 9.2 Android 官方 API 规则与数学推导

**官方规则**

1. `CameraCharacteristics.SENSOR_ORIENTATION`：`Clockwise angle through which the output image needs to be rotated to be upright on the device screen in its native orientation`（AOSP `CameraCharacteristics.java`），单位为顺时针度数（0/90/180/270），对前摄与后摄是同一顺时针定义。
2. Camera2 + TextureView：官方 Camera preview 文档明确 “`TextureView` rotates the sensor image buffer based on sensor orientation but does not handle device rotation or preview scaling”。即平台（Surface/SurfaceTexture transform）把原始 buffer 按 sensor orientation 旋转到设备自然方向，称为 **source**；sensor 为 90/270 时 source 宽高与 buffer 交换。
3. 前摄镜像：`OutputConfiguration` 默认 `MIRROR_MODE_AUTO`。官方文档：“If this function is not called, the mirroring mode for this output is MIRROR_MODE_AUTO, with which the camera API will mirror the output images horizontally for front facing camera… It works automatically for SurfaceView and TextureView outputs. For manual use of SurfaceTexture, it is reflected in the value of SurfaceTexture.getTransformMatrix(). For other end points, such as ImageReader… the mirror mode has no effect.”
   - 因此平台的相机变换对前摄为：先按 sensor orientation 顺时针旋转到自然方向，再在自然方向做水平镜像（CameraX `PreviewTransformation` 注释：“The camera transform rotates the buffer to the device natural orientation and then flips it horizontally if the stream is mirrored”）。
   - 镜像已由平台完成，应用若再镜像一次会形成双重镜像（预览变成未镜像），并使触摸逆变换与实际显示不一致。
4. 应用仅需补偿 Display Rotation：官方 Camera orientation 文档：“rotate the output buffers by displayRotation counterclockwise”（后摄）；前摄因镜像已在 source 内，按屏幕方向旋转的最终效果同样是补偿 `-displayRotation`（CameraX `getRemainingRotationDegrees`：前摄镜像流与后摄在带有相机变换时剩余旋转均为 `-degrees`）。应用再按 view 与 source 尺寸做等比 Center Crop 缩放。
5. JPEG：`ImageReader` 输出不受 `MIRROR_MODE_AUTO` 影响（官方文档明确），JPEG 方向仍由 `JPEG_ORIENTATION` 计算（后摄 `sensor - display`、前摄 `sensor + display`），本次未改动。

**坐标推导（buffer → source → view）**

令 buffer 尺寸 `W×H`（传感器方向），sensor 为 `s`，display 为 `d`，source 尺寸 `S_w×S_h`（`s=90/270` 时 `S_w=H, S_h=W`，否则 `S_w=W, S_h=H`）：

- 平台旋转 `R_s`（顺时针 s）：
  - `s=90`：`R(x,y) = (H − y, x)`
  - `s=270`：`R(x,y) = (y, W − x)`
  - `s=0/180` 对应恒等/中心 180°。
- 前摄平台水平镜像（自然方向、旋转之后）：`P_front(x,y) = R_s(x,y)` 再 `u → S_w − u`；后摄 `P_back = R_s`。
- 应用显示补偿（逆时针 d，即屏幕坐标旋转 `-d`，以 source 尺寸 `S_w×S_h` 表示）：`d=0: (u,v)`；`d=90: (v, S_w − u)`；`d=180: (S_w − u, S_h − v)`；`d=270: (S_h − v, u)`；再乘统一缩放 `scale = max(viewW/orientedW, viewH/orientedH)` 并居中平移（Center Crop）。例如 source 1080×1920 时 `d=90: (v, 1080 − u)`、`d=270: (1920 − v, u)`。
- 触摸逆变换：`view → source`（应用变换的逆）→ `buffer = P⁻¹(source)`（前摄必须包含平台水平镜像的逆）→ 归一化映射到 `SENSOR_INFO_ACTIVE_ARRAY_SIZE`，即 `viewToSensor`。

**原实现问题**

- 旧 `PreviewTransformCalculator` 在 `sourceToView` 中对前摄又做了一次 `mirror = -1`，但 `source` 已由平台镜像：前摄预览被双重镜像，显示为未镜像画面；`viewToBuffer` 的逆变换也多做了一次应用镜像而缺少平台镜像，导致前摄点击位置与画面内容横向错位。
- 修正后：前摄镜像只存在于 `bufferToSource`（自然方向、平台变换之一部分）；`sourceToView` 与后摄完全一致（无镜像）；`viewToBuffer = bufferToSource⁻¹ ∘ sourceToView⁻¹` 自动包含平台镜像的逆，预览与触摸使用同一变换。

### 9.3 修改文件清单（相对 b616033）

| 状态 | 文件 | 说明 |
|---|---|---|
| M | `app/src/main/java/com/lingmou/aicamera/camera/PreviewTransform.kt` | `relativeRotationDegrees` 去掉未使用的前摄参数并明确注释；`bufferToSourceMatrix` 增加 `frontFacing` 并在自然方向 post-compose 水平镜像；`sourceToView` 移除应用侧镜像；文档说明平台 `MIRROR_MODE_AUTO` 语义 |
| M | `app/src/main/java/com/lingmou/aicamera/camera/Camera2Engine.kt` | 预览 `OutputConfiguration` 在 API 33+ 显式 `setMirrorMode(MIRROR_MODE_AUTO)`（API 30–32 默认即 AUTO）；`focusAt` 注释说明逆变换包含平台前摄镜像；未改其他引擎逻辑 |
| M | `app/src/test/java/com/lingmou/aicamera/camera/PreviewTransformTest.kt` | 重写为 21 条独立预期坐标测试（详见 9.5） |
| M | `README.md` | 更新预览变换说明：前摄镜像由平台 `MIRROR_MODE_AUTO` 完成，应用不重复镜像 |

未修改：`app` 其他源码/资源、`applicationId`、Gradle/Kotlin/AGP/依赖版本、Manifest 权限、CI 工作流、`main`、P2 分支/PR #2。未引入 CameraX、隐藏 API、厂商私有标签或 P4 功能。

### 9.4 前后摄矩阵对比（关键结论）

| 项目 | 后摄 | 前摄 |
|---|---|---|
| 平台传感器对齐 | `R_s`（顺时针 s） | 同左 |
| 平台自然方向镜像 | 无 | `x → S_w − x`（`MIRROR_MODE_AUTO`，TextureView 自动应用） |
| 应用 `sourceToView` | `R(-d)` + 等比 Center Crop | **与后摄相同**（无应用镜像） |
| 应用 `textureViewMatrix` | `sourceToView ∘ defaultStretch` | 与同 sensor/display 的后摄完全相同 |
| `bufferToSource` | `R_s` | `M_x ∘ R_s` |
| 触摸逆变换 | `R_s⁻¹ ∘ viewToSource` | `R_s⁻¹ ∘ M_x ∘ viewToSource` |

同一竖屏视口（buffer 1920×1080，view 1080×1920，sensor 后摄 90 / 前摄 270）同一点击 `view(270,480)` 的独立预期：

| 相机 | 预期 buffer 坐标 | 预期 sensor（active 1920×1080） |
|---|---|---|
| 后摄 | `(480, 810)` | `(479, 809)`（按公式 `round(.25*1919), round(.75*1079)`） |
| 前摄 | `(1440, 810)` | `(1439, 809)` |

（前摄镜像在 buffer 坐标中体现为 `x` 方向的对称；左右对称点击在 sensor 上呈镜像对称。）

### 9.5 独立预期坐标测试结果

`PreviewTransformTest` 21 条全部通过（0 失败/0 跳过/0 错误），均使用按 9.2 公式手工推导的预期坐标/矩阵角点，不通过调用生产代码互相校验：

1. `platformSourceDimensionsSwapForSensor90And270Only` — source 尺寸交换规则。
2. `displayCompensationIsCounterClockwiseDisplayRotation` — `-displayRotation` 归一化。
3. `relativeRotationIsSensorMinusDisplayWithoutExtraFrontRotation` — 前后摄相对旋转。
4. `backCameraViewToBufferMatchesHandDerivedCoordinatesForAllDisplayRotations` — 后摄 0/90/180/270 独立预期 view→buffer（含中心与偏心点）。
5. `backCameraPortraitCornersMapToHandDerivedBufferCorners` — 后摄四角与 source 无旋转断言。
6. `frontCameraViewToBufferMatchesHandDerivedCoordinatesForAllDisplayRotations` — 前摄 0/90/180/270 独立预期 view→buffer。
7. `frontCameraViewCornersMapToHandDerivedBufferCornersForAllRotations` — 前摄 4 个方向四角独立预期 buffer 角点。
8. `frontPlatformMirrorIsSeparatedFromRotationAndAppDoesNotMirrorAgain` — 同 sensor 前后摄 `sourceToView`/`textureViewMatrix` 相等、`bufferToSource` 相差自然方向水平镜像。
9. `frontAndBackWithTypicalSensorsUseDifferentBufferMappingsAtSameTap` — 典型后摄 90/前摄 270 同一点击映射差异。
10. `frontTouchFocusCornersAndCenterMapToIndependentExpectedSensorCoordinates` — 前摄中心、四角、偏心点精确 sensor 坐标（中心 `(960,540)`、四角 `(1919,1079)/(1919,0)/(0,1079)/(0,0)`、偏心 `(1439,809)`）。
11. `frontLeftAndRightSymmetricTouchesMapToMirrorSymmetricSensorCoordinates` — 前摄竖屏左右对称点击 `(1619,979)/(1619,100)`，横屏 `(1819,400)/(100,400)`；后摄横屏同点不镜像 `(100,400)`。
12. `forwardAndInverseMappingsAgreeForFrontAndBackAcrossRotations` — 前后摄 × 4 方向正逆向一致与 active array 边界。
13. `textureViewMatrixHasHandDerivedCornerMappingForPortraitLandscapeAndFront` — TextureView 矩阵角点独立预期（竖屏 identity、横屏旋转、前摄矩阵与同参数后摄一致）。
14. `displayRotationChangeUpdatesMappingAndCameraSwitchDoesNotReuseOldTransform` — 旋转变化矩阵更新、切换前后摄旧矩阵不复用。
15. `sixteenByNinePreviewCenterCropsUniformlyWithIndependentTouchCoordinates` — 16:9 前后摄独立预期（含前摄镜像）。
16. `fourByThreePreviewCenterCropsUniformlyWithIndependentTouchCoordinates` — 4:3 前后摄独立预期。
17. `matchingAspectLandscapeViewportHasNoStretchAcrossRotations` — 等比 Center Crop。
18. `sensorZeroNaturalLandscapeDeviceKeepsSourceUnswapped` — sensor 0 自然横屏。
19. `textureViewMatrixMatchesSharedSourceToViewMapping` — 矩阵与 `sourceToView` 一致性（补充）。
20. `touchMappingIsExactInverseOfDisplayTransform` — 正逆互逆与 active array 往返（补充）。
21. `boundaryAndInvalidInputsAreHandledSafely` — 越界 clamp、NaN、非法尺寸/active array。

全量 JVM 单测 **81/81 通过**：PreviewTransform 21、CameraAfTracker 10、CameraCatalog 6、CameraControlMath 5、CameraSizeSelector 6、CameraStateMachine 6、PhysicalRoute 7、ResourceRaceGuard 4、TouchFocusMapper 5、PhotoSaver 10、ProjectIdentity 1。

### 9.6 完整 Gradle 与 CI 结果

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest \
  --continue --stacktrace --no-daemon
git diff --check
```

- 本地：exit 0（80 actionable tasks）；`git diff --check` exit 0；JVM 单测 81/81；本地 Lint `0 errors, 3 warnings`（均为既有 `ui-test-manifest 1.7.5 → 1.7.6` 提示）；Debug APK 与 AndroidTest APK 构建成功。
- AndroidTest 源码（`MainActivityTest` 1 条 + `CameraUiTest` 10 条）随 `assembleDebugAndroidTest` **仅编译成功，未执行 `connectedDebugAndroidTest`**，不得视为 UI 真机测试通过。
- CI（代码提交 `e8cc43f`）：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52928292015` | success |
| Android CI | push | `52928287781` | success |
| Secret Scan | pull_request | `52928291911` | success |
| Secret Scan | push | `52928287769` | success |

CI 产物（PR run `52928292015`）：

| Artifact | ID | 压缩包大小 | 到期（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-debug-apks` | `18314308850` | 9,392,546 字节 | 2027-01-14 08:06:24 | `app-debug.apk`、`app-debug-androidTest.apk` |
| `test-lint-reports` | `18313898662` | 56,448 字节 | 2027-01-14 08:06:26 | JVM 测试 XML/HTML、Lint 报告 |

- 下载：`gh run download 52928292015 -n lingmou-debug-apks`；运行页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52928292015
- **当前有效 Debug APK**：`app-debug.apk` **24,586,620 字节**，SHA-256 **`7c8dd8f28a7d1f67c39f565a216abdd72f63fd4fa9c78b9d812f2346f01f18c3`**
- `app-debug-androidTest.apk`：2,163,736 字节，SHA-256 `b895779eee093a505cc50aad223871c780a694c5aba19ab28db4a0005afdfbd0`
- `lingmou-debug-apks` zip SHA-256：`4d517c744e3f357acca375a2263d54e8d76fa8cd78cf6bcf44f46df613be7cad`
- `test-lint-reports` zip SHA-256：`a86adeb62f6dc1a0c6d1b780c8a0d342d86c0ae8f2a0b35e52bba656b68c0ee3`
- CI Lint：`0 errors, 28 warnings`；CI 测试：81 条全部通过
- `aapt2`：包名 `com.lingmou.aicamera`、应用名“灵眸相机”、targetSdk 35、权限仅 `CAMERA`（无 INTERNET/存储权限）

### 9.7 vivo X300 Pro 真机测试报告

**编码 AI 未连接 vivo X300 Pro，本节全部为 `NOT_TESTED`，无真机截图/日志证据；不得宣称前摄方向或触摸对焦问题已在真机解决。**

| 编号 | 测试项目 | 状态 | 验收要求 |
|---|---|---|---|
| R01 | 后摄竖屏预览 | NOT_TESTED | 方向正确、比例正常 |
| R02 | 后摄横屏预览 | NOT_TESTED | 方向正确 |
| R03 | 前摄竖屏预览 | NOT_TESTED | 方向正确且为单次镜像（自拍镜像） |
| R04 | 前摄横屏预览 | NOT_TESTED | 方向正确且镜像方向正确 |
| R05 | 前摄镜像符合预期 | NOT_TESTED | 左右镜像、不重复翻转 |
| R06 | 前摄中心触摸对焦 | NOT_TESTED | 对焦框/结果位于画面中心目标 |
| R07 | 前摄左侧与右侧触摸对焦 | NOT_TESTED | 落点与画面内容左右一致 |
| R08 | 前摄四角触摸对焦 | NOT_TESTED | 四角落点与画面四角目标一致 |
| R09 | 前后摄切换后重新触摸对焦 | NOT_TESTED | 切换后映射立即更新、无旧矩阵复用 |

需安装当前有效 APK（SHA-256 `7c8dd8f2…`）实测并附截图/测试证据；真机验证前 P3-Core / P3-MultiCamera 均不能标记验收通过。

### 9.8 PR #3 更新记录与状态

- PR #3：https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/3 保持 **open、未合并**；本次修复提交 `e8cc43f` 已推送并在 PR 中交付；PR 描述与验证评论已同步更新（见 PR 页面）。
- 未修改 `main`（仍 `dacaeb1…`）、未修改 P2/PR #2；未合并 PR #3；交付状态：**待主管 AI 独立审计 + 待 vivo X300 Pro 真机复测**。
- 已否决的替代方案：在 API 33+ 使用 `setMirrorMode(MIRROR_MODE_NONE)` 关闭平台镜像并保留应用镜像。原因：minSdk 30–32 无公开接口关闭默认 AUTO 镜像，会导致不同 API 级别行为不一致；采用“平台镜像一次 + 应用不再镜像”的模型在 API 30+ 语义一致。
- 已知边界：本次只修复方向/镜像/坐标映射一致性；预览 buffer 与 sensor active array 的映射仍按归一化比例线性映射，未额外补偿数字变焦 `SCALER_CROP_REGION` 或非 full-array 预览裁剪的偏移（后续可在变焦/对焦模块统一处理）；真机效果待验证。

---

## 10. P3-DEVICE-FIX-003 前摄旋转方向与镜像坐标最终纠正（当前有效版本）

### 10.1 官方依据

1. **Android Camera preview 文档**：`Because camera image sensors output their data (an image buffer) in the sensor's natural orientation (landscape), the image buffer must be rotated the number of degrees specified by SENSOR_ORIENTATION for the camera preview to appear upright in the device's natural orientation. For front-facing cameras, the rotation is counterclockwise; for back-facing cameras, clockwise.`
2. **SENSOR_ORIENTATION**：`Clockwise angle through which the output image needs to be rotated to be upright...`，取值 0/90/180/270；前摄按预览文档规定取逆时针方向，即等价于顺时针 `360 − sensor`。
3. **TextureView**：`TextureView rotates the sensor image buffer based on sensor orientation but does not handle device rotation or preview scaling.` 平台已完成传感器方向对齐，应用不得再次执行传感器旋转。
4. **前摄镜像**：`OutputConfiguration` 默认 `MIRROR_MODE_AUTO`；官方文档说明 `camera API will mirror the output images horizontally for front facing camera`、`works automatically for SurfaceView and TextureView`、`for manual use of SurfaceTexture, it is reflected in ... SurfaceTexture.getTransformMatrix()`，且 `ImageReader ... mirror mode has no effect`。平台在自然方向完成一次水平镜像，应用不重复镜像；JPEG ImageReader 不受预览镜像影响。
5. **API 版本策略（F-04）**：`MIRROR_MODE_*` 与 `setMirrorMode` 为 API 33 新增公开接口。minSdk 30 下：
   - API 33+：显式调用 `previewOutput.setMirrorMode(OutputConfiguration.MIRROR_MODE_AUTO)`；
   - API 30–32：`OutputConfiguration` 无公开镜像接口；代码不调用、不使用隐藏 API/反射，保持平台默认前摄预览行为（`MIRROR_MODE_AUTO` 是该默认行为在 API 33 才开放覆盖的语义），应用不添加第二次镜像；
   - 两个分支共用同一预览/触摸模型；API 30–32 路径与所有真机表现仍标记为 **NOT_TESTED**，需真机确认。

### 10.2 前后摄矩阵推导

buffer 尺寸 `W×H`，sensor `s`，display `d`，source 尺寸 `S_w×S_h`（`s=90/270` 时 `S_w=H, S_h=W`，否则 `S_w=W, S_h=H`）。

**平台 buffer→source**

- 后摄：顺时针旋转 `s`：
  - `s=0`: `(x, y)`
  - `s=90`: `(H − y, x)`
  - `s=180`: `(W − x, H − y)`
  - `s=270`: `(y, W − x)`
- 前摄：先逆时针旋转 `s`（= 顺时针 `t = (360 − s) mod 360`），再在自然方向水平镜像 `x → S_w − x`：
  - `s=0`: 旋转 0 → `(W − x, y)`（仅镜像）
  - `s=90`: 逆时针 90 = 顺时针 270 `(y, W − x)` → 镜像 `(S_w − y, W − x)` = `(H − y, 1920 − x)`
  - `s=180`: 逆时针 180 = 顺时针 180 `(W − x, H − y)` → 镜像 `(x, H − y)`
  - `s=270`: 逆时针 270 = 顺时针 90 `(H − y, x)` → 镜像 `(S_w − (H − y), x)` = `(y, x)`（因 `S_w = H = 1080`）
- 关键：前摄 `s=270` 必须按“逆时针 270° = 顺时针 90°”后再镜像，得到 `(y, x)`；不得与后摄共用顺时针公式。支持 0/90/180/270 全部取值，无硬编码。

**应用 source→view**（前后摄完全相同）

- 逆时针旋转 `d`（屏幕坐标 `-d`），再乘统一缩放 `scale = max(viewW/orientedW, viewH/orientedH)` 并居中 Center Crop；`sourceToView` 与 `textureViewMatrix` 中**无镜像、无 sensor 旋转**。
- 示例 `d=0`: `(u,v)`；`d=90`: `(v, S_w − u)`；`d=180`: `(S_w − u, S_h − v)`；`d=270`: `(S_h − v, u)`。

**触摸逆变换**：`view → source`（应用显示变换的逆）→ `buffer = bufferToSource⁻¹`（前摄包含逆时针 sensor 旋转的逆与平台镜像的逆）→ `active array`。镜像只出现一次且与旋转分离。

### 10.3 修改文件清单（相对 5389147）

| 状态 | 文件 | 说明 |
|---|---|---|
| M | `app/src/main/java/com/lingmou/aicamera/camera/PreviewTransform.kt` | 新增 `clockwiseRotationMatrix` 辅助；`bufferToSourceMatrix` 按前后摄分别取顺时针/逆时针 sensor 旋转，前摄再镜像一次；`relativeRotationDegrees` 恢复前摄参数按 `-sensor − display` 计算；更新平台规则文档 |
| M | `app/src/main/java/com/lingmou/aicamera/camera/Camera2Engine.kt` | 仅补充 API 33+/30–32 镜像策略注释；保留 `Build.VERSION.SDK_INT >= TIRAMISU` 才调用 `setMirrorMode(MIRROR_MODE_AUTO)` 的直接守卫；无隐藏 API/反射，未改其他引擎逻辑 |
| M | `app/src/test/java/com/lingmou/aicamera/camera/PreviewTransformTest.kt` | 重写为 22 条测试：官方方向规则、独立参考实现穷举、硬编码锚点、镜像一次与前后摄差异 |
| M | `README.md` | 更新预览变换说明（后摄顺时针、前摄逆时针、平台镜像一次、API 版本策略） |

未修改 `applicationId`、Gradle/Kotlin/AGP/依赖、Manifest 权限、CI 工作流、`main`、P2/PR #2；未引入 CameraX、隐藏 API 或 P4 功能。

### 10.4 独立预期坐标测试结果

`PreviewTransformTest` **22/22 通过**（0 失败/0 跳过/0 错误）。测试文件内置按官方规则独立编写的参考函数（`rotatePointCw`/`rotateVectorCw`/`referenceBufferToSource`/`referenceViewToBuffer`），不调用生产代码计算期望值，并对关键场景使用硬编码锚点：

1. `platformSourceDimensionsSwapForSensor90And270Only` — source 尺寸交换。
2. `displayCompensationIsCounterClockwiseDisplayRotation` — 显示补偿。
3. `relativeRotationUsesClockwiseForBackAndCounterClockwiseForFrontSensor` — 后摄 `+sensor − display`、前摄 `−sensor − display`（前摄 270 → 90）。
4. `bufferToSourceMatrixFollowsOfficialDirectionRulesForAllSensors` — 前后摄 × sensor 0/90/180/270 共 8 组 buffer→source 与独立参考逐点比较；硬编码锚点 `(100,200)`：后摄 0/90/180/270 → `(100,200)/(880,100)/(1820,880)/(200,1820)`；前摄 0/90/180/270 → `(1820,200)/(880,1820)/(100,880)/(200,100)`。
5. `front270CounterClockwiseRotationEqualsClockwise90BeforeMirror` — 前摄 270 逆时针 270 与顺时针 90 等价：`(300,400)→(400,300)`、四角 `(0,0)/(0,1920)/(1080,0)/(1080,1920)`，并与后摄顺时针 270 结果不同。
6. `viewToBufferMatchesOfficialRulesForAllSensorAndDisplayRotations` — 前后摄 × 4 sensor × 4 display 共 32 组合，中心/四分位/角点与独立参考比较（容差 0.2px）。
7. `backCameraAnchorsForAllSensorsAndDisplayRotations` — 后摄 90 四方向 + sensor 0/180/270 硬编码锚点（如 `view(270,480)→(480,810)`、d=90 `(300,400)→(300,400)`、d=180 `(270,480)→(1440,270)`、d=270 `(300,400)→(1620,680)`）。
8. `frontCameraAnchorsForAllSensorsAndDisplayRotations` — 前摄 270 四方向与 0/90/180 锚点：
   - 竖屏 d=0 `view(270,480)→buffer(480,270)`；四角 `view TL/TR/BL/BR → buffer (0,0)/(0,1080)/(1920,0)/(1920,1080)`；
   - 横屏 d=90 `view(300,400)→(300,680)`；d=180 `(270,480)→(1440,810)`；d=270 `(300,400)→(1620,400)`；
   - sensor 0 `(400,300)→(1520,300)`；sensor 90 `(270,480)→(1440,810)`；sensor 180 `(400,300)→(400,780)`。
9. `frontPlatformMirrorIsAppliedOnceAndSeparatedFromRotation` — 同 sensor 前后摄 `sourceToView`/`textureViewMatrix` 相等；前摄 `bufferToSource` 恰为“逆时针旋转后镜像一次”`(400,300)→(300,400)`，非双重镜像；buffer→source→view→buffer 回到 `(400,300)`。
10. `frontAndBackWithTypicalSensorsMapSameTapDifferently` — 后摄 90 vs 前摄 270 同点 `(270,480)` 分别 `(480,810)` 与 `(480,270)`。
11. `frontTouchFocusCornersAndCenterMapToIndependentExpectedSensorCoordinates` — 前摄中心/四角/偏心 sensor：中心 `(960,540)`、四角 `(0,0)/(0,1079)/(1919,0)/(1919,1079)`、偏心 `(480,270)`。
12. `frontLeftAndRightSymmetricTouchesMapToMirrorSymmetricSensorCoordinates` — 竖屏 `(100,300)→(300,100)`、`(980,300)→(300,979)`；横屏 `(100,400)→(100,679)`、`(1820,400)→(1819,679)`；后摄横屏 `(100,400)→(100,400)` 不镜像。
13. `forwardAndInverseMappingsAgreeForFrontAndBackAcrossAllRotations` — 32 组合正逆映射一致与 active array 边界。
14. `textureViewMatrixHasHandDerivedCornerMappingForPortraitLandscapeAndFront` — TextureView 矩阵角点独立预期。
15. `displayRotationChangeUpdatesMappingAndCameraSwitchDoesNotReuseOldTransform` — 旋转更新、切换前后摄不复用旧矩阵。
16. `sixteenByNinePreviewCenterCropsUniformlyWithIndependentTouchCoordinates` — 16:9：后摄 view TL→buffer `(0,2073.6)`，前摄 view TL→buffer `(0,230.4)`。
17. `fourByThreePreviewCenterCropsUniformlyWithIndependentTouchCoordinates` — 4:3：后摄 `(0,2625)`，前摄 `(0,375)`。
18. `matchingAspectLandscapeViewportHasNoStretchAcrossRotations` — 横屏等比例裁剪。
19. `sensorZeroNaturalLandscapeDeviceKeepsSourceUnswapped` — sensor 0 不交换，前摄仅镜像 `(300,200)→(980,200)`。
20. `textureViewMatrixMatchesSharedSourceToViewMapping` — 补充一致性。
21. `touchMappingIsExactInverseOfDisplayTransform` — 补充正逆互逆。
22. `boundaryAndInvalidInputsAreHandledSafely` — 越界 clamp、NaN、非法尺寸/active array。

全量 JVM 单测 **82/82 通过**：PreviewTransform 22、CameraAfTracker 10、CameraCatalog 6、CameraControlMath 5、CameraSizeSelector 6、CameraStateMachine 6、PhysicalRoute 7、ResourceRaceGuard 4、TouchFocusMapper 5、PhotoSaver 10、ProjectIdentity 1。

### 10.5 本地验证与 CI

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest \
  --continue --stacktrace --no-daemon
git diff --check
```

- 本地 exit 0（80 actionable tasks）；`git diff --check` exit 0；JVM 单测 82/82；本地 Lint `0 errors, 3 warnings`；Debug APK 与 AndroidTest APK 构建成功。
- AndroidTest 源码（`MainActivityTest` 1 条 + `CameraUiTest` 10 条）**仅编译成功；`connectedDebugAndroidTest` 未执行**。
- CI（代码提交 `f743ad5`）：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52929905777` | success |
| Android CI | push | `52929900947` | success |
| Secret Scan | pull_request | `52929905848` | success |
| Secret Scan | push | `52929900976` | success |

CI 产物（PR run `52929905777`）：

| Artifact | ID | 压缩包大小 | 到期（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-debug-apks` | `18315710458` | 9,392,613 字节 | 2027-01-14 08:18:31 | `app-debug.apk`、`app-debug-androidTest.apk` |
| `test-lint-reports` | `18314932160` | 56,637 字节 | 2027-01-14 08:18:33 | JVM 测试 XML/HTML、Lint 报告 |

- 下载：`gh run download 52929905777 -n lingmou-debug-apks`；页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52929905777
- **当前有效 Debug APK**：`app-debug.apk` **24,586,620 字节**，SHA-256 **`1957485437232de670a9d995456afad3fab780dc1a0c4f7874f6a3dc011370fc`**
- `app-debug-androidTest.apk`：2,163,736 字节，SHA-256 `de374dd042f851a8d7a93337338a1a6f291a2c719263bb55854cd7c13b6618d9`
- `lingmou-debug-apks` zip SHA-256：`a26c2562b3c98b123c6fcd88c6734e2b25d330872993e67efff6db4181c3ce44`
- `test-lint-reports` zip SHA-256：`9ade0cab6667f7cdb717d3f06caac0430d292fed490ca34d0c54faddb30360a6`
- CI Lint `0 errors, 28 warnings`；CI 单测 82/82；`aapt2`：包名 `com.lingmou.aicamera`、应用名“灵眸相机”、权限仅 `CAMERA`（无 INTERNET/存储权限）

### 10.6 vivo X300 Pro 真机测试状态

**未连接真机，以下全部 `NOT_TESTED`，无截图/日志证据；不得宣称真机验收通过。**

| 编号 | 测试项目 | 状态 |
|---|---|---|
| R01～R17 | P3 通用真机清单（后摄/前摄预览、拍照、保存、AF、触摸对焦、变焦、EV、物理路由、恢复、切换、连续运行、异常） | NOT_TESTED |
| 补充 | 前摄竖屏/横屏方向与单次镜像 | NOT_TESTED |
| 补充 | 前摄中心/左右/四角触摸对焦落点 | NOT_TESTED |
| 补充 | API 30–32 平台默认镜像路径 | NOT_TESTED（无对应设备） |

需安装当前有效 APK（SHA-256 `19574854…`）在 vivo X300 Pro（Android 16 / API 36）实测并附截图，由主管 AI 独立审计。

### 10.7 PR #3 状态

- PR #3 https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/3 保持 **open、未合并**；本次提交 `f743ad5` 已推送，PR 描述与验证评论已同步。
- 未修改 `main`（`dacaeb1…`）、未修改 P2/PR #2；未合并 PR #3；交付状态：**待主管 AI 独立审计 + 待 vivo X300 Pro 真机复测**。

---

## 11. P3-DEVICE-FIX-004 实际 TextureView 预览变换链修复（当前有效版本）

### 11.1 实际图像变换链

```
Camera2 原始 buffer（传感器方向，W×H）
  │  platformTextureTransform：SurfaceTexture.getTransformMatrix() 的实际平台纹理变换
  │  （平台按 sensor orientation 旋转 + 前摄镜像；由 TextureView 采样时自动应用）
  ▼
平台 source（平台实际呈现的图像，sourceWidth×sourceHeight；可能未旋转/未镜像）
  │  displayTransform：应用显示变换（-displayRotation + 等比 Center Crop + 缺失变换补齐）
  ▼
view（TextureView 像素）
```

- `TextureView.setTransform(M)` 的 `M` 作用在“默认拉伸后的视图内容”上：默认内容 = 平台 source 被非等比拉伸到 view。因此应用矩阵为
  `textureViewMatrix = defaultViewToPlatformSource ∘ displayTransform`，
  其中 `defaultViewToPlatformSource(q) = (q.x·psW/viewW, q.y·psH/viewH)`。
- `displayTransform = platformSourceToBuffer ∘ desiredBufferToView`
  —— 平台 source 先逆回 buffer，再接“官方期望的总映射”。因此无论平台实际给了什么矩阵（正确旋转+镜像、仅旋转、仅镜像、identity），最终显示始终是期望结果；平台已做的不重复做，平台缺失的由应用补齐。不存在“假设 TextureView 自动完成传感器旋转”。
- 期望总映射 `desiredBufferToView = desiredBufferToSource ∘ sourceToView`：
  - `desiredBufferToSource`：后摄顺时针 `SENSOR_ORIENTATION`；前摄逆时针 `SENSOR_ORIENTATION`，再在自然方向水平镜像一次（自拍镜像）。
  - `sourceToView`：逆时针 `displayRotation` + 等比 Center Crop（`scale = max(viewW/orientedW, viewH/orientedH)`）。
- 触摸逆链：`view → viewToDisplaySource（displayTransform⁻¹）→ platformSourceToBuffer（平台变换⁻¹）→ buffer → activeArray`；`PreviewTransform.viewToSensor` 直接使用 `viewToBuffer = (bufferToView)⁻¹`，与显示完全一致。`sensorToView` 为其正向逆。
- JPEG：`ImageReader` 输出不经过 `textureViewMatrix` 也不受预览镜像影响，`JPEG_ORIENTATION` 保持后摄 `sensor − display`、前摄 `sensor + display`。

**平台纹理矩阵解析**（`PlatformTextureTransformParser.fromSurfaceTextureMatrix`）

AOSP `GLConsumerUtils.cpp` 中 `getTransformMatrix` 为列主序 GL 4x4（输入 GL 纹理坐标 (s,t)，原点左下；输出 buffer 采样坐标 (u,v)，原点左上）：

```
u = m[0]·s + m[4]·t + m[12]
v = m[1]·s + m[5]·t + m[13]
```

解析时以 `(s,t) = (x_s/sourceW, 1 − y_s/sourceH)`、`(x_b,y_b) = (u·W, v·H)` 构造 source→buffer 仿射并求逆得到 buffer→source；轴交换由线性部分（|m[4]|+|m[1]| 与 |m[0]|+|m[5]|）判定，镜像由逆矩阵行列式符号判定。`CameraPreview` 在 `onSurfaceTextureUpdated`（每帧 updateTexImage 之后）读取 `surface.getTransformMatrix`，变化时通知 ViewModel/引擎并重算矩阵；摄像头切换/尺寸变化/Surface 销毁时清空并回到回退值。

### 11.2 前后摄与屏幕方向数学推导

**官方规则**

- `rotation = (sensorOrientation − deviceOrientation · sign + 360) % 360`，前摄 `sign = 1`，后摄 `sign = −1`（Android Camera preview 文档）。官方 `SENSOR_ORIENTATION` 定义：把输出图像旋转到自然方向所需角度；Camera preview 明确前摄按逆时针、后摄按顺时针应用；`Display.getRotation()` 给出屏幕内容相对自然方向的逆时针旋转角度，应用显示补偿为逆时针 `displayRotation`（屏幕坐标旋转 `−displayRotation`）。
- 按官方公式（取 `deviceOrientation = displayRotation`，用于方向/轴交换核对）：

| SENSOR | 后摄 d=0/90/180/270 | 前摄 d=0/90/180/270 |
|---|---|---|
| 0 | 0 / 90 / 180 / 270 | 0 / 270 / 180 / 90 |
| 90 | 90 / 180 / 270 / 0 | 90 / 0 / 270 / 180 |
| 180 | 180 / 270 / 0 / 90 | 180 / 90 / 0 / 270 |
| 270 | 270 / 0 / 90 / 180 | 270 / 180 / 90 / 0 |

**实际像素矩阵（本项目坐标系，x 右 y 下）**

- 平台 buffer→source（单位像素，`W×H` buffer；`s=90/270` 时 source 为 `H×W`）：
  - 后摄（顺时针 s）：0 `(x,y)`；90 `(H−y, x)`；180 `(W−x, H−y)`；270 `(y, W−x)`。
  - 前摄（逆时针 s 后水平镜像 `x→S_w−x`）：0 `(W−x, y)`；90 `(H−y, W−x)`；180 `(x, H−y)`；270 `(y, x)`（270 逆时针 = 顺时针 90，再镜像）。
- 应用 source→view：`d=0: (u,v)`；`d=90: (v, S_w−u)`；`d=180: (S_w−u, S_h−v)`；`d=270: (S_h−v, u)`，随后乘统一 `scale` 并居中平移（Center Crop）。前摄镜像已在 source 内，应用不再镜像。
- 示例（buffer 1920×1080，竖屏 view 1080×1920）：后摄 s=90 点击 `(270,480) → buffer(480,810)`；前摄 s=270 点击 `(270,480) → buffer(480,270)`。

### 11.3 API 30–32 与 API 33+ 镜像策略

| API | 代码/行为 | 依据 |
|---|---|---|
| 33+ | 预览 `OutputConfiguration` 显式 `setMirrorMode(MIRROR_MODE_AUTO)`；平台变换包含前摄镜像；回退矩阵假定已镜像（`PreviewMirrorPolicy.assumePlatformMirrorBeforeObservation(33+, front)=true`）；实际观测到未镜像时应用自动补齐 | `OutputConfiguration` 公开 API（API 33 新增） |
| 30–32 | 无公开镜像接口，不调用、不使用隐藏 API/反射；回退策略假定平台未镜像，由应用显示矩阵承担镜像（`assumePlatformMirrorBeforeObservation(30..32, front)=false`）；首帧后读取真实 `SurfaceTexture.getTransformMatrix`，若平台实际已镜像则应用镜像自动消失（`displayTransform` 中的逆纠正抵消），保证前摄镜像恰好一次 | 公开 `SurfaceTexture` 行为 + 实测矩阵；未真机验证 |

- 判定不依赖 API 假设：`platformTransform.mirrored` 由真实矩阵行列式符号得出，`PreviewMirrorPolicy.appMirrorRequired(front, platformMirrored) = front && !platformMirrored` 仅用于策略核对；最终总变换始终由 `desiredBufferToSource` 固定为单次镜像。
- JPEG `ImageReader` 独立于预览镜像（`MIRROR_MODE_AUTO` 对 ImageReader 无效果），不套用预览矩阵。

### 11.4 非 full-array SCALER_CROP_REGION

- `TouchFocusMapper.bufferPointToSensor(..., cropRegion)` 支持把归一化 buffer 坐标映射到当前裁剪矩形而非固定 active array；`clampCropRegion` 将 crop 限制在 active array 内，非法/缺失时回退 active array。
- `Camera2Engine` 在每个预览 `CaptureResult` 中读取 `SCALER_CROP_REGION` 更新 `lastCropRegion`，`focusAt` 将其传给 `viewToSensor`；`sensorToView` 使用同一裁剪区域作为逆变换。摄像头切换/重建 session 时清空裁剪区域。
- 当设备使用 `CONTROL_ZOOM_RATIO` 时裁剪由相机根据 zoom 决定，同样以 `CaptureResult.SCALER_CROP_REGION` 实测值为准（在收到首个结果前暂按 full-array 处理）。

### 11.5 修改文件清单（相对 9a8eb5b）

| 状态 | 文件 | 说明 |
|---|---|---|
| A | `app/src/main/java/com/lingmou/aicamera/camera/PlatformTextureTransform.kt` | `PlatformTextureTransform`、`PlatformTextureTransformParser`（解析 SurfaceTexture 4x4 矩阵为 buffer→platform source 仿射、期望回退）、`PreviewMirrorPolicy`（API 33+/30–32 镜像策略） |
| M | `app/src/main/java/com/lingmou/aicamera/camera/PreviewTransform.kt` | 重写为完整变换链：`buffer → platformTextureTransform → displayTransform → view`；新增 `platformBufferToSource`、`displayTransform`、`viewToDisplaySource`、`textureViewMatrix` 等字段；触摸逆变换与裁剪区域参数 |
| M | `app/src/main/java/com/lingmou/aicamera/camera/CameraSizeSelector.kt` | `TouchFocusMapper` 增加 `cropRegion` 参数与 `clampCropRegion` |
| M | `app/src/main/java/com/lingmou/aicamera/camera/CameraEngine.kt` | 接口新增 `updatePlatformTextureTransform` |
| M | `app/src/main/java/com/lingmou/aicamera/camera/Camera2Engine.kt` | 保存平台纹理变换；`focusAt` 使用同一变换链与 `SCALER_CROP_REGION`；预览回调记录裁剪区域；session 重建时清空 |
| M | `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraPreview.kt` | 在 `onSurfaceTextureUpdated`/尺寸变化时读取 `SurfaceTexture.getTransformMatrix` 并上报；用真实平台变换计算 `setTransform` 矩阵；切换/销毁时清空 |
| M | `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraViewModel.kt` | 新增 `onPlatformTransformChanged` 转发到引擎 |
| M | `app/src/main/java/com/lingmou/aicamera/ui/camera/CameraScreen.kt` | 将平台变换回调传入 `CameraPreview` |
| M | `app/src/test/java/com/lingmou/aicamera/camera/PreviewTransformTest.kt` | 重写为 16 条变换链测试（见 11.6） |
| M | `app/src/test/java/com/lingmou/aicamera/camera/TouchFocusMapperTest.kt` | 新增 2 条裁剪区域测试（共 7 条） |
| A | `app/src/androidTest/java/com/lingmou/aicamera/PreviewTransformInstrumentedTest.kt` | 3 条 AndroidTest：真实 `android.graphics.Matrix` 应用、横屏矩阵组合与逆矩阵、`TextureView.setTransform/getTransform` 保存校验 |
| M | `README.md` | 更新预览变换链、镜像策略与裁剪区域说明 |

未修改：`applicationId`、Gradle/Kotlin/AGP/依赖、Manifest 权限、CI 工作流、`main`、P2/PR #2；未引入 CameraX、隐藏 API、P4 功能。

### 11.6 独立预期坐标测试

`PreviewTransformTest` 16 条（期望值由测试内独立参考实现与 AOSP 矩阵布局手工推导，不使用生产矩阵生成期望；其中以固定合成 SurfaceTexture 矩阵驱动）：

1. `platformSourceDimensionsSwapForSensor90And270Only`
2. `displayCompensationIsCounterClockwiseDisplayRotation`
3. `relativeRotationUsesClockwiseForBackAndCounterClockwiseForFrontSensor`
4. `parserConvertsDocumentedSurfaceTextureMatricesToPlatformTransforms` — 6 个合成矩阵（无变换/90/180/270/水平镜像/90+镜像）→ 预期 buffer→source：identity、`(H−y,x)`、`(W−x,H−y)`、`(y,W−x)`、`(W−x,y)`、`(y,x)`，并核对 source 尺寸与 mirrored 标记。
5. `parserRejectsMalformedMatrices`
6. `desiredTotalMatchesOfficialRuleForAllSensorsDisplaysAndFacings` — 前后摄 × sensor 0/90/180/270 × display 0/90/180/270（32 组）buffer→view / view→buffer 与独立参考一致。
7. `textureViewMatrixWithPlatformTransformAlwaysProducesDesiredOfficialDisplay` — 6 个前后摄/方向案例 × 6 个平台矩阵变体：最终 buffer→view 恒为官方期望；按 TextureView 语义（平台矩阵→默认拉伸→`textureViewMatrix`）应用后与期望一致；`view → viewToDisplaySource → platformSourceToBuffer` 与 `viewToBuffer` 一致。确认不缺变换、不重复变换。
8. `officialPlatformTransformLeavesOnlyDisplayCompensationInAppMatrix` — 平台提供官方变换时，应用矩阵仅为显示旋转/裁剪（竖屏为 identity；横屏为 90° 旋转角点预期）。
9. `platformTransformWithMismatchedBufferSizeIsIgnored`
10. `api33AndApi30FallbackMirrorPoliciesMatchExpectations` — API 33+ 回退 `V=I`（平台镜像）；API 30–32 回退 `V` 为水平镜像 `x→1080−x`；两者 `bufferToView`/触摸结果相同；API 30–32 观测到已镜像平台矩阵后 `V` 回到 identity；API 33+ 观测到未镜像时应用补齐镜像。
11. `frontTouchFocusCornersCenterAndSymmetryUseSharedChain` — 前摄中心 `(960,540)`、四角 `(0,0)/(0,1079)/(1919,0)/(1919,1079)`、偏心 `(480,270)`、左右对称 `(300,100)/(300,979)`；官方平台矩阵与 identity 平台矩阵结果一致。
12. `backTouchFocusCornersCenterAndSymmetryUseSharedChain` — 后摄中心、四角、偏心 `(480,809)`、左右对称 `(300,979)/(300,100)`。
13. `nonFullArrayCropRegionMapsTouchIntoDisplayedCrop` — active 4000×3000、2× 裁剪 `[1000,750,3000,2250]`：后摄 view TL→sensor `(1000,2249)`（full-array 为 `(0,2999)`），TR→`(1000,750)`；前摄 view TL→`(1000,750)`、BR→`(2999,2249)`；`sensorToView` 逆映射与非法/越界裁剪回退。
14. `sixteenByNineAndFourByThreeCenterCropWithOfficialChain` — 16:9 后摄 TL→buffer `(0,2073.6)`、前摄 `(0,230.4)`；4:3 后摄 `(0,2625)`、前摄 `(0,375)`。
15. `displayRotationAndCameraSwitchProduceNewTransforms` — 旋转切换与前后摄切换矩阵更新、不复用旧矩阵。
16. `boundaryAndInvalidInputsAreSafe`

`TouchFocusMapperTest` 7 条（新增裁剪映射与 clamp 测试）。全量 JVM 单测 **78/78 通过**：PreviewTransform 16、CameraAfTracker 10、CameraCatalog 6、CameraControlMath 5、CameraSizeSelector 6、CameraStateMachine 6、PhysicalRoute 7、ResourceRaceGuard 4、TouchFocusMapper 7、PhotoSaver 10、ProjectIdentity 1。

AndroidTest 新增 `PreviewTransformInstrumentedTest` 3 条（仅编译，未执行）：`android.graphics.Matrix` 按实际 `textureViewMatrix` 应用并对齐独立预期、横屏组合与 `viewToDisplaySource` 逆矩阵、`TextureView.setTransform/getTransform` 回读一致。

### 11.7 本地验证与 CI

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest \
  --continue --stacktrace --no-daemon
git diff --check
```

- 本地 exit 0（80 actionable tasks）；`git diff --check` exit 0；JVM 单测 78/78；本地 Lint `0 errors, 3 warnings`；Debug APK 与 AndroidTest APK 构建成功。
- AndroidTest（`MainActivityTest` 1 + `CameraUiTest` 10 + `PreviewTransformInstrumentedTest` 3）**仅编译成功，未执行 `connectedDebugAndroidTest`**，不得报告为已执行。
- CI（代码提交 `3844b4d`）：

| 工作流 | 事件 | 运行编号 | 结果 |
|---|---|---|---|
| Android CI | pull_request | `52932135414` | success |
| Android CI | push | `52932128975` | success |
| Secret Scan | pull_request | `52932135381` | success |
| Secret Scan | push | `52932128982` | success |

CI 产物（PR run `52932135414`）：

| Artifact | ID | 压缩包大小 | 到期（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-debug-apks` | `18315982100` | 9,399,685 字节 | 2027-01-14 08:34:48 | `app-debug.apk`、`app-debug-androidTest.apk` |
| `test-lint-reports` | `18315434922` | 56,208 字节 | 2027-01-14 08:34:50 | JVM 测试 XML/HTML、Lint 报告 |

- 下载：`gh run download 52932135414 -n lingmou-debug-apks`；页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52932135414
- **当前有效 Debug APK**：`app-debug.apk` **24,603,004 字节**，SHA-256 **`ba0cb75c07b47db44d5761dad019c0cc2eb7aa46be9eb1d3dc9b5ddd933e5d81`**
- `app-debug-androidTest.apk`：2,170,392 字节，SHA-256 `77bf74b78bddbef6cec86f1db1d5f975c5989fd418d66ae0b7e1f97c674b3f51`
- `lingmou-debug-apks` zip SHA-256：`5ec19826af65f889988c1c8d2296dbf152ba66c32e4d067bcc9afeb5b6603d8c`
- `test-lint-reports` zip SHA-256：`f9ef999c6067feff50c0b218d7461a34cac31e08153ae8d724f13e952df9b02e`
- CI Lint `0 errors, 28 warnings`；CI 单测 78/78；`aapt2`：包名 `com.lingmou.aicamera`、应用名“灵眸相机”、权限仅 `CAMERA`（无 INTERNET/存储权限）

### 11.8 vivo X300 Pro 真机测试状态

**未连接真机，以下全部 `NOT_TESTED`，无截图/日志证据；不得宣称真机验收通过。**

| 项目 | 状态 |
|---|---|
| R01～R17 全量清单 | NOT_TESTED |
| 后摄竖屏/横屏预览 | NOT_TESTED |
| 前摄竖屏/横屏预览与镜像 | NOT_TESTED |
| 前摄/后摄触摸对焦（含左右/四角） | NOT_TESTED |
| 前后摄切换后预览与对焦 | NOT_TESTED |
| JPEG 方向与预览一致 | NOT_TESTED |
| 画面无拉伸/无错误裁切 | NOT_TESTED |
| API 30–32 镜像策略真机行为 | NOT_TESTED |

需安装当前有效 APK（SHA-256 `ba0cb75c…`）在 vivo X300 Pro（Android 16 / API 36）实测并附截图，由主管 AI 独立审计。另需真机确认 OPPO/vivo 等设备 `SurfaceTexture.getTransformMatrix()` 的实际输出与首帧读取时序。

### 11.9 PR #3 状态

- PR #3 https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/3 保持 **open、未合并**；本次提交 `3844b4d` 已推送，PR 描述与验证评论同步更新。
- 未修改 `main`（`dacaeb1…`）、未修改 P2/PR #2；未合并 PR #3；交付状态：**待主管 AI 独立审计 + 待 vivo X300 Pro 真机复测**。

---

## 12. 结论

- P3-Core（Camera2 基础引擎与相机页面）：代码、JVM 单元测试、Lint、Debug/AndroidTest APK 构建与 CI 已完成；**真机验收未执行（not_tested）**。
- P3-MultiCamera（物理路由）：诊断实现已完成；**物理 ID 2/3/4 均未验证（not_tested）**。
- 本报告不宣称 P3 通过最终验收；最终状态由主管 AI 独立审计与用户真机验证结果确定。

---

## 13. P3-DEVICE-FIX-005｜vivo X300 Pro 前摄上下颠倒专项修复

### 13.1 根因（AOSP 代码证据）

- AOSP `CameraUtils.cpp::getRotationTransform`：前摄按 `SENSOR_ORIENTATION` 使用 `FLIP_H ^ ROT_*`，注释明确 `Flips are applied before rotates`；`GLConsumerUtils.cpp::computeTransformMatrix` 按 `FLIP_H/FLIP_V → ROT_90 → GL FlipV` 合成 `SurfaceTexture` 矩阵。
- 展开结果：前后摄均按 `SENSOR_ORIENTATION` **顺时针**旋转；前摄等价于“顺时针旋转后在自然方向水平镜像一次”。前摄 buffer→source：0 `(W−x,y)`、90 `(y,x)`、180 `(x,H−y)`、270 `(H−y,W−x)`。
- FIX-003/004 的 `expected()` 将前摄写成 `rotationDegrees = -sensor` 再镜像，即“逆时针旋转后镜像”。在 sensor 90/270 时与平台 AOSP 结果恰好相差 **180°**（270 时平台 `(H−y,W−x)` vs 应用期望 `(y,x)`），导致 FIX-004 读取实测矩阵后仍把平台正确画面强行纠正到错误目标，真机表现前摄上下颠倒；后摄无镜像、公式未变，因此正常。

### 13.2 修复

- `PlatformTextureTransform.expected()`：前后摄统一 `rotationDegrees = sensor`；前摄仍 `rotation.compose(mirrorAfter)` 实现自然方向单次镜像（等价 AOSP buffer 空间先翻转后旋转）。
- `PreviewTransformCalculator.relativeRotationDegrees()`：统一 `sensor − display`。
- 触摸对焦共用 `bufferToView` 逆变换，自动与修复后画面对齐；未改 `JPEG_ORIENTATION`；无 CameraX/隐藏 API；无无条件 180° 旋转掩盖。
- 修改文件：`PlatformTextureTransform.kt`、`PreviewTransform.kt`、`PreviewTransformTest.kt`、`PreviewTransformInstrumentedTest.kt`、`README.md`。
- 代码提交：`10180cd3545c1f3ca73425cf6c309bbba33cbd3f`。

### 13.3 测试与 CI

- `PreviewTransformTest` 21 条（新增：AOSP 8 矩阵解析、`expected` 对照、前摄 8 种平台矩阵变体不变量、前摄 4 显示方向四角与触摸、前摄/后摄 sensor 90 区分、后摄回归）。全量 JVM **83/83 通过**；AndroidTest 仅编译通过（3 条仪器测试未执行）。
- 本地 Gradle（`testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest`）：`BUILD SUCCESSFUL`，80 tasks；Lint `0 errors, 3 warnings`；`git diff --check` 通过。
- CI（提交 `10180cd`）：Android CI PR `52935907065` success / push `52935899182` success；Secret Scan PR `52935907126` success / push `52935899161` success。CI Lint `0 errors, 28 warnings`，CI 单测 83/83。

### 13.4 新 APK

| Artifact | ID | 大小 | 到期（UTC） |
|---|---|---|---|
| `lingmou-debug-apks` | `18317781406` | 9,399,675 字节 | 2027-01-14 09:03:11 |
| `test-lint-reports` | `18316064760` | 56,581 字节 | 2027-01-14 09:03:14 |

- `app-debug.apk`：**24,603,004 字节**，SHA-256 **`76c865cbb779b1011ac1194b43bc051e0975501974a13539314a35a42f1ecf52`**
- `app-debug-androidTest.apk`：2,170,432 字节，SHA-256 `0eb82b09984fd069434d68a501ba26188970d09f111390814ed087993d621156`
- zip SHA-256：`lingmou-debug-apks` = `222aa48f87a930bcd3e407e40eb942b48a1173cf3f1721ac1a486d74eff17a4c`；`test-lint-reports` = `9e37c0fc0105646994bb3ce3dbf3763e4a965a233c5e7b6796e7a6e481c9e26c`
- 下载：`gh run download 52935907065 -n lingmou-debug-apks`；`aapt2` 权限仅 `CAMERA`。

### 13.5 真机状态（已由第 14 节用户反馈更新）

FIX-005 交付时本环境未连接 vivo X300 Pro，历史状态为 `NOT_TESTED`；后续用户已完成真机测试并确认此前列出的 P3 真机验收项目正常，详见第 14 节（证据类型 `USER_REPORTED_DEVICE_PASS`）。Android 仪器测试仍为已编译、未执行。PR #3 保持 **OPEN、未合并**；未修改 `main`、P2/PR #2。

---

## 14. P3 验收收尾记录（用户真机反馈）

- 验收证据类型：**`USER_REPORTED_DEVICE_PASS`**（用户真机测试后口头/文字确认；本仓库不包含、也未伪造设备日志、截图或自动化报告）。
- 用户确认：在 vivo X300 Pro（V2502A / PD2502，Android 16 / API 36）上，此前列出的 P3 真机验收项目（含后摄/前摄预览与镜像修正、触摸对焦、前后摄切换、拍照与 JPEG 方向、预览/拍照稳定性等用户已执行项目）均正常；曾报告的“前摄画面上下颠倒”已由 FIX-005 修复并验证正常。
- 关键提交与产物：
  - FIX-005 代码提交：`10180cd3545c1f3ca73425cf6c309bbba33cbd3f`
  - FIX-005 最新文档提交：`f73c922d67ea43f6e55e53199d72b548126b3c7e`
  - FIX-005 APK SHA-256：`76c865cbb779b1011ac1194b43bc051e0975501974a13539314a35a42f1ecf52`（24,603,004 字节，Artifact `lingmou-debug-apks` ID `18317781406`）
- 边界与未验证项：
  - **Android 仪器测试**（`PreviewTransformInstrumentedTest` 3 条、`CameraUiTest` 10 条、`MainActivityTest` 1 条）状态仍为**已编译、未执行**，不得改写为已通过；`connectedDebugAndroidTest` 未运行。
  - API 30–32 平台默认镜像策略路径未真机验证（`NOT_TESTED`）。
  - 物理 ID 2/3/4 路由诊断未单独提供真机复验证据（`NOT_TESTED`）。
  - 真机验收以用户反馈为证据，无仓库内设备日志或截图；主管 AI 可独立复核代码、测试与构建结果。
- P3 结论更新：P3 功能实现、JVM 单元测试 83/83、Lint 0 error、APK 构建、CI/Secret Scan 与用户真机反馈均已完成；PR #3 保持 **OPEN、未合并**，最终合并由用户批准。
