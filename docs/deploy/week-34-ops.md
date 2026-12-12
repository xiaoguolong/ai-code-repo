# Week 34 运维：额度耗尽自动重试与治理审计

> 变更范围：enterprise（8081）V9 迁移 + 重试扫描器 + 审计；前端企业页/平台绑定页。
> 迁移脚本：`V9__ingest_retry_audit.sql`（新增 4 个列 + 2 张表 + 2 个索引）。

## 1. 发布

```powershell
# 1) 后端（含 V9 迁移，启动时自动 apply）
.\run-maven-jdk17.ps1 -pl apps/enterprise-knowledge-agent -am -DskipTests package
.\remote.ps1 -Put "apps\enterprise-knowledge-agent\target\enterprise-knowledge-agent-0.1.0-SNAPSHOT.jar /tmp/enterprise.jar.new"
.\remote.ps1 -Script .\deploy\app\cloud-week32.sh

# 2) 前端（企业页额度提示 + 平台绑定页 admin 指引）
Push-Location apps\web\dist; tar -czf "$env:TEMP\web-w34.tar.gz" .; Pop-Location
.\remote.ps1 -Put "$env:TEMP\web-w34.tar.gz /tmp/web.tar.gz"
.\remote.ps1 -Script .\deploy\app\cloud-week32-web.sh
```

`cloud-week32.sh` 的判据是 `/actuator/health` 200（enterprise 无登录也返回 200）。

## 1.1 一键验收（只读）

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\remote.ps1 -Script .\deploy\app\cloud-week34-check.sh
```

脚本只读：审计接口 403/200、Flyway 版本、4 个新列 + 2 张新表、历史行默认值、页面 200。
期望输出 `RESULT PASS=8 FAIL=0`（2026-12-12 首次执行即 8/0，日志
`logs/week-34/acceptance/target-week34-cloud-check.log`）。

## 2. 迁移验收（真库）

```sql
-- 版本：应为 9（历史表 flyway_schema_history_enterprise）
SELECT version, description, success FROM flyway_schema_history_enterprise ORDER BY installed_rank;

-- 列
SELECT column_name, is_nullable, column_default
FROM information_schema.columns
WHERE table_name = 'ingest_job' AND column_name IN
      ('error_code','retry_count','retry_after_seconds','next_retry_at');

-- 历史行默认值：应全为 0 行异常
SELECT COUNT(*) FROM ingest_job WHERE error_code IS NULL OR retry_count IS NULL;

-- 新表
SELECT to_regclass('ingest_job_batch'), to_regclass('ingest_admin_audit');
```

启动日志应出现：`Migrating schema to version "9 - ingest retry audit"` →
`Successfully applied 1 migration, now at version v9`；重启只校验不重跑。

## 3. 配置（`.env`，改完重启）

| 键 | 默认 | 说明 |
|----|------|------|
| `INGEST_CLEAN_MODEL` | 空 | **生产建议写 `deepseek-chat`**（W33 遗留项；非推理模型，清洗不易夹带分析） |
| `INGEST_RETRY_MAX_ATTEMPTS` | `3` | 0 = 关闭自动重试 |
| `INGEST_RETRY_DELAYS_MINUTES` | `5,15,60` | 第 n 次失败取第 n 档 |
| `INGEST_RETRY_MAX_DELAY_MINUTES` | `180` | 厂商 `Retry-After` 封顶 |
| `INGEST_RETRY_SCAN_INTERVAL_MS` | `60000` | 扫描器固定延迟 |
| `INGEST_RETRY_SCAN_LIMIT` | `20` | 单轮最多提交数 |
| `INGEST_OCR_BATCH_PAGES` | `8` | 每批页数（≤10） |

> 生产已按 `docs/deploy/week-33-ops.md` 建好 `ingest_clean_model` 可配，本次只需把值填上。

## 4. 观测

```promql
# 额度耗尽频率（按供应商）
sum by (provider) (increase(ingest_quota_exhausted_total[1h]))
# 自动重试排期（第 1/2/3 次）
sum by (attempt) (increase(ingest_retry_scheduled_total[1h]))
# 仍卡在失败（含等待重试）的作业
sum(ingest_job_total{status="failed"})
```

日志关键字：

```text
[ingest] job=<id> failed step=ocr code=QUOTA_EXHAUSTED: OCR quota exhausted (HTTP 429)
[ingest] job=<id> 额度耗尽，1800s 后自动重试（第 2/3 次）
[ingest] 延迟重试扫描：提交 1 个作业
[ingest-admin] 清空 prompt：job=<id> clearedSteps=3 actor=admin-token:xxxxxxxx ip=…
```

## 5. 额度耗尽时的人工操作

```bash
# 看还有哪些作业在等重试、几点重试
psql -c "SELECT job_id, retry_count, retry_after_seconds, next_retry_at
         FROM ingest_job WHERE status='FAILED' AND next_retry_at IS NOT NULL
         ORDER BY next_retry_at LIMIT 20;"

# 立即重试（会清空排期并把 retryCount 归零）
curl -X POST -H "satoken: <用户令牌>" \
  http://127.0.0.1:8081/api/v1/ingest-jobs/<jobId>/retry

# 不想重试：等就行；预算用完后 next_retry_at 为空，页面提示人工处理
```

> 自动重试只对 `QUOTA_EXHAUSTED` 生效。普通 OCR 500 / 清洗失败不会自动跑，
> 避免把非配额故障放大。

## 6. 治理审计

```bash
# 清空某作业 prompt（审计自动落库）
curl -X DELETE -H "X-Admin-Token: $ENTERPRISE_ADMIN_TOKEN" \
  http://127.0.0.1:8081/api/v1/admin/ingest-jobs/<jobId>/prompt

