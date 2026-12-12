# Spec: Week 34 — 额度耗尽可自愈（失败分类 + 延迟重试）+ W33 遗留 P1

> 来源：`docs/specs/week-34-candidates.md`（2026-12-12 候选）升格。
> 基线：Week 33 收盘（根聚合 **1066**、真机 20 页分批 OCR PASS、actuator/Prometheus 已上线）。
> 状态：**本地完成（2026-12-12）**：代码/单测/前端 CI 全绿（根聚合 1092）；
> 真机 429 → 自动重试演练待发布后执行。进度见 `notes/impl-logs/week-34.md`。

## Objective

W33 真机 429（千帆 OCR 配额耗尽）暴露的核心问题不是"失败了"，而是**失败不可解释、不可自愈**：
作业停在 `FAILED`，页面只有"从失败步重试"，用户不知道是额度问题、也不知道何时能再试，
20 页作业连续 3 轮人工重试都卡在同一处。本周把"额度耗尽"变成**一级失败类型**：

1. **失败分类**：厂商 429 / 配额错误识别为 `QUOTA_EXHAUSTED`（不是通用 `OCR_FAILED`），
   作业落 `error_code` + `retry_after_seconds`（能解析 `Retry-After` 就用，否则空 = 未知）；
2. **延迟重试**：额度失败进入延迟队列（5m → 15m → 1h，最多 3 次），到点自动重跑；
   仍失败则停在 `FAILED` 且保留 `next_retry_at`（不再自动重试，不无限重试）；
3. **页面提示**：企业页节点抽屉显示"上游额度不足，已安排在 HH:mm 自动重试"，管理员可"立即重试"；
4. **指标**：`ingest_quota_exhausted_total{provider}`、`ingest_retry_scheduled_total{attempt}`；
5. **不静默降级**：向量/OCR 失败时不切换到语义不同的实现（hashing 向量会污染检索），
   备用供应商只做**显式配置切换**（本周不做实现，见第 9 节）。

同时收口 W33 遗留 P1（用户已确认纳入本周）：

6. **按批续跑**：OCR 整步重试不再重跑已成功批次（批次结果落 `ingest_job_batch`）；
7. **生产清洗模型**：`INGEST_CLEAN_MODEL=deepseek-chat` 写入运维文档与配置模板（代码仍可配、可回退）；
8. **prompt 清理审计**：谁（运维令牌指纹）在何时清了哪个 Job，落 `ingest_admin_audit`；
9. **平台绑定页 admin 指引**：admin 也能看到"企业端建库/上传 → 导入绑定 → 手动对账"的顺序。

## 1. 现状（已核对代码）

| 能力 | 已有（W32/W33） | 缺 |
|------|------------------|----|
| OCR 适配器 | `PaddleOcrVlAdapter`：非 2xx 统一 `OcrException("OCR HTTP n")` | 429/配额无区分、不解析 `Retry-After` |
| 作业失败 | `IngestJob.failed(error, at)`，`error_message` 文本 | 无 `error_code`、无下次重试时间、无重试次数 |
| 重试 | `POST /ingest-jobs/{id}/retry` 人工从失败步重跑 | 无自动延迟重试；重试不区分原因 |
| OCR 分批 | 整批成功才落 `ocr_markdown`，失败整步重跑 | 已成功批次不落库 → 重试重复烧配额 |
| 指标 | `ingest_job_total` / `ingest_job_duration_seconds` / `ingest_step_duration_seconds` | 无额度/重试调度指标 |
| 治理 | `DELETE /admin/ingest-jobs/{id}/prompt` | 只有 WARN 日志，无落库审计、无查询入口 |
| 平台绑定页 | operator 有引导提示 | admin 只有按钮、没有操作顺序说明 |

## 2. 已定决策与默认值

