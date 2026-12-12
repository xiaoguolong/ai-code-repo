# Week 34 API / 运维变化

> 基线：Week 33 入库 API（`docs/api/week-33-api.md`）。本周**不新增业务路由**，
> 新增 1 个运维查询路由；作业/列表响应增加失败分类与重试字段。

## 1. 响应字段新增（作业列表 / 详情）

`GET /api/v1/knowledge-bases/{kbId}/ingest-jobs` 与 `GET /api/v1/ingest-jobs/{jobId}`：

| 字段 | 类型 | 说明 |
|------|------|------|
| `errorCode` | string | 失败分类；成功/运行中为 `""`。取值：`QUOTA_EXHAUSTED` / `OCR_FAILED` / `LLM_FAILED` / `EMBEDDING_FAILED` / `PAGE_LIMIT` / `INTERNAL` |
| `retryCount` | int | 已消耗的**自动**重试次数（人工重试清零） |
| `retryAfterSeconds` | long | 厂商 `Retry-After` 建议秒数；0=厂商未给出（按 5m/15m/1h 退避） |
| `nextRetryAt` | string \| null | 下次自动重试时间（UTC ISO）；`null`=不再自动重试 |

示例（额度耗尽、已排期）：

```json
{
  "jobId": "4c2f6e36-…",
  "status": "FAILED",
  "errorCode": "QUOTA_EXHAUSTED",
  "errorMessage": "OCR quota exhausted (HTTP 429)",
  "retryCount": 2,
  "retryAfterSeconds": 1800,
  "nextRetryAt": "2026-12-12T06:35:00Z",
  "pageCount": 0,
  "chunkCount": 0
}
```

语义：

- 只有 `QUOTA_EXHAUSTED` 会进入延迟重试：5m → 15m → 1h，最多 3 次；
- 厂商给了 `Retry-After` 时用它（封顶 `ingest.retry-max-delay-minutes`，默认 180 分钟）；
- 预算用完 → `nextRetryAt=null`，页面提示人工重试；
- 其它分类（`OCR_FAILED` / `INTERNAL` 等）不自动重试，保持人工语义。

## 2. 重试语义变化

```http
POST /api/v1/ingest-jobs/{jobId}/retry
```

- 仍只允许 `FAILED` → 否则 409；
- 现在是"**立即重试**"：清空 `nextRetryAt`、`errorCode`、`errorMessage`，
  并把 `retryCount` 归零（人工介入视为重新开始，避免预算耗尽的作业永远不能自动重试）；
- 若 OCR 文本已落库（`ocrMarkdown` 非空），重试跳过 OCR；其它情况从失败步重跑；
- OCR 内部按批续跑：已成功批次（同页区间）不再调用厂商。

## 3. 运维：清空 prompt 原文（新增审计）

```http
DELETE /api/v1/admin/ingest-jobs/{jobId}/prompt
X-Admin-Token: <ADMIN_TOKEN>
```

```json
{"code":"SUCCESS","message":"OK","data":3}
```

- 只清 `ingest_job_step.prompt_text`，保留 `prompt_version` / token / 耗时；
- **新增**：每次操作写 `ingest_admin_audit`（actor 为令牌 sha256 前 8 位 + 来源 IP + 清空条数），
  同时打 WARN 日志；作业不存在 → 404；
- 令牌未配置/错误 → 403（fail closed）。

## 4. 运维：最近管理动作（新增路由）

```http
GET /api/v1/admin/ingest-jobs/audit?limit=20
X-Admin-Token: <ADMIN_TOKEN>
```

```json
{"code":"SUCCESS","message":"OK","data":[
  {"auditId":"…","action":"PURGE_PROMPT","jobId":"4c2f6e36-…",
   "actor":"admin-token:1a2b3c4d","clientIp":"127.0.0.1","clearedSteps":3,
   "createdAt":"2026-12-12T08:00:00Z"}
]}
```

`limit` 取 1..100（默认 20），按时间倒序。

## 5. 指标（Prometheus，仅本机）

| 指标 | 标签 | 说明 |
|------|------|------|
| `ingest_quota_exhausted_total` | `provider` | 额度耗尽次数（qianfan 等） |
| `ingest_retry_scheduled_total` | `attempt` | 已排期自动重试次数（1/2/3） |
| `ingest_job_total` | `status` | 终态作业计数（不变） |
| `ingest_job_duration_seconds` | `status` | 作业耗时（不变） |
| `ingest_step_duration_seconds` | `step,status` | 每步耗时（不变） |

## 6. 配置（`.env`，改完重启 enterprise）

| 键 | 默认 | 说明 |
|----|------|------|
| `INGEST_CLEAN_MODEL` | 空（沿用 `LLM_MODEL`） | 生产建议 `deepseek-chat` |
| `INGEST_RETRY_MAX_ATTEMPTS` | `3` | 0 = 关闭自动重试 |
| `INGEST_RETRY_DELAYS_MINUTES` | `5,15,60` | 第 n 次失败取第 n 档 |
| `INGEST_RETRY_MAX_DELAY_MINUTES` | `180` | 厂商 `Retry-After` 的封顶 |
| `INGEST_RETRY_SCAN_INTERVAL_MS` | `60000` | 扫描器固定延迟 |
| `INGEST_RETRY_SCAN_LIMIT` | `20` | 单轮最多处理作业数 |

## 7. 兼容性

- 历史作业行迁移后 `error_code=''`、`retry_count=0`、`next_retry_at=NULL`，读取为"无失败"；
- 前端旧版本忽略新字段即可运行（字段只增不改）；
- `POST /retry` 的响应不变（空 data）。