# 最近 20 条管理动作
curl -H "X-Admin-Token: $ENTERPRISE_ADMIN_TOKEN" \
  "http://127.0.0.1:8081/api/v1/admin/ingest-jobs/audit?limit=20"
```

`actor` 只存令牌 sha256 前 8 位，不含原始令牌；`clientIp` 取 `X-Forwarded-For` 首段。

## 7. 回滚

1. 应用回滚到 W33 jar（前端同）；
2. V9 只增列/增表，**不需要回滚脚本**；旧代码忽略新列即可；
3. 若要彻底清理：

```sql
DROP TABLE IF EXISTS ingest_admin_audit;
DROP TABLE IF EXISTS ingest_job_batch;
DROP INDEX IF EXISTS idx_ingest_job_retry;
DROP INDEX IF EXISTS idx_ingest_admin_audit_created;
ALTER TABLE ingest_job DROP COLUMN IF EXISTS next_retry_at;
ALTER TABLE ingest_job DROP COLUMN IF EXISTS retry_after_seconds;
ALTER TABLE ingest_job DROP COLUMN IF EXISTS retry_count;
ALTER TABLE ingest_job DROP COLUMN IF EXISTS error_code;
DELETE FROM flyway_schema_history_enterprise WHERE version = '9';
```

> 执行回滚 SQL 前先停服务，避免扫描器继续写。

## 8. 把项目文档录进知识库（可提问）

> 目的：让「知识库问答 Agent」能回答"这个项目怎么实现/有哪些页面/某周做了什么"。
> 脚本幂等：同名文档已存在则跳过，`FORCE=1` 强制重录。

```powershell
# 1) 上传文档到主机（7 篇：总览 + 原理 + W32/W33/W34 规格 + W34 接口/运维）
powershell -NoProfile -ExecutionPolicy Bypass -File .\remote.ps1 -Cmd "mkdir -p /tmp/agent-docs && chown ubuntu:ubuntu /tmp/agent-docs"
.\remote.ps1 -Put "docs\project-overview.md /tmp/agent-docs/project-overview.md"
.\remote.ps1 -Put "docs\agent-internals.md /tmp/agent-docs/agent-internals.md"
.\remote.ps1 -Put "docs\specs\week-32.md /tmp/agent-docs/week-32.md"
.\remote.ps1 -Put "docs\specs\week-33.md /tmp/agent-docs/week-33.md"
.\remote.ps1 -Put "docs\specs\week-34.md /tmp/agent-docs/week-34.md"
.\remote.ps1 -Put "docs\api\week-34-api.md /tmp/agent-docs/week-34-api.md"
.\remote.ps1 -Put "docs\deploy\week-34-ops.md /tmp/agent-docs/week-34-ops.md"

# 2) 文本入库 + 平台绑定导入/对账 + 一次问答自检
powershell -NoProfile -ExecutionPolicy Bypass -File .\remote.ps1 -Script .\deploy\app\cloud-week34-seed-agent-docs.sh

# 3) 单独提问（问题写文件，避免引号转义）
"这个项目有哪些前端页面？" | Out-File -Encoding utf8 "$env:TEMP\question.txt"
.\remote.ps1 -Put "$env:TEMP\question.txt /tmp/agent-docs/question.txt"
powershell -NoProfile -ExecutionPolicy Bypass -File .\remote.ps1 -Script .\deploy\app\cloud-week34-ask.sh
```

结果（2026-12-12）：知识库 `项目原理与文档`（kb id=9），7 篇文档、97 个切片、1024 维；
平台绑定 `ACTIVE`；问答命中 4 条切片、引用带文档名。

### 8.1 问答模型与答案清洗（必须配）

| 配置 | 值 | 原因 |
|------|----|------|
| `PLATFORM_KNOWLEDGE_MODEL` | `deepseek-chat` | 推理模型（deepseek-v4-pro）会把思考过程写进正文，答案变成"我们需要回答用户问题…" |
| `INGEST_CLEAN_MODEL` | `deepseek-chat` | W33 P1 收口：入库清洗用非推理模型，输出更稳 |

平台侧还加了兜底：`KnowledgeAnswerSanitizer` 剥掉思考段；整篇都是思考时降级为原文摘录（`degraded=true`）。
发布脚本：`deploy/app/cloud-week34-qa-fix.sh`（平台 jar + 两个环境变量 + 重启企业服务，失败自动回滚）。

已知限制：切片 500 字，长表格/页面清单会被截断，答案会写"文档未说明"；如需更细粒度，
后续可做分块预览/编辑或按文档类型调整 chunk。

## 9. 已知限制

- 扫描器是**单机 `@Scheduled`**：多实例部署会各自扫描，靠 `resetForRetry` 的条件更新避免重复执行，
  但会多一次空轮询；上多实例前建议先改为外部分布式锁（本周不做）；
- `ingest_job_batch` 无 TTL：OCR 整步成功时会立即删除；若作业一直失败则保留断点（体积≈OCR 文本）；
- 厂商 429 但无 `Retry-After` 时按 5m/15m/1h 退避，页面只显示"自动重试时间"，不显示厂商建议；
- 备用 OCR/embedding 供应商仍未接入（只支持显式配置切换，不做自动兜底）。
