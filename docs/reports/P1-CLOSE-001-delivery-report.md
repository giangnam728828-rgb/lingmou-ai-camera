# P1-CLOSE-001｜P1 基础工程收尾交付与验收报告

| 项目 | 内容 |
|---|---|
| 任务编号 | P1-CLOSE-001 |
| 报告日期 | 2026-12-31（UTC+8） |
| 仓库 | https://github.com/giangnam728828-rgb/lingmou-ai-camera |
| 开发分支 | `feat/p1-android-foundation` |
| 任务基线 SHA | `79b041f468b7e8e9bf7cf4a24ed880e115ba5863` |
| 目标分支 | `main`（基线 `de5b1c0531b2831062d7de35ba20f070d0a82646`） |
| 正式 PR | 见 GitHub Pull requests 页面（`feat/p1-android-foundation` → `main`），由本次交付消息提供地址 |
| 审计状态 | **待独立审计**（主管 AI 尚未审计；未合并 main，不宣称 P1 最终验收通过） |

---

## 1. 要求完成情况

| # | 本次要求 | 状态 | 证据 |
|---|---|---|---|
| 1 | 编写 P1 正式交付与验收报告 | 完成 | 本文件 |
| 2 | Android CI 上传 Debug APK | 完成 | `.github/workflows/android.yml` 步骤 `Upload debug and androidTest APK artifacts`；运行 `52899752373` 步骤 7 成功 |
| 3 | 上传单元测试报告 | 完成 | Artifact `test-lint-reports`，含 `test-results/testDebugUnitTest/TEST-com.lingmou.aicamera.ProjectIdentityTest.xml` 与 HTML 报告 |
| 4 | 上传 Lint 报告 | 完成 | 同上 Artifact，含 `reports/lint-results-debug.html` 与 `.txt` |
| 5 | Artifact 保留期限 | 完成 | 两份 Artifact 均 `retention-days: 14`；实际到期时间 `2027-01-14T04:17:43Z` / `04:17:44Z` |
| 6 | 失败时尽量保留诊断产物 | 完成 | Gradle 步骤增加 `--continue`；两个上传步骤均为 `if: always()`；APK 缺失时 `if-no-files-found: error`，报告缺失时 `warn` |
| 7 | 更新 README（构建、测试、Artifact 下载、PR 流程） | 完成 | `README.md` 新增/更新"CI 与测试""Artifact 下载""PR 与分支保护""已知未验证项与警告" |
| 8 | 检查 Actions 权限和第三方 Action 安全配置 | 完成；并修复 PR 事件下 Secret Scan 缺少 `GITHUB_TOKEN` 的失败 | 第 4.2、4.3 节 |
| 9 | main 分支保护的具体配置证据或建议 | 完成（已实际配置） | 第 5 节的 API 设置返回与复核证据 |
| 10 | 创建 feat → main 的正式 PR | 完成 | PR 地址见交付消息；PR 未合并 |

未做事项（按指令）：未添加 LICENSE；未做 UI 改造；未开发 Camera2 / AI；未升级 Gradle、Kotlin 或任何依赖；未直接修改 `main`；未合并 PR。

---

## 2. 修改文件清单

相对任务基线 `79b041f` 的变更（本次 P1-CLOSE-001 提交）：

| 文件 | 变更 | 说明 |
|---|---|---|
| `.github/workflows/android.yml` | 修改 | Gradle 步骤增加 `--continue`；新增两个 `actions/upload-artifact@v4` 上传步骤（`if: always()`、14 天保留） |
| `.github/workflows/secret-scan.yml` | 修改（最小修正） | 为 gitleaks 步骤传入 `GITHUB_TOKEN`，工作流权限增加 `pull-requests: read`（PR 事件扫描必需；原配置在 PR 上失败，见 4.3） |
| `README.md` | 修改 | 补充构建与测试、CI/Artifact 下载、PR/分支保护、已知未验证项与警告 |
| `docs/audits/TAKEOVER-001.md` | 新增 | 归档 TAKEOVER-001 只读接手审计报告 |
| `docs/reports/P1-CLOSE-001-delivery-report.md` | 新增 | 本交付报告 |

