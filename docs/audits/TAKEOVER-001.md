# TAKEOVER-001｜灵眸相机现有工程接手审计报告

| 项目 | 内容 |
|---|---|
| 任务编号 | TAKEOVER-001 |
| 审计日期 | 2026-12-31（UTC+8） |
| 审计对象 | https://github.com/giangnam728828-rgb/lingmou-ai-camera |
| 审计依据 | 《灵眸相机 LINGMOU AI CAMERA 项目接手与后续开发总方案 V3.0》 |
| 审计方式 | 只读（GitHub API + 临时克隆 + 沙箱本地构建验证） |
| 审计结论 | **PASS WITH FINDINGS**（工程质量合格，P1 流程与交付物尚未闭环，暂不能关闭 P1） |
| 仓库改动 | 无。未修改任何分支、文件、设置，未创建 PR，未合并 main |

---

## 1. 结论速览（五个问题的回答）

| 问题 | 结论 |
|---|---|
| 当前代码应从哪个分支继续？ | `feat/p1-android-foundation`，HEAD `79b041f468b7e8e9bf7cf4a24ed880e115ba5863`。`main` 仅有初始 `README.md` 与 `.gitignore`，不是完整工程。 |
| 当前 P1 是否满足验收？ | **基本满足，但不完全。** P1 任务书验收标准第 1–5 条满足；第 6 条（交付报告）缺失。P1-CLOSE-001 要求的 APK Artifact、测试报告、分支保护、正式 PR 均未完成。 |
| 是否需要补充修改？ | **需要，范围很小。** 只涉及 CI 工作流、README、一份交付报告、GitHub 分支保护设置和 PR，不涉及重写基础工程。 |
| 是否可以创建 P1 PR？ | **可以，但建议先补齐 P1-CLOSE 的补充提交后再创建**，使 PR 一次性带上审计报告、交付报告与可下载 APK。合并必须经用户批准。 |
| P2 硬件侦察如何开展？ | 新建独立诊断 APK（建议独立 Gradle 子模块 `:camera-probe`，包名 `com.lingmou.aicamera.probe`），在 vivo X300 Pro 真机上读取 Camera2 全量能力并逐镜头实测，导出 JSON/Markdown 报告回传，再据此确定 P3 相机引擎方案。详见第 8 章。 |

---

## 2. 基线核对（方案 V3.0 声明 vs 实测）

核对时间：2026-12-31 11:53–12:10（UTC+8）。

