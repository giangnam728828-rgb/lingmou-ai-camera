# 灵眸相机｜LINGMOU AI CAMERA

独立 Android AI 摄影应用，使用 Kotlin、Jetpack Compose 和 Camera2 构建。

## 项目边界

- 独立仓库、独立 `applicationId`：`com.lingmou.aicamera`
- 不调用或跳转 vivo 系统相机代替自身取景和拍摄流程
- AI 推理与相机控制分离，AI 异常时保留传统相机降级能力
- 默认本地分析优先，不默认上传用户照片
- vivo X300 Pro 的硬件能力以真实设备检测为准，未验证能力不作完成声明

## 当前阶段：P3｜Camera2 引擎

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
  camera/    Camera2Engine, CameraEngine, CameraState, CameraCatalog,
             CameraHardwareReader, CameraSizeSelector, CameraAfTracker,
             PhysicalRouteTester, ResourceRaceGuard, CameraThread, ...
  media/     PhotoSaver
  ui/camera/ CameraScreen, CameraViewModel, CameraPreview, CameraControls
```

### 验收状态与边界

- **vivo X300 Pro 真机验收**：用户已完成真机测试并确认此前列出的 P3 真机验收项目正常
  （验收证据类型：`USER_REPORTED_DEVICE_PASS`，由用户反馈确认；仓库未附设备日志、截图或自动化报告）。
- `connectedDebugAndroidTest` 仍为**已编译、未执行**（无连接设备/模拟器）；仪器测试通过与否不能由 CI 推断。
- API 30–32 平台默认镜像路径仍为 `not_tested`；物理 ID 2/3/4 路由诊断未单独提供真机复验证据，保持 `not_tested`。
- 物理路由测试只有在真实输出与对应 `CaptureResult` 证据同时存在时才判定 `success`；
  `unsupported` 表示该设备/ HAL 不支持该物理输出路线。
- P3 不包含 AI 场景识别、AI 构图/参数决策、私有 HDR/夜景算法、RAW/DNG 专业 UI（后续阶段实现）。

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

- `connectedDebugAndroidTest` 未在真机/模拟器执行（无可用设备）；仪器测试源码仅完成编译。
- vivo X300 Pro 上的 P3 相机功能已由用户真机反馈正常（证据类型 `USER_REPORTED_DEVICE_PASS`，无仓库内日志/截图）；物理 ID 2/3/4 路由诊断与 API 30–32 路径仍缺少独立真机证据（`not_tested`）。
- Lint 基线保留依赖版本提示（`ui-test-manifest 1.7.5 → 1.7.6`），不擅自升级；其余警告以 CI 报告为准。
- 仓库暂无 `LICENSE`（用户决定暂不添加）。

具体验收边界见 [P1 任务书](docs/tasks/P1-001-android-foundation.md)、
[P3 任务书](docs/tasks/P3-CAMERA2-ENGINE-001.md) 与
[P3 交付报告](docs/reports/P3-CAMERA2-ENGINE-001-delivery-report.md)。未经阶段验收，不进入下一阶段。
