# P1-CLOSE-001｜main 分支保护配置证据

| 项目 | 内容 |
|---|---|
| 证据编号 | P1-CLOSE-001-BP-001 |
| 仓库 | `giangnam728828-rgb/lingmou-ai-camera` |
| 受保护分支 | `main` |
| 配置时间 | 2026-12-31 12:14（UTC+8，先于 PR #1 创建） |
| 证据采集 / 审计时间 | 2026-12-31 12:27（UTC+8） |
| 采集方式 | GitHub REST API 只读查询（`GET`），对照创建 PR 前 `PUT` 配置返回 |
| 是否包含秘密 | 否（本文件不包含任何 GitHub Token、Cookie、密钥或凭据） |
| 关联 PR | https://github.com/giangnam728828-rgb/lingmou-ai-camera/pull/1 |

## 1. 配置值

| 保护项 | 实际配置值 | API 字段 |
|---|---|---|
| 必需状态检查（required status checks） | `build`、`gitleaks`；`strict = false`（不要求分支必须与 base 同步后才可合并） | `required_status_checks.contexts = ["build","gitleaks"]`；`required_status_checks.strict = false` |
| 必须通过 PR 合并 | 启用；`required_approving_review_count = 0`（不要求审批人数） | `required_pull_request_reviews.required_approving_review_count = 0` |
| 管理员保护状态（enforce admins） | 启用（管理员同样受保护规则约束） | `enforce_admins.enabled = true` |
| 禁止 force push | 禁止 | `allow_force_pushes.enabled = false` |
| 禁止删除分支 | 禁止 | `allow_deletions.enabled = false` |
| 推送限制白名单 | 无 | `restrictions = null` |
| 线性历史要求 | 未启用 | `required_linear_history.enabled = false` |
| 对话解决要求 | 未启用 | `required_conversation_resolution.enabled = false` |
| 分支保护开关 | 已启用 | `GET /branches/main` → `protected = true` |

**审批者说明**：仓库仅有一个维护者账号 `giangnam728828-rgb`，不存在独立于 PR 作者的 GitHub 审批者。因此未启用"必需审批人数"（`required_approving_review_count = 0`），但"必须通过 PR 合并"与必需检查 `build`、`gitleaks` 仍然强制生效。合并需用户明确批准，编码 AI 不执行合并。未向任何账号授予额外管理权限。

## 2. 接口调用记录

配置（PR 创建前）：

```text
PUT /repos/giangnam728828-rgb/lingmou-ai-camera/branches/main/protection
HTTP 200
```

证据采集（审计时间）：

```text
GET /repos/giangnam728828-rgb/lingmou-ai-camera/branches/main
→ protected = true

GET /repos/giangnam728828-rgb/lingmou-ai-camera/branches/main/protection
→ HTTP 200
```

## 3. 只读返回关键字段摘录

下列为 `GET .../branches/main/protection` 返回中的关键字段摘录（已去除 URL 与无关元数据，未做任何字段改写）：

```json
{
  "required_status_checks": {
    "strict": false,
    "contexts": ["build", "gitleaks"],
    "checks": [
      {"context": "build"},
      {"context": "gitleaks"}
    ]
  },
  "enforce_admins": {
    "enabled": true
  },
  "required_pull_request_reviews": {
    "required_approving_review_count": 0,
    "dismiss_stale_reviews": false,
    "require_code_owner_reviews": false,
    "require_last_push_approval": false
  },
  "restrictions": null,
  "required_linear_history": {
    "enabled": false
  },
  "allow_force_pushes": {
    "enabled": false
  },
  "allow_deletions": {
    "enabled": false
  },
  "required_conversation_resolution": {
    "enabled": false
  }
}
```

## 4. 必需检查的对应关系

| 必需检查名 | 来源工作流 | 触发事件 | 最终 Head（`56863e0`）运行编号 |
|---|---|---|---|
| `build` | Android CI（`.github/workflows/android.yml`） | `pull_request` / `push` | `52900521388`（PR，success）/ `52900512305`（push，success） |
| `gitleaks` | Secret Scan（`.github/workflows/secret-scan.yml`） | `pull_request` / `push` | `52900521380`（PR，success）/ `52900512393`（push，success） |

## 5. 备注

- 本证据文件由 P1-AUDIT-FIX-001 归档，仅补充文档证据，未修改任何分支保护设置。
- 如需调整保护设置，应在交付报告中记录变更前后字段与时间。
- 该保护规则无法阻止仓库管理员在 GitHub 设置中修改保护规则本身（平台机制限制）；`enforce_admins` 仅保证管理员的分支操作同样受上述规则约束。
