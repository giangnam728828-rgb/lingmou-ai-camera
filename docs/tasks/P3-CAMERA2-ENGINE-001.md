# P3-CAMERA2-ENGINE-001｜灵眸相机 Camera2 引擎开发任务书

- 仓库：`https://github.com/giangnam728828-rgb/lingmou-ai-camera`
- 基线分支：`main`（基线 SHA `dacaeb1b11b67cd845f216f793a02aa9b20a23be`）
- 开发分支：`feat/p3-camera2-engine`
- 目标设备：vivo X300 Pro（V2502A / PD2502，Android 16 / API 36）
- 应用包名：`com.lingmou.aicamera`（不可更改）
- 执行角色：编码 AI；验收角色：主管 AI / 独立审计 AI

## 目标

在正式应用 `:app` 中接入原生 Camera2 引擎，实现真正可预览、可拍照、可保存到系统相册、
可切换前后摄、可对焦/触摸对焦、可调变焦与曝光补偿、可处理生命周期与异常恢复的相机应用，
并对逻辑后摄的物理摄像头路由（P2 报告：逻辑后摄 ID 0 声明物理 ID 2/3/4，`openable=false`）
提供真实设备验证能力。

## 范围与约束

- 仅修改 `app/**`、必要的根构建配置、CI、README、任务书与交付报告。
- 不改变 `applicationId`、`compileSdk 35`、`minSdk 30`、`targetSdk 35`。
- 不引入 CameraX，不引入新第三方依赖，不升级 AGP/Kotlin/Compose/Gradle。
- 不添加 `INTERNET` 权限，不添加不必要的存储权限（JPEG 通过 MediaStore pending 写入 DCIM/Lingmou）。
- 不合并 PR #2 / P2 分支，不向 `main` 直接提交，不 cherry-pick P2 源码。
- 不实现 AI 场景识别、AI 构图/参数决策、私有 HDR/夜景算法、RAW/DNG 专业 UI。

## 功能要求

1. Camera2 引擎与 Compose UI 分离，相机操作集中于专用 HandlerThread；统一状态机（10 个状态）。
2. 相机枚举从 `CameraManager.cameraIdList` 动态读取，按 `LENS_FACING` 选择前后摄，不硬编码 ID；
   后摄优先逻辑多摄相机。
3. TextureView 实时预览 + ImageReader JPEG 拍照；MediaStore 保存到 `DCIM/Lingmou`；
   正确计算 JPEG 方向；拍照中防重复触发；失败恢复预览。
4. AF：连续 AF 预览、单次 AF Trigger（独立回调）、AF 帧边界判定、CaptureFailure 优先、
   超时恢复；触摸对焦坐标映射到 sensor active array 并提交 AF/AE 区域（不支持时降级普通 AF）。
5. 曝光补偿与变焦范围/步进全部运行时读取；优先 `CONTROL_ZOOM_RATIO`，回退 `SCALER_CROP_REGION`
   并保持裁剪区域在 active array 内。
6. 物理路由验证：逻辑相机 ID 打开 + `OutputConfiguration.setPhysicalCameraId`；
   Session 配置、真实预览帧、JPEG 捕获与保存、`TotalCaptureResult` 物理结果逐项记录；
   结果状态为 `success` / `unsupported` / `failed` / `not_tested`，导出 JSON 报告；
   验证前不提供虚假 0.5×/1×/3× 镜头按钮，不命名物理 ID 为主摄/长焦/超广角。
7. 生命周期：首次授权、拒绝、设置恢复、前后台、旋转/锁屏、切换、占用、断连、错误、
   会话失败、拍照失败、连续切换；错误可重试。

## 验收

- P3-Core 与 P3-MultiCamera 分开验收；真机 R01～R17 清单逐项记录真实结果；
  未执行项必须标记 `not_tested`，不得以单元测试/CI 成功代替真机验收。
- 本地与 CI 必须执行：
  `./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest --continue --stacktrace --no-daemon`
  以及 `git diff --check`。
- 交付：完整代码、PR、CI 记录、Debug APK 与 SHA-256、测试结果、交付报告、真机未执行项与风险。
