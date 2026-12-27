# 灵眸相机｜LINGMOU AI CAMERA

独立 Android AI 摄影应用，使用 Kotlin、Jetpack Compose 和 Camera2 构建。

## 项目边界

- 独立仓库、独立 `applicationId`：`com.lingmou.aicamera`
- 不调用或跳转 vivo 系统相机代替自身取景和拍摄流程
- AI 推理与相机控制分离，AI 异常时保留传统相机降级能力
- 默认本地分析优先，不默认上传用户照片
- vivo X300 Pro 的硬件能力以真实设备检测为准，未验证能力不作完成声明

## 当前阶段

当前为 **P1｜GitHub 仓库创建与 Android 项目基础建设**。

### 已建立

- Kotlin + Jetpack Compose 工程骨架
- 独立包名、应用名称、图标和相机权限入口
- Gradle Wrapper、版本目录、JVM/Compose 测试入口
- Android CI、Debug 构建、lint 和密钥扫描工作流
- P1 任务书：`docs/tasks/P1-001-android-foundation.md`

### 尚未完成

- P2 vivo X300 Pro 硬件能力侦察
- P3 Camera2 预览和拍摄引擎
- P4 及后续 AI 摄影能力

## 本地开发

使用 JDK 17 和 Android SDK 35。通过 `ANDROID_HOME` 或本机 `local.properties` 中的 `sdk.dir` 指定 SDK 路径。仓库自带 Gradle 8.9 Wrapper，首次下载会校验发行包的 SHA-256。

```bash
./gradlew --version
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest
```

`assembleDebugAndroidTest` 只构建测试 APK。连接并授权 Android 设备或启动模拟器后，使用 `./gradlew connectedDebugAndroidTest` 运行界面测试。

如果工作目录禁止直接执行脚本，可改用 `sh ./gradlew`。在 Linux ARM64 上需要兼容 SDK 35 的原生 AAPT2，可通过命令行的 `-Pandroid.aapt2FromMavenOverride=/path/to/aapt2` 指定。请勿提交本机路径。

具体验收边界见 [P1 任务书](docs/tasks/P1-001-android-foundation.md)。未经阶段验收，不进入下一阶段。