未改动：`app/**` 全部源码与资源、`app/build.gradle.kts`、`gradle/libs.versions.toml`、`gradle/wrapper/**`、`settings.gradle.kts`、`build.gradle.kts`、`gradle.properties`、`docs/tasks/P1-001-android-foundation.md`。

PR 整体（`main..feat/p1-android-foundation`）在基线 3 个提交之上新增本报告所在提交及后续报告更新提交，未重写任何历史提交。

---

## 3. 本地验证

**环境**：Linux x86_64 审计沙箱（5 vCPU / 8 GB）；OpenJDK 20（Zulu 20.28+85-CA，build 20+36）；Android SDK 35（`platforms;android-35`、`build-tools;35.0.0`、`platform-tools 37.0.3`）；Gradle 8.9 Wrapper（发行包 SHA-256 校验通过）。CI 使用 Temurin JDK 17；仓库源码/字节码目标为 Java 17，本地与 CI 的差异仅为运行 Gradle 的 JDK 版本。

| 命令 | 退出码 | 结果 |
|---|---|---|
| `./gradlew --version` | 0 | Gradle 8.9 |
| `./gradlew testDebugUnitTest` | 0 | `BUILD SUCCESSFUL`；`ProjectIdentityTest` 1 条，0 失败 / 0 错误 / 0 跳过 |
| `./gradlew lintDebug` | 0 | `BUILD SUCCESSFUL`；0 errors, 3 warnings（本地依赖索引缓存仅提示 `ui-test-manifest` 1.7.5 可更新；CI 结果见第 4.4 节） |
| `./gradlew assembleDebug` | 0 | `BUILD SUCCESSFUL`；`app-debug.apk` 24,193,230 字节 |
| `./gradlew assembleDebugAndroidTest` | 0 | `BUILD SUCCESSFUL`；`app-debug-androidTest.apk` 2,134,084 字节 |
| `git diff --check` | 0 | 无空白/冲突标记问题 |
| `./gradlew connectedDebugAndroidTest` | **未执行** | 沙箱无真实 Android 设备，且无 `/dev/kvm` 无法运行硬件加速模拟器；**没有仪器测试结果，不得表述为通过** |

本地 APK 校验（仅作本地参考；CI Artifact 哈希见 4.4 节，因每次 CI 运行生成的 debug keystore 不同，APK SHA-256 每次不同）：

| 文件 | 大小（字节） | SHA-256 |
|---|---|---|
| `app-debug.apk` | 24,193,230 | `45ae584b237c0b5ba7ccd8c5864f8b48f88f4827fa865cb77799c3e19b005700` |
| `app-debug-androidTest.apk` | 2,134,084 | `fb55b60a3372ece430b5923859df677efab1a415b30f0aed375cf375dea874c4` |

`aapt2 dump badging app-debug.apk`：`package: name='com.lingmou.aicamera' versionCode='1' versionName='0.1.0'`、`minSdkVersion:30`、`targetSdkVersion:35`、`uses-permission: android.permission.CAMERA`、`application-label:'灵眸相机'`。

---

## 4. CI 变更、安全配置与运行证据

### 4.1 工作流变更

