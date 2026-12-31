# 灵眸相机｜LINGMOU AI CAMERA

独立 Android AI 摄影应用，使用 Kotlin、Jetpack Compose 和 Camera2 构建。

## 项目边界

- 独立仓库、独立 `applicationId`：`com.lingmou.aicamera`
- 不调用或跳转 vivo 系统相机代替自身取景和拍摄流程
- AI 推理与相机控制分离，AI 异常时保留传统相机降级能力
- 默认本地分析优先，不默认上传用户照片
- vivo X300 Pro 的硬件能力以真实设备检测为准，未验证能力不作完成声明

## 当前阶段

当前为 **P2｜vivo X300 Pro 相机能力侦察（诊断工具）**。P1 基础工程已合并到 `main`（PR #1）。

### 已建立

- 正式应用模块 `:app`：Kotlin + Jetpack Compose 工程骨架、独立包名、应用名称、图标和相机权限入口（P1 基础工程，不含正式拍摄功能）
- 独立诊断应用模块 `:camera-probe`：`applicationId = com.lingmou.aicamera.probe`，应用名“灵眸相机能力诊断”，仅使用 Android 公开 Camera2 API 读取能力并执行用户主动触发的预览/JPEG/AF/手动曝光/RAW 测试，可导出 JSON 与 Markdown 报告（详见 `camera-probe/`）
- Gradle Wrapper、版本目录、JVM/Compose 测试入口
- Android CI、Debug 构建、lint 和密钥扫描工作流
- P1 任务书与收尾交付报告：`docs/tasks/P1-001-android-foundation.md`、`docs/reports/P1-CLOSE-001-delivery-report.md`
- P2 任务书：`docs/tasks/P2-X300-CAPABILITY-001.md`
- P2 交付报告：`docs/reports/P2-X300-CAPABILITY-001-delivery-report.md`

### 尚未完成

- P2 vivo X300 Pro 真机能力验证（需用户在真机安装诊断 APK 并导出报告，见交付报告“真机未执行项目”）
- P3 Camera2 预览和拍摄引擎
- P4 及后续 AI 摄影能力

> 当前正式 APP（`:app`）仍不包含 Camera2 取景、镜头切换、AI 分析或一键拍摄；`:camera-probe` 仅为诊断工具，不进入正式拍摄流程。

## 模块说明

| 模块 | 包名/applicationId | 应用名 | 说明 |
| --- | --- | --- | --- |
| `:app` | `com.lingmou.aicamera` | 灵眸相机 | 正式应用（P1 基础工程） |
| `:camera-probe` | `com.lingmou.aicamera.probe` | 灵眸相机能力诊断 | P2 相机能力诊断工具，独立安装、独立运行 |

诊断工具隐私边界：数据仅在本机采集；不上传照片；不需要互联网（Manifest 未声明 `INTERNET` 权限）；测试图片仅保存在应用私有目录；报告不包含 IMEI、序列号、Android ID 等设备唯一标识。

## 本地开发

使用 JDK 17 和 Android SDK 35。通过 `ANDROID_HOME` 或本机 `local.properties` 中的 `sdk.dir` 指定 SDK 路径。仓库自带 Gradle 8.9 Wrapper，首次下载会校验发行包的 SHA-256。

```bash
./gradlew --version
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :camera-probe:testDebugUnitTest :camera-probe:lintDebug :camera-probe:assembleDebug
```

如果工作目录禁止直接执行脚本，可改用 `sh ./gradlew`。在 Linux ARM64 上需要兼容 SDK 35 的原生 AAPT2，可通过命令行的 `-Pandroid.aapt2FromMavenOverride=/path/to/aapt2` 指定。请勿提交本机路径。

## CI 与测试

Android CI（`.github/workflows/android.yml`）在 push 到 `main` / `feat/**` 以及指向 `main` 的 Pull Request 上运行，执行：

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

设备端仪器测试（`connectedDebugAndroidTest`）不在 CI 中运行，需要连接并授权 Android 设备或启动模拟器后手动执行。**截至 P2 开发完成，`connectedDebugAndroidTest` 未在真实设备或模拟器上执行**；CI 成功仅代表单元测试、lint 与 APK 编译通过，不代表仪器测试、真机能力或拍摄验收通过。

## Artifact 下载

每次 Android CI 运行上传以下 Artifact（保留 **14 天**；上传步骤使用 `if: always()`，Gradle 失败时也尽力保留已生成产物）：

| Artifact 名称 | 内容 |
| --- | --- |
| `lingmou-debug-apks` | 正式 APP：`app/build/outputs/apk/debug/app-debug.apk`、`app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`（缺失时上传报错） |
| `test-lint-reports` | 正式 APP：单元测试报告与 Lint 报告（HTML/TXT） |
| `lingmou-camera-probe-debug-apk` | 诊断 APP：`camera-probe/build/outputs/apk/debug/camera-probe-debug.apk`（P2 新增） |
| `camera-probe-test-lint-reports` | 诊断 APP：单元测试报告与 Lint 报告（P2 新增） |

下载方式（任选其一）：

- 打开对应 Actions 运行页面，在页面底部 **Artifacts** 区域下载；
- 命令行：`gh run download <run-id> -n lingmou-camera-probe-debug-apk`（或其他 Artifact 名称）；
- REST API：`GET /repos/giangnam728828-rgb/lingmou-ai-camera/actions/runs/<run-id>/artifacts` 获取下载地址（需认证）。

`Secret Scan` 工作流（`.github/workflows/secret-scan.yml`）同样在 push 与 PR 上运行，产物 `gitleaks-results.sarif` 由 gitleaks action 上传。

## PR 与分支保护

- `main` 分支受保护：**必须通过 Pull Request 合并**；合并前必须通过必需检查 `build`（Android CI）与 `gitleaks`（Secret Scan）；**禁止 force push 与删除分支**；`enforce_admins` 为开启状态，管理员同样受保护规则约束。
- 开发在独立分支（`feat/...`）进行，不直接向 `main` 提交。
- 项目采用单人维护模式，不要求独立审批人；PR 由用户批准后合并，编码 AI 不得自行合并。
- PR 描述需包含：变更范围、测试命令与结果、未验证项、风险与影响。

## 已知未验证项与警告

- `connectedDebugAndroidTest` 未在真机/模拟器执行（无可用设备）。
- `:camera-probe` 的预览、JPEG、AF、手动曝光/ISO、RAW 运行时测试尚未在 vivo X300 Pro 真机上运行，相关结果以真机导出报告为准；无真机数据前不得宣称任何机型能力。
- 正式 APP Lint：CI 报告 `0 errors, 28 warnings`（多为依赖/AGP 有新版本的提示，另有 `OldTargetApi`）；诊断 APP Lint：`0 errors, 0 warnings`（本地验证）。均为非阻塞提示，按基线保留，不擅自升级依赖。
- 仓库暂无 `LICENSE`（用户决定暂不添加）。

具体验收边界见各阶段任务书（`docs/tasks/`）与交付报告（`docs/reports/`）。未经阶段验收，不进入下一阶段。