| 决策 | 取值 | 说明 |
|------|------|------|
| 失败分类粒度 | `QUOTA_EXHAUSTED` / `OCR_FAILED` / `LLM_FAILED` / `EMBEDDING_FAILED` / `PAGE_LIMIT` / `INTERNAL` | 枚举 `IngestFailureCode`；只有 `QUOTA_EXHAUSTED` 进延迟重试 |
| 自动重试预算 | **3 次**（`ingest.retry-max-attempts=3`） | 计数存 `retry_count`，跨进程重启保留 |
| 退避间隔 | **5m → 15m → 1h**（`ingest.retry-delays-minutes=5,15,60`） | 第 n 次失败取第 n 档；越界不再自动重试 |
| 厂商 `Retry-After` | 有则**优先**（秒或 HTTP 日期） | 厂商说等更久就别抢跑；写入 `retry_after_seconds` 供页面展示 |
| 扫描节流 | 60s 一次（`ingest.retry-scan-interval-ms=60000`） | 单机 `@Scheduled` 固定延迟；不引 MQ/Redis（YAGNI） |
| 手动重试 | 保留现有接口，**重置重试预算**（`retry_count=0`） | 人工介入视为重新开始；否则预算耗尽的作业永远不能自动重试 |
| 降级 | **不做**：失败不切换 embedding/OCR 实现 | 语义不同的实现污染检索；备用供应商只显式配置 |
| 审计 actor | 运维令牌 sha256 前 8 位 + 备注 | 不落原始令牌；同时写 WARN 日志 |
| 批次复用粒度 | 按"批序号 + 页区间"匹配 | 页区间不一致（改了 `ocr-batch-pages`）就重跑该批，避免错位拼接 |

## 3. 数据模型（V9，`db/migration/V9__ingest_retry_audit.sql`）

```sql
-- 作业级重试元数据（全部可空/有默认，历史行无痛升级）
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS error_code VARCHAR(32) NOT NULL DEFAULT '';
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS retry_count INT NOT NULL DEFAULT 0;
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS retry_after_seconds INT;
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS next_retry_at TIMESTAMP WITH TIME ZONE;

-- 批次断点：按批续跑（只存成功批次）
CREATE TABLE IF NOT EXISTS ingest_job_batch (
    job_id      VARCHAR(64) NOT NULL,
    step_key    VARCHAR(32) NOT NULL,
    batch_no    INT         NOT NULL,               -- 1..N
    page_from   INT         NOT NULL,
    page_to     INT         NOT NULL,
    page_count  INT         NOT NULL,
    markdown    TEXT,                               -- 该批 OCR 合并文本（与 V8 的 ocr_markdown 同口径）
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (job_id, step_key, batch_no)
);

-- 运维审计：清 prompt 原文
CREATE TABLE IF NOT EXISTS ingest_admin_audit (
    audit_id      VARCHAR(64) PRIMARY KEY,
    action        VARCHAR(32) NOT NULL,             -- PURGE_PROMPT
    job_id        VARCHAR(64) NOT NULL,
    actor         VARCHAR(64) NOT NULL,             -- admin-token:xxxxxxxx
    client_ip     VARCHAR(64) NOT NULL DEFAULT '',
    cleared_steps INT NOT NULL DEFAULT 0,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_ingest_job_retry ON ingest_job(next_retry_at);
```

> 不使用 `JSONB`/部分索引（H2 `MODE=PostgreSQL` 与 PostgreSQL 双库同脚本，见规范 3.7.1）。
> 长文本列沿用 V8 已有的 `TEXT`（W32 迁移已用 `ocr_markdown TEXT`，两个库都实测可跑）；
> 新增列全部带默认值/可空，历史行可无痛升级。

## 4. 状态机与延迟重试

> 增量架构（只画本周新增/改动；未列出的节点沿用 W33）：

```mermaid
flowchart LR
  subgraph Core["ai-core 模型层"]
    OCR["PaddleOcrVlAdapter（已有）"]
    QE["OcrQuotaExceededException<br/>本周新增"]
    OCR -->|"429 / 含配额措辞的 403"| QE
  end

  subgraph Ent["enterprise 8081"]
    P["IngestPipeline（本周改）"]
    CL["IngestFailureClassifier<br/>本周新增"]
    SC["IngestRetryScheduler<br/>本周新增"]
    RU["RetryDueIngestJobsUseCase<br/>本周新增"]
    PU["PurgeIngestPromptUseCase<br/>本周新增"]
    JD["JdbcIngestJobAdapter（扩列）"]
    JA["JdbcIngestAdminAuditAdapter<br/>本周新增"]
  end

  QE -->|"失败异常"| P
  P --> CL
  CL -->|"QUOTA_EXHAUSTED + 退避"| P
  P -->|"error_code/retry_count/next_retry_at"| JD
  SC -->|"每 60s"| RU
  RU -->|"prepareAutoRetry 条件更新"| P
  JD -->|"ingest_job_batch 断点"| P
  PU -->|"ingest_admin_audit"| JA
```