- 单条 Gradle 命令追加 `--continue`：单元测试或 Lint 失败时仍继续尝试其余任务，尽量产出 APK 与报告供诊断。
- 新增 `Upload debug and androidTest APK artifacts`：`if: always()`，`actions/upload-artifact@v4`，名称 `lingmou-debug-apks`，路径 `app/build/outputs/apk/debug/app-debug.apk` 与 `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`，`if-no-files-found: error`，`retention-days: 14`。
- 新增 `Upload unit test and lint reports`：`if: always()`，名称 `test-lint-reports`，路径为单元测试 HTML/XML 报告目录与 Lint `html`/`txt` 报告，`if-no-files-found: warn`，`retention-days: 14`。
- 工作流级权限保持 `permissions: contents: read`，未扩大；未引入非官方 Action；触发条件未变。
- `secret-scan.yml` 仅做最小必要修正：`permissions` 增加 `pull-requests: read`（仍为只读，无写入权限），gitleaks 步骤增加 `env: GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}`。原因：gitleaks-action@v2 在 `pull_request` 事件下要求 GITHUB_TOKEN 才能读取 PR 提交，原配置在 PR 事件首次运行（run `52900343911`）失败并报 `GITHUB_TOKEN is now required to scan pull requests`；push 事件不受影响（原 push 运行均成功）。此项不改变扫描策略或 Action 版本。

### 4.2 安全配置检查（只读检查，除新增第一方 upload-artifact 外未改动）

| 项目 | 实测值 | 评估 |
|---|---|---|
| Actions 启用 | `enabled=true` | 正常 |
| 允许的 Action | `allowed_actions=all` | 范围偏宽（记录为风险与建议项，本次未改） |
| 是否要求 Action 固定 SHA | `sha_pinning_required=false` | 未固定（记录为风险与建议项，本次未改） |
| 工作流 token 权限 | Android CI：`contents: read`；Secret Scan：`contents: read` + `pull-requests: read`（PR 扫描必需，仍为只读） | 最小权限 |
| 仓库 Secrets | 0 个 | 无需仓库密钥 |
| 新增 Action | `actions/upload-artifact@v4`（GitHub 官方第一方） | 无第三方新增 |
| 既有 Action | `actions/checkout@v4`、`actions/setup-java@v4`、`gradle/actions/setup-gradle@v4`、`gitleaks/gitleaks-action@v2`（SHA `ff98106e...`） | 版本未变更；运行日志提示 Node 20 弃用警告（不失败） |
| 触发器安全 | `pull_request`（非 `pull_request_target`），fork PR 无密钥可读 | 安全 |

建议（后续单独立项，不在本次擅自执行）：将 `allowed_actions` 收紧为 `selected` 并仅保留白名单 Action；将各 Action 固定到完整 commit SHA；评估升级为 Node 24 兼容的 Action 版本。

### 4.3 CI 运行证据

提交 `b0f39a6db53714d550406d70fba2c70cf9b81b64`（`chore(p1): upload CI artifacts and document close-out workflow`，push 事件）：

| 工作流 | Run 编号 | 结果 | 时间（UTC） |
|---|---|---|---|
| Android CI | `52899752373`（run #4） | success | 2026-12-31 04:14:39 – 04:17:48 |
| Secret Scan | `52899752378`（run #4） | success | 2026-12-31 04:14 起 |

Android CI 步骤 1–8 全部 success，其中：

- 步骤 6 `Run unit tests and lint, build debug and test APKs` → success；
- 步骤 7 `Upload debug and androidTest APK artifacts` → success；
- 步骤 8 `Upload unit test and lint reports` → success。

运行页面：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52899752373

**PR 事件下 Secret Scan 的修复记录**：

- PR 创建后首次 `pull_request` 事件运行 `52900343911`（Secret Scan，run #6）在步骤 `Scan repository for secrets` 失败，日志：`GITHUB_TOKEN is now required to scan pull requests`。
- 原因：原 `secret-scan.yml` 未向 gitleaks-action 传入 `GITHUB_TOKEN`，且权限仅 `contents: read`；该问题只在 `pull_request` 事件暴露（此前仅有 push 运行）。
- 修正：`secret-scan.yml` 的 `permissions` 增加 `pull-requests: read`（保持只读），gitleaks 步骤传入 `GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}`；未改 Action 版本与扫描逻辑。
- 修正后新提交的 `push` 与 `pull_request` 运行及 PR 必需检查结果见 PR 检查页与交付消息（本报告随修正提交一并更新）。

