# P1-001｜Android 基础工程任务书

## 基线

- 仓库：<https://github.com/giangnam728828-rgb/lingmou-ai-camera>
- 目标分支：`feat/p1-android-foundation`
- 基线分支：`main`
- 基线 Commit SHA：`de5b1c0531b2831062d7de35ba20f070d0a82646`
- 仓库可见性：Public（用户已选择）

## 允许修改范围

- Gradle Wrapper、版本目录和 Android 构建配置。
- `app/` 下的 Kotlin + Jetpack Compose 基础工程、权限入口、主题和基础测试。
- README、GitHub Actions、密钥扫描配置和本任务书。

## 禁止修改范围

- 不直接修改 `main`。
- 不接入其他 APP 或系统相机代替自身相机功能。
- 不在 P1 宣称 Camera2 预览、镜头切换、AI 推理或 vivo 私有能力已经完成。
- 不上传用户照片，不添加未授权的云端图像处理。

## 验收标准

1. 工程使用 Kotlin、Jetpack Compose、独立 `applicationId = com.lingmou.aicamera`。
2. 工程有可复现的 Gradle Wrapper、AndroidManifest、独立应用名、基础图标和相机权限声明。
3. Compose 基础界面能够表达 P1 状态、权限入口和 AI 降级策略入口。
4. 至少有 JVM 单元测试和 Android Compose 测试源码。
5. GitHub Actions 包含单元测试、lint、Debug APK 构建和密钥扫描任务。
6. 交付报告明确记录本机是否具备 Android SDK，以及未运行的验证项。

## 测试要求

- `./gradlew testDebugUnitTest`
- `./gradlew lintDebug`
- `./gradlew assembleDebug`
- `./gradlew connectedDebugAndroidTest`（有可用设备时执行）
- `git diff --check`

## 交付物

- Android 基础工程源码。
- Gradle Wrapper 与版本目录。
- README、CI、密钥扫描和本任务书。
- 测试命令、退出码、未验证项和下一步记录。