| 类型 | 名称 | 职责 |
|------|------|------|
| 异常 | `OcrQuotaExceededException`（ai-core） | 携带厂商 `Retry-After`，与普通 OCR 失败区分 |
| Port（新增） | `IngestAdminAuditPort` | 运维审计读写 |
| Port（扩展） | `IngestJobPort` | `findDueRetries` / `resetForRetry` / `saveBatch` / `listBatches` / `deleteBatches` |
| Adapter（新增） | `JdbcIngestAdminAuditAdapter` | `ingest_admin_audit` 落库 |
| Adapter（扩展） | `JdbcIngestJobAdapter` | 4 个新列 + 批次断点 |
| 用例（新增） | `RetryDueIngestJobsUseCase` | 拉取到点作业、抢执行权、入队兜底 |
| 用例（新增） | `PurgeIngestPromptUseCase` | 清 prompt + 审计（指纹/IP/条数） |
| 组件（新增） | `IngestRetryScheduler` | `@Scheduled` 固定延迟入口 |
| 组件（新增） | `IngestFailureClassifier` | 异常 → `IngestFailureCode` |

**YAGNI 陈述**：不引 MQ/Redis 做延迟队列（单机 `@Scheduled` + DB 条件更新已够，多实例仍是幂等空扫）；
不引新的调度框架（Spring 自带）；不做自动供应商切换（语义不同会污染检索）。

### 4.1 延迟重试状态机

```text
PENDING ──submit──> RUNNING ──全部步骤成功──> SUCCEEDED（清 next_retry_at）
   │                  ├─ 普通失败 ─────────> FAILED（error_code=OCR_FAILED/...，next_retry_at=NULL）
   │                  └─ 额度失败 ─────────> FAILED（error_code=QUOTA_EXHAUSTED）
   │                                          ├─ 还有预算 → next_retry_at=now+退避，等扫描器
   │                                          └─ 预算用完 → next_retry_at=NULL，人工处理
   └── 扫描器到点 ──> PENDING ──> RUNNING（retry_count 保留）
人工 retry ──> PENDING（retry_count=0，清 error/next_retry_at）
```

- 扫描器 `IngestRetryScheduler`（`@Scheduled(fixedDelayString=...)`）只做两件事：
  `findDueRetries(now, limit)` → `pipeline.prepareAutoRetry(jobId)` → `launcher.launch(jobId)`；
- 入队被拒（线程池满）不丢作业：重新置 `FAILED` 并把 `next_retry_at` 推到 +5 分钟；
- 扫描器异常只记 WARN，不影响下一次 tick。

## 5. 失败分类与批内退避

```text
OcrException                       → QUOTA_EXHAUSTED（若为 OcrQuotaExceededException）
                                   → OCR_FAILED（其余）
IllegalStateException("PDF 页数超限"/"OCR 页数超限") → PAGE_LIMIT
ChatModel 调用异常（clean 步）      → LLM_FAILED
Embedding 调用异常（embed/index 步）→ EMBEDDING_FAILED
其它                               → INTERNAL
```

- `OcrQuotaExceededException extends OcrException` 新增（ai-core），携带 `retryAfterSeconds`（0=未知）；
- `PaddleOcrVlAdapter.onStatus`：`429` 一律额度耗尽；`403` 且响应体含 `quota/额度/配额/limit/exceed`
  也算额度；解析 `Retry-After`（整数秒 / HTTP 日期）；
- 批内重试仍保留 1s/2s 两次退避；但**额度异常不批内重试**（立即冒泡，交给延迟队列，避免空转烧配额）。

## 6. 接口与页面

| 方法 + 路径 | 变化 |
|-------------|------|
| `GET /api/v1/ingest-jobs/{jobId}` | 新增 `errorCode`、`retryCount`、`retryAfterSeconds`、`nextRetryAt` |
| `GET /api/v1/knowledge-bases/{kbId}/ingest-jobs` | 同上（列表项） |
| `POST /api/v1/ingest-jobs/{jobId}/retry` | 语义：清 `next_retry_at`、`retry_count=0`（"立即重试"） |
| `DELETE /api/v1/admin/ingest-jobs/{jobId}/prompt` | 新增：写 `ingest_admin_audit`（actor/IP/清空条数）+ WARN 日志 |
| `GET /api/v1/admin/ingest-jobs/audit?limit=20` | 新增：最近审计记录（X-Admin-Token） |

企业页节点抽屉（`/ent/knowledge`）：

```text
状态 FAILED + errorCode=QUOTA_EXHAUSTED：
  ⚠ 上游额度不足（OCR 配额），已安排在 14:35 自动重试（第 2/3 次）
  [立即重试]   ← 清空排期并马上跑
列表：状态列旁显示 "重试 14:35"
```

## 7. 排期（3 天，W34 为 W33 真机复盘后的收口周）