### 4.4 Artifact 与 CI 测试/构建结果（run `52899752373`）

| Artifact 名称 | Artifact ID | 压缩包大小 | 到期时间（UTC） | 内容 |
|---|---|---|---|---|
| `lingmou-debug-apks` | `18302907629` | 9,214,379 字节 | 2027-01-14 04:17:43 | `debug/app-debug.apk`、`androidTest/debug/app-debug-androidTest.apk` |
| `test-lint-reports` | `18302648201` | 30,200 字节 | 2027-01-14 04:17:44 | 单元测试 XML/HTML 报告、Lint HTML/TXT 报告 |

APK 文件（从 Artifact `18302907629` 解压后实测）：

| 文件 | 大小（字节） | SHA-256 |
|---|---|---|
| `app-debug.apk` | 24,193,230 | `fb78c436a3a8bc125fa99e94b69a2ca12fe22f88535d54842200a73957079af4` |
| `app-debug-androidTest.apk` | 2,134,084 | `e635384ecef17a135ac02240c3fb460c9f836eb903ddec29dcef810411a8d904` |

Artifact 压缩包 SHA-256：`lingmou-debug-apks` zip = `cc12d381ca5d80f083148396ca4e3d4b8c9a9fb582f145ce54b234c2f8264b0c`；`test-lint-reports` zip = `f86f1b125a6d8f9b5a1fa3ba3b9ec6f9d74d769a939bb44cd6027b409d0289b8`。

下载入口（二选一）：

- 网页：https://github.com/giangnam728828-rgb/lingmou-ai-camera/actions/runs/52899752373 （页面底部 Artifacts）；
- API：`GET https://api.github.com/repos/giangnam728828-rgb/lingmou-ai-camera/actions/artifacts/18302907629/zip`（需认证）；或 `gh run download 52899752373 -n lingmou-debug-apks`。

CI 测试结果（从 `test-lint-reports` 解压核对）：

- 单元测试：`ProjectIdentityTest` `tests="1" skipped="0" failures="0" errors="0"`；
- Lint：`0 errors, 28 warnings`。28 条警告全部为提示性质：27 条为依赖/AGP 有新版本的版本提示（`AndroidGradlePluginVersion` 8.7.3→9.5.3；`GradleDependency`：core-ktx、lifecycle×2、activity-compose、compose-bom、ui-test-manifest、androidx.test.ext:junit、espresso-core 共 8 项 ×3 次重复），另有 1 条 `OldTargetApi`（targetSdk 35 非最新）。按任务要求**不升级依赖**，仅记录；`lint { abortOnError = true }` 未报错；
- APK 校验：`aapt2 dump badging` 确认包名 `com.lingmou.aicamera`、versionCode 1、versionName 0.1.0、minSdk 30、targetSdk 35、CAMERA 权限、应用名"灵眸相机"。

> 说明：APK 的 SHA-256 每次 CI 运行/本地构建都会不同，因为 debug 签名使用运行环境自动生成的 debug keystore（非固定密钥），且构建产物包含时间相关条目；上表哈希对应 run `52899752373` 的 Artifact。同一提交的 APK 大小一致（24,193,230 / 2,134,084 字节）。

---

## 5. main 分支保护（创建 PR 前已配置）

配置时间：2026-12-31 12:14（UTC+8），**先于 PR 创建**。

调用：`PUT /repos/giangnam728828-rgb/lingmou-ai-camera/branches/main/protection` → HTTP 200。

