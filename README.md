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

已建立 Kotlin + Jetpack Compose 工程骨架、独立包名/图标/权限入口、Gradle Wrapper、测试入口、Android CI、密钥扫描和 P1 任务书。

尚未完成：P2 vivo X300 Pro 硬件侦察、P3 Camera2 预览引擎和 P4 及后续 AI 摄影能力。

## 本地开发

需要 JDK 17、Android SDK 35 和可用的 Android 构建环境：

```bash
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
```

具体验收边界见 `docs/tasks/P1-001-android-foundation.md`。未经阶段验收，不进入下一阶段。