| 核对项 | 方案 V3.0 声明 | 实测结果 | 判定 |
|---|---|---|---|
| 仓库存在且为 Public | 是 | `giangnam728828-rgb/lingmou-ai-camera`，`private=false`，`visibility=public`，默认分支 `main` | 一致 |
| 仓库创建时间 / 最近推送 | 未声明 | 创建 2026-12-27 11:01:19Z，最近推送 2026-12-27 13:12:57Z（审计时无新提交） | 无新增提交 |
| `main` SHA | `de5b1c0531b2831062d7de35ba20f070d0a82646` | `de5b1c0531b2831062d7de35ba20f070d0a82646`（仅 1 个提交 Initial commit，含 `README.md`、`.gitignore`） | 一致 |
| `feat/p1-android-foundation` SHA | `79b041f468b7e8e9bf7cf4a24ed880e115ba5863` | `79b041f468b7e8e9bf7cf4a24ed880e115ba5863` | 一致 |
| 领先 main 提交数 | 3 | 3：`f5cfe4b` → `e2f0f62` → `79b041f`（另含 main 基提交 `de5b1c0`） | 一致 |
| 已有 PR | 无 | `GET /pulls?state=all` 返回空，0 个 PR | 一致 |
| 远程分支 | 未声明 | `main`、`feat/p1-android-foundation` 两个，无其他分支 | 无异常 |
| Tags / Releases | 未声明 | 均为空 | 无异常 |
| Actions 运行总数 | 未声明 | 6 次：Android CI ×3，Secret Scan ×3 | — |
| 最新 Android CI | Run `52113801445` 成功 | `52113801445`：push / `feat/p1-android-foundation` / `79b041f`，completed success；job `build` 全部步骤 success；日志 `BUILD SUCCESSFUL in 2m 41s`、`80 actionable tasks: 80 executed`；依次执行了 `:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:assembleDebugAndroidTest`、`:app:lintDebug` | 一致 |
| 最新 Secret Scan | Run `52113801391` 成功 | `52113801391`：completed success（gitleaks job） | 一致 |
| 无 APK Artifact | 是 | `GET /actions/artifacts` 共 3 个，全部为 `gitleaks-results.sarif`（6800 字节，2026-12-27），无 APK / 测试报告 / lint 报告 artifact | 一致 |
| 技术配置 | AGP 8.7.3 / Kotlin 2.0.21 / Gradle 8.9 / compileSdk 35 / minSdk 30 / targetSdk 35 / Java 17 / Compose / 单模块 `:app` / `com.lingmou.aicamera` | 逐项核对 `gradle/libs.versions.toml`、`app/build.gradle.kts`、`gradle/wrapper/gradle-wrapper.properties`，全部一致 | 一致 |
| 仓库 Secrets | 未声明 | `actions/secrets` total=0，未依赖任何仓库密钥 | 无泄露 |
| Actions 权限 | 未声明 | `enabled=true`，`allowed_actions=all`，`sha_pinning_required=false` | 见 F-08 |
| 分支保护 | 方案要求"核查分支保护状态" | `GET /branches/main/protection` → 404 `Branch not protected`；`GET /rulesets` → `[]`。`main` 与 `feat/p1-android-foundation` 均无保护 | **不符合**（F-03） |
| 合并设置 | 未声明 | squash / merge / rebase 均允许；`delete_branch_on_merge=false`；无 License | 见 F-09 / F-10 |
| 仓库内受保护文件 | 未声明 | 无 CODEOWNERS、无 PR 模板、无 Issue 模板、无 `LICENSE`、无 `.github/dependabot.yml` | 记录 |
| 历史失败 CI 是否已修复 | 未声明 | 2 次历史失败：run `52101149501`（`f5cfe4b`）AAPT 报 `Theme.DeviceDefault.DayNight.NoActionBar not found`；run `52107087182`（`e2f0f62`）`Could not load wrapper properties`。两者均已被后续提交修复，当前 HEAD 成功 | 已闭环 |

---

## 3. 工程文件与实现审查

`feat/p1-android-foundation` 共 23 个文件（`git ls-tree` 核实），结构与方案描述一致：

```
.github/workflows/android.yml        Android CI
.github/workflows/secret-scan.yml    Gitleaks 密钥扫描
README.md                            项目说明
docs/tasks/P1-001-android-foundation.md  P1 任务书
gradle/libs.versions.toml            版本目录
gradle/wrapper/*                     Wrapper（含 jar 与 SHA-256 校验）
gradlew / gradlew.bat                可执行位正确（gradlew 100755）
app/build.gradle.kts                 namespace / applicationId = com.lingmou.aicamera
app/src/main/AndroidManifest.xml     CAMERA 权限 + camera.any 特性
app/src/main/java/.../MainActivity.kt  Compose 基础界面 + 权限请求入口
app/src/main/java/.../ui/theme/Theme.kt
app/src/main/res/...                 应用名"灵眸相机"、主题、图标、data_extraction_rules
app/src/test/.../ProjectIdentityTest.kt    JVM 单元测试（1 条）
app/src/androidTest/.../MainActivityTest.kt  Compose 仪器测试（2 条）
```

关键审查要点：