| 保护项 | 配置值 | API 字段证据 |
|---|---|---|
| 必须通过 PR 合并 | 启用，`required_approving_review_count = 0` | `required_pull_request_reviews.required_approving_review_count = 0` |
| 必需状态检查 | `build`、`gitleaks`（`strict=false`） | `required_status_checks.contexts = ["build","gitleaks"]`，`checks = [build, gitleaks]` |
| 管理员受约束 | 启用 | `enforce_admins.enabled = true` |
| 禁止 force push | 禁止 | `allow_force_pushes.enabled = false` |
| 禁止删除分支 | 禁止 | `allow_deletions.enabled = false` |
| 推送限制白名单 | 无 | `restrictions = null` |
| 线性历史 / 对话解决 | 未强制 | `required_linear_history.enabled = false`；`required_conversation_resolution.enabled = false` |

复核：`GET /repos/.../branches/main` → `protected = true`；`GET /repos/.../branches/main/protection` → HTTP 200，字段与上表一致。

**审批者说明**：仓库只有单一维护者（`giangnam728828-rgb`），不存在独立于 PR 作者的 GitHub 审批者，因此**未启用"必需审批人数"**（count=0），仅强制"必须 PR + 必需检查"。合并仍需用户批准，编码 AI 不执行合并。

未做但可选的设置：`delete_branch_on_merge` 未开启（保留现状）；`allowed_actions` 未收紧（见 4.2 建议）。

---

## 6. 未完成事项与未执行测试

1. **`connectedDebugAndroidTest` 未执行**：无真实设备、无可用模拟器；没有真机安装/界面测试/拍摄测试记录。
2. **真机验收未开始**：P2 vivo X300 Pro 硬件侦察及后续阶段均未开始。
3. **Lint 警告未处理**：CI 28 warnings（版本更新提示 + OldTargetApi），按"不升级依赖"要求保留，仅登记。
4. **未添加 LICENSE**（按指令暂不添加）。
5. **Actions 安全加固未实施**：`allowed_actions=all` 与非 SHA 固定仅为记录与建议，未在本次修改（避免未经验证的工作流/权限变更）。
6. **PR 合并与最终验收未完成**：等待主管 AI 独立审计与用户批准。

---

## 7. 风险清单

| 风险 | 说明 | 缓解/后续 |
|---|---|---|
| 实机未验证 | 现有"成功"仅为编译/单元测试/静态检查；无真机运行 | P2 起在 vivo X300 Pro 实机验证；交付前不宣称真机通过 |
| APK 哈希不可跨 run 复现 | debug keystore 每次 CI 运行自动生成，APK SHA-256 每次变化 | 如需可复现哈希，后续引入受控签名/可复现构建配置（本阶段不做） |
| Artifact 过期 | 保留 14 天后自动删除 | 需要长期留存时下载归档或后续发布 Release |
| 管理员可修改保护设置 | `enforce_admins` 约束分支操作，但仓库管理员仍可修改保护规则本身（GitHub 平台机制） | 保护规则变更需在交付报告中记录；不要使用宽泛权限令牌 |
| 令牌安全 | 本次任务使用的 classic PAT 权限较宽且曾在对话中传递 | 任务结束后吊销并改为最小权限 Fine-grained PAT；仓库内不得写入任何真实凭据（gitleaks 已启用） |
| 依赖升级压力 | Lint 提示大量新版本（AGP 9.x、Compose BOM 2026 等） | 按方案锁定基线；如需升级单独立项并给出兼容性与测试证据 |
| 沙箱网络差异 | 本地复现需强制 IPv4/TLS1.2 才能稳定访问 Maven Central（沙箱环境问题） | 与工程无关；GitHub Actions 正常 |
| debug 构建不可分发 | `app-debug.apk` 仅用于验证/测试，非发布签名 | 发布签名与发布流程在 P8 处理 |

---

## 8. 审计与合并状态

- 本报告与代码变更提交在 `feat/p1-android-foundation`，PR 目标为 `main`；`main` 未被直接修改。
- 状态：**待主管 AI 独立审计**；编码 AI 不自行合并、不宣称 P1 最终验收通过。
- 合并须在主管 AI 审计（PASS / PASS WITH FINDINGS）且用户明确批准后执行。