| 天 | 交付 | 门禁 |
|----|------|------|
| D1 | ai-core 429/`Retry-After` 分类 + V9 迁移 + 领域模型/端口/JDBC + 审计落库 | 模块单测 |
| D2 | 流水线分类/延迟重试/批次续跑/指标 + 扫描器 + 立即重试 + DTO | 流水线/适配器/扫描器单测 |
| D3 | 企业页提示与轮询 + 平台绑定页 admin 指引 + 文档/运维 | 根聚合 + `tools/web-ci.ps1` |

## 8. 验收

- 假 OCR 第一次抛 `OcrQuotaExceededException(1200)`、第二次成功 →
  第一次：作业 `FAILED`、`error_code=QUOTA_EXHAUSTED`、`retry_count=1`、
  `retry_after_seconds=1200`、`next_retry_at=now+1200s`；扫描器到点后自动跑成功；
- 连续 3 次额度失败 → `retry_count=3`、`next_retry_at=null`，不再自动重试；
- 普通 OCR 500 → `error_code=OCR_FAILED`、`next_retry_at=null`（不进延迟队列）；
- 手动 `retry` → `retry_count=0`、`next_retry_at=null`、`error_code=''`；
- 批次续跑：3 批中第 2 批成功后第 3 批失败 → 重试只调 OCR 2 次（复用的批次不再调用），
  OCR 节点输出摘要含 `复用批次=1`；改 `ocr-batch-pages` 后页区间不匹配则不复用；
- 迁移：H2 首次 `now at version v9`；历史作业行 `error_code=''`、`retry_count=0` 可读；
- 指标：`ingest_quota_exhausted_total{provider="qianfan"}`、`ingest_retry_scheduled_total{attempt="1"}` 可见；
- 审计：清 prompt 后 `ingest_admin_audit` 有 1 行（actor 为令牌指纹），`GET /audit` 可查，其它角色 403；
- 既有 W32/W33 功能不回归：分批 OCR、幂等、取消、启动恢复、prompt 折叠、文本入库；
- 根聚合 ≥1066，`tools/web-ci.ps1` 全绿。

## 9. 风险与边界

| 风险 | 缓解 |
|------|------|
| 厂商 429 但无 `Retry-After` | 用 5m/15m/1h 退避；`retry_after_seconds` 留空，页面显示"按退避计划" |
| `Retry-After` 极大（数小时） | 直接用厂商值（守规矩），但不超过 `ingest.retry-max-delay-minutes=180` |
| 扫描器与手动重试并发 | `prepareAutoRetry` 只接受 `FAILED + next_retry_at 非空`，条件更新失败即跳过 |
| 批次表膨胀 | 只存 OCR 成功批；作业重跑成功后可清理（本周不做 TTL，记录在案） |
| 审计含令牌明文 | 只存 sha256 前 8 位 + IP，不存原始令牌 |
| H2/PostgreSQL 迁移差异 | 只用 `ADD COLUMN IF NOT EXISTS` / `CREATE TABLE IF NOT EXISTS` / 无长度 `VARCHAR` |
| 自动重试放大额度消耗 | 预算 3 次 + 递增退避；预算耗尽必须人工，页面明示 |

**本周不做**（明确排除）：

- 备用 OCR/embedding 供应商的**自动**兜底或切换实现（候选第 2 项，只留显式配置切换的说明）；
- DeepSeek 兜底向量/OCR（W33 已实测 `/embeddings` 404、纯文本模型不能读图）；
- MQ/Redis 延迟队列（单机 `@Scheduled` 足够，触发条件未到）；
- 分块预览/编辑/重建、Dify 式可编辑节点/单步重跑（候选第 4 项，更远）；
- 多租户/科室级授权、TLS、容器化。

## 10. Commands

- 不改 `JAVA_HOME`；JDK17：`-Djdk.17.home=E:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot`
- Maven：`.mvn/maven.config` 固定 `-s D:/soft/maven-3.9.4/conf/settings-ailocal.xml`（仓库 `E:\workRepositoryAi`）
- 测试：`mvn -B "-Djdk.17.home=..." test`（根聚合）
- 单模块：`mvn -pl apps/enterprise-knowledge-agent -am "-Djdk.17.home=..." test`
- 前端：`tools/web-ci.ps1 -Node <node> -Pnpm <pnpm.mjs> -LogDir logs\week-34\ci`
- 打包：`mvn -pl apps/enterprise-knowledge-agent -am -DskipTests package "-Djdk.17.home=..."`

## 11. Open Questions

无（候选第 2 项"备用供应商"按用户口径留到后续周，仅做显式配置切换的文档说明）。