1. **Wrapper**：`gradle-wrapper.properties` 指定 `gradle-8.9-bin.zip` 并带 `distributionSha256Sum` 校验；`gradlew` 为 8.9 官方脚本（含权限位）；`gradle-wrapper.jar` 可正常解压（43,504 字节，`unzip -t` 无错误）。
2. **构建配置**：`org.gradle.jvmargs=-Xmx2048m`；`compileSdk 35 / minSdk 30 / targetSdk 35`；Java/Kotlin 目标 17；`buildFeatures { compose = true; buildConfig = true }`；`lint { abortOnError = true }`；`testOptions.unitTests.isReturnDefaultValues = true`；仓储仅 `google()` + `mavenCentral()`，`FAIL_ON_PROJECT_REPOS`。
3. **Manifest**：声明 `CAMERA` 权限、`camera.any`（required=true）与 `camera`/`autofocus`（required=false）；`allowBackup=false`、`dataExtractionRules` 全量排除云备份与设备迁移；单一入口 `MainActivity`，无其他权限、无网络权限。符合"最小权限"要求。
4. **界面**：`CameraShell` 明确展示"P1 基础工程 · 尚未开放拍摄 / 相机引擎：P3 接入 Camera2 / AI 分析：P4 接入本地视觉分析"，含相机权限按钮与"查看降级策略"按钮；未宣称任何相机能力，符合 P1 边界。
5. **测试**：JVM 单测 1 条（断言 `BuildConfig.APPLICATION_ID == "com.lingmou.aicamera"`）；Compose 仪器测试 2 条（界面显示、降级策略文案可点击）。源码齐全，但覆盖极薄，且仪器测试未在任何设备上执行过（见 F-06）。
6. **CI（android.yml）**：触发 `push`（main、feat/**）与 `pull_request`（main）；`permissions: contents: read`；步骤含 JDK 17 (temurin)、`gradle/actions/setup-gradle@v4`、Wrapper 校验（`grep -Fx 'Gradle 8.9'`）、单条 Gradle 命令执行测试/lint/两个 APK 构建。**无 `upload-artifact` 步骤、无测试报告输出**。
7. **Secret Scan（secret-scan.yml）**：`gitleaks/gitleaks-action@v2`，`fetch-depth: 0`，`contents: read`，在 push 与 PR 上运行，3 次运行均成功，未发现密钥。未向 Code Scanning 上传 SARIF（缺少 `security-events: write`），仅作为 artifact 留存。
8. **`git diff --check main..feat/p1-android-foundation`**：exit 0，无空白/冲突标记问题。
9. **提交规范与签名**：3 个提交信息符合 `feat(p1):` / `fix(p1):` 前缀；`e2f0f62` 的 gpg 状态为 `E`（无法校验签名），其余为 `N`（未签名）——非阻塞，记录即可。

### 3.1 P1 任务书验收标准逐条核对

| # | 验收标准 | 结果 | 证据 |
|---|---|---|---|
| 1 | Kotlin + Jetpack Compose + 独立 `applicationId = com.lingmou.aicamera` | PASS | `app/build.gradle.kts`；`aapt2 dump badging` 实测 `package: name='com.lingmou.aicamera'` |
| 2 | 可复现 Wrapper、Manifest、独立应用名、基础图标、相机权限 | PASS | Wrapper SHA-256 校验 + 本地 `./gradlew --version` 输出 Gradle 8.9；Manifest 有 CAMERA；badging 显示 `application-label:'灵眸相机'` |
| 3 | Compose 基础界面表达 P1 状态、权限入口、AI 降级入口 | PASS | `MainActivity.kt` 中三处均存在，仪器测试覆盖降级入口 |
| 4 | 至少有 JVM 单元测试和 Android Compose 测试源码 | PASS（有源码，覆盖薄） | `ProjectIdentityTest.kt` 1 条；`MainActivityTest.kt` 2 条 |
| 5 | Actions 含单元测试、lint、Debug APK 构建和密钥扫描 | PASS | `android.yml` 单条命令包含四类任务且 CI 成功；`secret-scan.yml` 成功 |
| 6 | 交付报告明确记录本机是否具备 Android SDK 及未运行验证项 | **FAIL** | 仓库内无 P1 交付/验收报告，仅 README 提到仪器测试的运行方式，无交付记录 |

---

## 4. 本地复现验证

审计方在隔离沙箱中按 CI 等价条件进行了本地复现（只读克隆，不改仓库）：

| 项 | 内容 |
|---|---|
| 沙箱环境 | Linux x86_64，5 vCPU / 8 GB RAM；OpenJDK 20（Zulu 20.28+85-CA，build 20+36；CI 使用 Temurin 17，仓库源码/字节码目标为 Java 17，本次为运行期 JDK 版本差异） |
| Android SDK | 本地安装 cmdline-tools 11076708、`platforms;android-35`、`build-tools;35.0.0`、`platform-tools 37.0.3` |
| Wrapper | `./gradlew --version` → Gradle 8.9，发行包 SHA-256 校验通过 |
| 复现命令 | `./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest --stacktrace` |
| 退出码 / 耗时 | `exit=0`，`BUILD SUCCESSFUL in 1m 37s`，`80 actionable tasks: 50 executed, 30 up-to-date` |
| 产物 | `app/build/outputs/apk/debug/app-debug.apk`（24 MB，debug 签名，Android Debug 证书）；`app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`（2.1 MB） |
| 单元测试 | `ProjectIdentityTest` 1 条，0 失败 / 0 跳过（`app/build/test-results/testDebugUnitTest/*.xml` 核实） |
| Lint | `0 errors, 3 warnings`；3 条均为同一项 `GradleDependency`：`androidx.compose.ui:ui-test-manifest` 1.7.5 可更新到 1.7.6（非错误） |
| APK 元数据 | `aapt2 dump badging`：`name='com.lingmou.aicamera'`、`versionCode=1`、`versionName=0.1.0`、`minSdk=30`、`targetSdk=35`、`uses-permission: android.permission.CAMERA`、`application-label:'灵眸相机'` |
| 构建后工作区 | `git status --porcelain` 为空，构建未污染版本库 |

**未执行项（明确标记）：**

- `connectedDebugAndroidTest`：**未执行**。沙箱无真实 Android 设备，且无 `/dev/kvm` 无法运行硬件加速模拟器；CI 亦未配置模拟器/真机测试。仓库目前只有"测试 APK 编译成功"的证据，**没有任何在真实手机上运行仪器测试或安装 APK 的记录**。
- 未在 vivo X300 Pro 上安装测试（本地无该设备，属 P2 及后续实机验收范围）。
- 沙箱网络对 Maven Central 的 Java TLS 连接存在不稳定（需 `-Djava.net.preferIPv4Stack=true -Dhttps.protocols=TLSv1.2` 才能完成依赖下载），属沙箱环境问题，与工程无关；GitHub Actions runner 上无此问题（CI 记录成功）。

---

## 5. 审计发现（Findings）

### Blocking（关闭 P1 / 创建 PR 前必须处理）

| ID | 级别 | 发现 | 证据 | 建议动作 |
|---|---|---|---|---|
| F-01 | Blocking | **缺少 P1 交付/验收报告**，P1 任务书验收标准第 6 条未满足 | `docs/` 下仅有 `tasks/P1-001-android-foundation.md`；无交付报告文件 | P1-CLOSE 新增交付报告：命令、退出码、SDK 情况、未运行项、CI 记录 |
| F-02 | Blocking | **CI 未上传 APK Artifact，也无测试/Lint 报告产物**（P1-CLOSE 明确要求"完善 APK Artifact 上传""确认测试报告及失败处理"） | `android.yml` 无 `upload-artifact`；远端 artifacts 只有 3 个 `gitleaks-results.sarif` | 在 `android.yml` 增加 `actions/upload-artifact@v4` 上传两个 APK 与测试/Lint 报告，并用 `if: always()` 保证失败时仍保留诊断产物 |
| F-03 | Blocking | **`main` 没有任何分支保护 / Ruleset**，任何人都可直接 push 或强推，违反"禁止直接向 main 提交代码"的制度要求 | `GET /branches/main/protection` → 404；`GET /rulesets` → `[]` | 为 `main` 设置保护/Ruleset：必须 PR、必须通过 `build` 与 `gitleaks` 检查、禁止强推与删除、包含管理员；可选 `delete_branch_on_merge` |
| F-04 | Blocking | **尚无 P1 正式 PR**，P1-CLOSE 交付物缺位 | `GET /pulls?state=all` 为空 | 补齐 F-01/F-02 后创建 `feat/p1-android-foundation → main` 的 PR，等待用户批准再合并（禁止自行合并） |

### Should-fix（建议在 P1-CLOSE 或紧接着的阶段处理，不阻塞 P1 关闭）

| ID | 级别 | 发现 | 建议动作 |
|---|---|---|---|
| F-05 | Should | README 未说明 CI 产物下载方式、PR 流程、分支保护与"仪器测试未执行"的现状 | P1-CLOSE 更新 README 对应章节 |
| F-06 | Should | 测试覆盖薄：JVM 单测仅 1 条；Compose 仪器测试 2 条从未在真实设备/模拟器运行，CI 也不运行仪器测试 | P1 交付报告明确标注"未执行"；是否在 CI 加模拟器仪器测试由用户决定（耗时长，可选，不进 P1 必需范围） |
| F-07 | Should | 权限 UX 缺少"永久拒绝后前往系统设置"的引导，且界面中文文案硬编码在 `MainActivity.kt` 未进 `strings.xml`；`shouldShowRequestPermissionRationale` 未使用 | P1 仅要求权限入口，不阻塞；建议在 P3 正式相机权限流程一并处理，P1-CLOSE 可只做文案资源化（可选） |
| F-08 | Should | Actions 允许全部 Action 且未要求 SHA 固定（`allowed_actions=all`, `sha_pinning_required=false`）；CI 日志尾部有 Node 20 弃用警告（`checkout@v4`、`setup-java@v4`、`setup-gradle@v4` 被强制在 Node 24 运行），不失败 | 记录在案；可在 P1-CLOSE 之后统一决定是否 pin SHA / 升级 action 版本（方案要求不随意改依赖；工作流动作升级需单独说明） |
| F-09 | Should | 应用图标为单一 `vector` drawable（`@drawable/ic_lingmou_launcher`），未提供 Android 8+ 自适应图标（`mipmap-anydpi-v26` + 前景/背景层），部分启动器上显示可能被裁切 | 不阻塞 P1；可在 P1-CLOSE 作为小修（不改包名/技术栈）或延后到 P8 统一视觉 |
| F-10 | Should | `ui-test-manifest` 版本 1.7.5 与 Compose BOM `2024.12.01` 对应的 `ui 1.7.6` 存在补丁级不一致（Lint 3 条警告来源） | 按方案"不随意升级依赖"，暂保留基线；在交付报告中登记为已知警告，是否对齐到 1.7.6 由用户决定 |
| F-11 | Should | 仓库无 `LICENSE`；Public 仓库无许可证时他人使用/再分发的法律状态不明确 | 由用户决定是否添加许可证（P1 未要求，不阻塞） |

### Note（记录即可）

| ID | 内容 |
|---|---|
| F-12 | 历史 2 次 CI 失败均已由后续提交修复并记录在提交历史中，当前基线可复现，无需回退 |
| N-01 | Secret Scan 目前仅上传 SARIF artifact，未上传 GitHub Code Scanning（缺 `security-events: write`）；3 次扫描结果成功，无密钥泄露。保持现状可接受 |
| N-02 | 仓库无 Issue/PR 模板、无 CODEOWNERS、无 Dependabot，P1 不要求；后续阶段可按需补充 |
| N-03 | 无 `docs/reports/`、`docs/audits/` 目录约定，建议从 P1-CLOSE 起建立 `docs/reports/` 存放各阶段交付报告，`docs/audits/` 存放审计报告 |

---

## 6. 对 P1-CLOSE-001 的执行建议

**分支策略**：直接在现有 `feat/p1-android-foundation`（基线 `79b041f468b7e8e9bf7cf4a24ed880e115ba5863`）追加 P1-CLOSE 提交，不重写已有 3 个提交。PR 从该分支 → `main`，一次合并完整基础工程与关项补丁。**不新建其他分支、不动 main、不合并。**

**允许修改范围（最小集）**：

1. `.github/workflows/android.yml`：新增 artifact 上传步骤（见下），可选 `--continue` 或拆分步骤以保证失败时报告仍产出；保持既有触发条件、权限与任务不变。
2. `README.md`：补充 CI 产物下载、PR 流程、分支保护说明、真机测试现状。
3. `docs/reports/P1-CLOSE-001-delivery-report.md`（新增）：命令、退出码、本地/CI 证据、未运行项（`connectedDebugAndroidTest`）、已知警告。
4. `docs/audits/TAKEOVER-001.md`（可选，将本报告纳入仓库归档）。
5. （可选，非必需）`strings.xml` + `MainActivity.kt` 文案资源化；`res/mipmap-anydpi-v26` 自适应图标。若做，须单独列出并验证 lint/test 仍通过。

**禁止修改范围**：`applicationId`、namespace、包名；AGP/Kotlin/Gradle/SDK 版本；依赖版本（含 `ui-test-manifest`，除非用户单独批准）；Manifest 新增权限；删除/重写现有工程文件；接入 Camera2 / AI / 网络；直接 push 到 `main`。

**`android.yml` 建议追加（草案，不改变现有步骤语义）**：

```yaml
      - name: Upload APK artifacts
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: lingmou-debug-apks
          path: |
            app/build/outputs/apk/debug/app-debug.apk
            app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
          if-no-files-found: error
          retention-days: 14

      - name: Upload test and lint reports
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: test-lint-reports
          path: |
            app/build/reports/tests/testDebugUnitTest
            app/build/test-results/testDebugUnitTest
            app/build/reports/lint-results-debug.html
            app/build/reports/lint-results-debug.txt
          if-no-files-found: warn
          retention-days: 14
```

> 注：Gradle 步骤当前为单条命令，若前序任务失败后续任务不会执行；如希望"失败时也能拿到 APK/报告"，可在 Gradle 命令加 `--continue` 或拆分步骤。该改动需在任务书中显式授权，并在 PR 中说明影响。

**GitHub 设置操作（需在 PR 创建前或同时完成，建议用户通过 API 或 UI 执行，并记录在交付报告）**：

- `main` 保护（Ruleset 或 classic branch protection 二选一）：
  - 要求通过 PR 才能合并（`required_approving_review_count: 0`，允许单人项目自合并但仍禁止直推）；
  - 必需状态检查：`build`（Android CI）与 `gitleaks`（Secret Scan）；
  - 禁止 force push、禁止删除 `main`；
  - `include administrators`（enforce admins）开启，落实"禁止直接向 main 提交"。
- 可选：`delete_branch_on_merge=true`；`allowed_actions` 收紧为 `selected`（保留本次工作流用到的 action）。
- 注意：GitHub 上 `main` 的保护与 Ruleset 是仓库外配置，不属于代码提交；需在审计/交付报告中记录配置前后截图或 API 返回。

**PR 交付要求**：

- 标题建议：`P1: Android foundation + close-out (CI artifacts, delivery report, branch protection)`；
- 描述必须包含：TAKEOVER-001 审计结论（PASS WITH FINDINGS）、P1 验收标准 1–6 逐条结果、本地复现命令与退出码、CI 运行链接、artifact 名称与大小、`connectedDebugAndroidTest` **未执行**标记、已知 Lint 警告、未决事项（F-07/F-08/F-09/F-10/F-11）；
- PR 触发 CI 后确认两个检查（Android CI、Secret Scan）通过，并核对 artifact 可下载；
- 合并动作等待用户明确批准，编码 AI 不得自行合并。

**验收标准（P1-CLOSE-001）**：

1. PR 存在且 CI 两个工作流均成功（PR head 上）；
2. `lingmou-debug-apks` artifact 可下载，其中 `app-debug.apk` 包名/版本/权限与基线一致；
3. `test-lint-reports` artifact 可下载，单测与 Lint 结果可见；
4. 仓库内存在 P1 交付报告与（可选）TAKEOVER-001 审计归档；
5. `main` 保护/Ruleset 生效（API 或 UI 可验证）；
6. `connectedDebugAndroidTest` 未执行的事实被明确记录，不做任何"已通过"表述；
7. 用户批准后才执行合并。

---

## 7. P2-X300-CAPABILITY-001 开展建议

**定位**：本阶段不写正式摄影功能，只做硬件能力侦察；不改动 P3+ 的相机引擎。

**交付形态（建议）**：

- 新增独立 Gradle 子模块 `:camera-probe`（`settings.gradle.kts` 增加 include），独立 `applicationId = "com.lingmou.aicamera.probe"`、独立 launcher 图标，只做诊断。不污染主 app 的 `com.lingmou.aicamera`，便于在 X300 Pro 上单独安装/卸载。
- 备选（若不希望新增 Gradle 子模块）：在 `:app` 的 debug buildType 中增加一个仅 debug 可见的诊断入口。取舍：子模块隔离更彻底、后续可单独删除；需在 P2 任务书中明确允许新增模块、新增 applicationId（仅 probe 包名，非主包）。
- 权限仅 `CAMERA`；**不申请网络权限**；所有结果保存在 app 私有目录，通过 `MediaStore`/SAF 导出到 Downloads，同时提供一键文本分享；不写 JPEG 到调试日志。

**检测内容（全部来自 `CameraManager` / `CameraCharacteristics` / `CaptureRequest` / `CaptureResult` / `CameraExtensionCharacteristics`（API 31+）实际查询，不凭机型猜测）**：

1. 设备信息：`Build.MANUFACTURER/MODEL/DISPLAY/FINGERPRINT`、`Build.VERSION.RELEASE/SDK_INT`、相机服务相关系统属性（可读的）。
2. 摄像头清单：`CameraManager.cameraIdList`；每个 id 的 `LENS_FACING`、`INFO_SUPPORTED_HARDWARE_LEVEL`、`physicalCameraIds`（API 28+）、`getPhysicalCameraCharacteristics(id)`（API 28+）、`REQUEST_AVAILABLE_CAPABILITIES`（`BACKWARD_COMPATIBLE`、`RAW`、`LOGICAL_MULTI_CAMERA`、`ULTRA_HIGH_RESOLUTION_SENSOR`、`CONSTRAINED_HIGH_SPEED_VIDEO` 等）、`CameraCharacteristics.getKeys()` 全量 key 列表（用于发现厂商 vendor tag，如 `com.vivo.*` / `com.mediatek.*`，仅记录是否暴露，不假设可用）。
3. 传感器与镜头：`SENSOR_INFO_PHYSICAL_SIZE`、`SENSOR_INFO_PIXEL_ARRAY_SIZE`、`SENSOR_INFO_ACTIVE_ARRAY_SIZE`、`SENSOR_INFO_ORIENTATION`、`LENS_INFO_AVAILABLE_FOCAL_LENGTHS`、`LENS_INFO_AVAILABLE_APERTURES`、`LENS_INFO_MINIMUM_FOCUS_DISTANCE`、`LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION`、`FLASH_INFO_AVAILABLE`、`SCALER_STREAM_CONFIGURATION_MAP` 支持的预览/拍照尺寸。
4. 曝光/对焦/色彩能力：`CONTROL_AF_AVAILABLE_MODES`、`CONTROL_AF_REGIONS` 支持、`CONTROL_AE_AVAILABLE_MODES`、`CONTROL_AE_COMPENSATION_RANGE/STEP`、`SENSOR_INFO_SENSITIVITY_RANGE`（ISO 范围）、`SENSOR_INFO_EXPOSURE_TIME_RANGE`（快门范围）、`CONTROL_AWB_AVAILABLE_MODES`、`CONTROL_AE_ANTIBANDING_AVAILABLE_MODES`、`CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES`、`CONTROL_MODE` 支持情况。
5. 可用 `CaptureRequest` key 与 `CaptureResult` key 清单（以全量 key 列表 ∩ `CameraCharacteristics.REQUEST_AVAILABLE_CHARACTERISTICS_KEYS`? 实际读取各 key 是否在 characteristics keys 集合中存在/可读；`CaptureResult` keys 通过实际拍摄后 `CaptureResult` 可见 key 统计，不凭空列举）。
6. HDR / 扩展能力：`REQUEST_AVAILABLE_CAPABILITIES`、`CONTROL_AE_AVAILABLE_MODES`、API 31+ 的 `CameraExtensionCharacteristics.getSupportedExtensions()`（夜间/散景等扩展，仅记录系统是否声明支持，不等同于 vivo 专有算法）；`RAW` 能力单独标注。
7. 运行实测（逐 cameraId，串行，某一时刻只开一个相机；设置超时与异常捕获）：
   - `openCamera` 是否成功、失败异常码（`CAMERA_IN_USE`、`MAX_CAMERAS_IN_USE`、`CAMERA_DISCONNECTED`、`CAMERA_DEPTH` 等）；
   - 打开 `ImageReader`（`YUV_420_888` 预览 + `JPEG` 拍照），`setRepeatingRequest` 预览是否出帧、`capture` 是否能拿到 JPEG 并校验非空；
   - 尝试 `physicalCameraIds` 中每个物理 id 单独 `openCamera`（记录是否被拒）；
   - 自动对焦触发、AE 补偿设置、手动 ISO/快门（`CONTROL_MODE` 切 OFF + `SENSOR_SENSITIVITY` / `SENSOR_EXPOSURE_TIME`）、变焦（`SCALER_CROP_REGION` 与 `CONTROL_ZOOM_RATIO` API 30+）、镜头切换（同一 session 重建/不同 id 切换）是否可用；
   - 拍摄后读取 `CaptureResult`：`SENSOR_EXPOSURE_TIME`、`SENSOR_SENSITIVITY`、`CONTROL_AE_STATE`、`CONTROL_AF_STATE`、`LENS_STATE`、`SCALER_CROP_REGION`、`CONTROL_AE_EXPOSURE_COMPENSATION` 等实际生效值并与请求值对比；
   - 记录失败项与错误码，不把"请求成功"当作"生效成功"。
8. 输出：`probe-report-<timestamp>.json`（原始数据）+ 自动汇总的 `probe-summary-<timestamp>.md`（摄像头清单、能力矩阵、实测结果、异常清单），在 app 内显示并可一键导出/分享；报告随设备型号与系统版本标记保存。

**执行流程**：用户将 probe APK 安装到 X300 Pro（adb 或文件传输）→ 授权相机 → 点击"开始检测"（逐颗镜头，总时长约 1–2 分钟，期间屏幕常亮）→ 导出 JSON/MD 回传 → 主管 AI 生成正式《X300 Pro 相机硬件能力报告》《三摄测试报告》《可用参数表》《不可用功能清单》《技术风险报告》《相机引擎设计建议》。

**禁止事项**：不得在没有实测数据时写入任何"X300 Pro 支持三摄/支持某焦段/支持 vivo 影像芯片算法"的结论；不得申请与探测无关的权限；不得把原始照片上传或写入普通日志；不得在 probe 中写死"预期结果"。

**前置条件与风险**：需要一台 vivo X300 Pro 实机（USB 调试或 ADB 安装，Android 版本以实机 `Build` 为准；项目 `minSdk 30 / targetSdk 35` 可安装运行，但 Android 16 的行为差异需以实测为准）；`vivo` 可能对第三方 `cameraIdList` 暴露全部或部分后摄、可能禁止单开某些物理镜头、可能不开放厂商 vendor tag，均需以实测为准；"三颗后置摄像头"这一方案描述本身尚未实测验证，P2 报告中以 `cameraIdList` 与物理 id 的实际结果为准。

---

## 8. 风险与安全提醒

1. **⚠️ 令牌泄露（最高优先级安全事项）**：本次请求中提供的 GitHub Personal Access Token（`ghp_...`，40 位 classic token）已出现在对话文本中，应视为**已泄露**。建议用户**立即在 GitHub → Settings → Developer settings → Personal access tokens 吊销该令牌并重新生成**；新令牌使用最小权限（Fine-grained PAT，仅限本仓库的 Contents / Pull requests / Actions 所需权限，或 classic token 仅勾选 `repo` + `workflow`，并设置最短有效期），不要把 token 写入仓库文件、任务书、README、提交信息或聊天记录。审计方使用该令牌仅完成了只读 API 查询与临时克隆，未做任何写操作；临时存放令牌的文件已在审计结束时删除，克隆仓库的 remote URL 已还原为不含凭证的地址。
2. **能力预期风险**：方案中的"三颗后置摄像头""可用参数"目前均无实测依据；vivo 对第三方开放的限制是 P2 的核心验证对象，P3 设计必须以 P2 实测结果为准，不得提前承诺"调用三摄""调用 vivo 专有影像芯片算法"。
3. **流程风险**：当前 `main` 可被直接推送、Actions 允许所有 Action 且未 pin SHA；在 P1-CLOSE 设置分支保护之前，任何脚本或误操作都可能污染 `main`，建议在创建 P1 PR 前先完成保护设置。
4. **实机验收边界**：CI 成功与本地构建成功均**不等于**真机验收；截至本报告，没有任何真机安装、仪器测试或拍摄验证记录。P3 起的实机验收必须在 vivo X300 Pro 上执行并留痕。

---

## 9. 审计证据索引

- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- `main`：https://github.com/giangnam728828-rgb/lingmou-ai-camera/commit/de5b1c0531b2831062d7de35ba20f070d0a82646
- 开发分支 HEAD：https://github.com/giangnam728828-rgb/lingmou-ai-camera/commit/79b041f468b7e8e9bf7cf4a24ed880e115ba5863
- Android CI（成功）：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52113801445
- Secret Scan（成功）：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52113801391
- 历史失败 Android CI：run `52101149501`（AAPT 主题资源错误）、run `52107087182`（Wrapper properties 错误），均已修复
- 关键文件（基线提交）：`README.md`、`docs/tasks/P1-001-android-foundation.md`、`.github/workflows/android.yml`、`.github/workflows/secret-scan.yml`、`app/build.gradle.kts`、`gradle/libs.versions.toml`、`app/src/main/java/com/lingmou/aicamera/MainActivity.kt`
- 本地复现记录（审计沙箱，2026-12-31）：`/tmp/local_build3.log`（临时日志，不入库）；结论见第 4 章

---

**审计状态：PASS WITH FINDINGS**

下一动作：等待用户批准 **P1-CLOSE-001** 任务书（见《P1-CLOSE-001 任务书草案》），批准后按第 6 章执行；本报告仅归档与决策用，不改动仓库。
