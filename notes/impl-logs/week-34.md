# Week 34 实现日志：额度耗尽可自愈 + W33 遗留 P1

> 计划：`docs/specs/week-34.md`（由 `week-34-candidates.md` 升格）；基线：W33 收盘（根聚合 1066）。
> 状态：**本地完成（2026-12-12）**：代码/单测/前端 CI 全绿；真机 429 演练待发布后执行。

## 1. 交付

| 项 | 文件 | 说明 |
|----|------|------|
| 额度异常 | `ai-core` `OcrQuotaExceededException` + `PaddleOcrVlAdapter` | 429 一律额度；403 含 quota/额度/配额等措辞也算；解析 `Retry-After`（秒/HTTP 日期） |
| V9 迁移 | `db/migration/V9__ingest_retry_audit.sql` | `ingest_job` 加 4 列；`ingest_job_batch`（断点）；`ingest_admin_audit`（治理）；2 个索引 |
| 领域模型 | `IngestFailureCode` / `IngestFailureInfo` / `IngestJobBatch` / `IngestAdminAudit` | 失败分类、重试元数据、批次断点、审计条目 |
| 流水线 | `IngestPipeline` | 分类落 `error_code`；额度按 5m/15m/1h 排期（厂商值优先、封顶 180m）；OCR 按批续跑；OCR/清洗产物即落库；指标 |
| 扫描器 | `IngestRetryScheduler` + `RetryDueIngestJobsUseCase` | 60s 固定延迟；`resetForRetry` 条件更新抢执行权；入队被拒重排 5 分钟 |
| 手动重试 | `IngestPipeline.retry` | 清空排期/错误并**重置** `retry_count`（人工介入视为重新开始） |
| 治理审计 | `PurgeIngestPromptUseCase` + `JdbcIngestAdminAuditAdapter` + `AdminIngestJobController` | 新增 `GET /admin/ingest-jobs/audit`；actor=令牌 sha256 前 8 位 |
| 接口 | `IngestJobSummaryDto` / `IngestJobDetailDto` | 新增 `errorCode` / `retryCount` / `retryAfterSeconds` / `nextRetryAt` |
| 前端 | `EnterpriseKnowledgeView.vue` / `KnowledgeView.vue` / `utils/format.ts` / `types.ts` | 额度横幅 + "重试 HH:mm" + 15s 慢轮询；admin 导入顺序指引；顺手修复 `types.ts` 的历史乱码注释 |
| 配置 | `application.yml` / `.env.example` | `ingest.*` 显式占位（含 `INGEST_CLEAN_MODEL=deepseek-chat` 生产建议） |

## 2. 关键设计

1. **只有额度耗尽自动重试**：`IngestFailureCode.retryableByDelay()` 仅 `QUOTA_EXHAUSTED`；
   普通 500/清洗失败保持人工语义，避免把非配额故障放大成自动风暴。
2. **厂商 `Retry-After` 优先但封顶**：厂商说等 1 小时就等 1 小时（`retry_after_seconds` 落库供页面展示），
   但不允许超过 `ingest.retry-max-delay-minutes=180`。
3. **预算跨进程保留**：`retry_count` 落库；`running()` 只清错误/排期，不清计数，避免重启后无限重试。
4. **并发安全**：`resetForRetry` 用 `status='FAILED' AND next_retry_at IS NOT NULL` 条件更新，
   扫描器与人工重试同时到达时只有一方拿到执行权。
5. **按批续跑**：批次成功即写入 `ingest_job_batch`（页区间 + markdown）；重试时按"批号 + 页区间"匹配复用，
   页区间不匹配（改了 `ocr-batch-pages`）不复用；OCR 整步成功后立即删断点。
6. **顺手修掉 W32 的隐性缺陷**：原先 OCR/清洗产物只在作业终态落库，中途失败后重试必然重跑 OCR
   （与 W32 文档"重试跳过 OCR"不符）。本周改为每步成功即 `jobs.update`，并有单测覆盖
   （`persistsOcrMarkdownSoLaterFailuresSkipOcrOnRetry`）。

## 3. RED / 失败尝试（如实记录）

| 尝试 | 结果 | 处理 |
|------|------|------|
| 首次 `test-compile`（ai-core） | `mapError` 未声明 `IOException`（`ClientHttpResponse.getStatusCode` 抛受检异常） | 方法加 `throws IOException`，测试方法加 `throws Exception` |
| 首次 enterprise 编译 | 重写流水线时漏了 `java.util.Base64` import | 补 import |
| 首次 `IngestPipelineTest` 运行 | 2 例失败：批次续跑用例里 `failBatchNo` 只失败 1 次，被批内 3 次重试自愈（作业反而成功） | 改为 `failCalls={3,4,5}`（模拟整批 3 次都失败），断言调用数与"复用批次=2/0" |
| 直接 `mvn -pl apps/enterprise-...` | 找不到 `OcrQuotaExceededException`（模块用仓库里的旧 ai-core jar） | 改用 `-pl ... -am` 走 reactor |

## 4. 验证

| 范围 | 结果 |
|------|------|
| 根聚合 | **1092** 全绿（ai-core 113 / enterprise 124 / patient 21 / platform 734 / gateway 100），BUILD SUCCESS |
| ai-core 新增 | 5 例（类内共 7 例）：429/403 配额/500/`Retry-After` 秒与日期/非法值 |
| enterprise 新增 | 21 例：流水线 +8（额度分类、退避、自动重试成功/预算耗尽、人工清零、批次复用 2、产物落库）、
适配器 +4（失败元数据、历史行默认值、到期查询+条件重置、批次 upsert/删除）、审计适配器 1、清除用例 4、运维契约 4 |
| 迁移 | H2 `Successfully applied 8 migrations ... now at version v9`（含 V9） |
| 前端 | typecheck 0 / Vitest **27**（+4）/ build 成功（`logs/week-34/ci/typecheck2.log` 等；
本机 PowerShell 执行策略禁止直接跑 `tools/web-ci.ps1`，按脚本内等价三步 `typecheck → test → build` 执行） |
| 真机 | **PASS=8 FAIL=0**（2026-12-12 16:36；见第 5 节） |

## 5. 线上发布（2026-12-12 16:34，PASS）

| 步骤 | 结果 |
|------|------|
| 打包 | `run-maven-jdk17.ps1 -DskipTests package` → 39,667,147 bytes（**注意**：直接用系统 `mvn` 会因 Maven 自身跑在 JDK8 导致 repackage 失败，必须用仓库脚本） |
| enterprise 发布 | 备份 `app.jar.prev` → 重启 → `ent_me_status=401`；Flyway **`now at version v9`**（真实 PostgreSQL 16.15） |
| 前端发布 | `/opt/ai-code/web` 换包（保留 `.prev`），`ent_page=200`；产物含 `导入顺序` / `上游额度不足` 字样 |
| 一键验收 | `deploy/app/cloud-week34-check.sh` → **PASS=8 FAIL=0**：审计接口 403/200、V9、4 列 + 2 表、历史行无 NULL、页面 200 |
| 线上地址 | 平台 `http://118.195.208.210/`、企业页 `http://118.195.208.210/ent/knowledge` |

> 当前库内 `quota_jobs=0 scheduled_retries=0`：真实 429 需要厂商配额再次耗尽才会自然出现，
> 页面额度横幅与"到点自动重跑"仍需一次真实演练（见下方第 1 条）。

## 6. 遗留与下周输入

1. 真实 429 演练：把 `OCR_API_KEY` 指向一个额度为 0 的 key（或临时改 base-url），验证
   `QUOTA_EXHAUSTED` + `next_retry_at` + 到点自动重跑；录 `ingest_quota_exhausted_total` 截图；
2. 多实例部署前需要把扫描器改成外部分布式锁（当前单机 `@Scheduled`，多实例会多一轮空扫描，幂等但浪费）；
3. `ingest_job_batch` 无 TTL（OCR 成功即删；长期失败作业会保留断点，体积≈OCR 文本）；
4. 备用 OCR/embedding 供应商仍只做**显式配置切换**，自动兜底按用户口径不做。

## 7. 追加交付（2026-12-12 17:53）：Agent 工程原理页

用户反馈"不清楚 Agent 工程怎么运作 / 这个项目是怎么实现的"，追加（不属 W34 规格范围）：

| 项 | 文件 | 说明 |
|----|------|------|
| 原理页 | `apps/web/src/views/HowItWorksView.vue` | 五阶段原理 + 工具装饰器链 + 六机制 + 代码地图 + 周次；可现场跑 7 个 Agent 并展示执行记录/阶段/轨迹/原始 JSON |
| 轨迹解析 | `apps/web/src/utils/agentTrace.ts` | 兼容 `{agent}` / `{step}` / `{tool}` 三种 steps 结构；终态 → 阶段状态；耗时 |
| 路由/菜单 | `router/index.ts`、`utils/permissions.ts`、`AppLayout.vue` | `/how-it-works`，所有角色可见（viewer 只读、运行按钮禁用） |
| 说明文档 | `docs/agent-internals.md` | 调用链 mermaid、三种运行时、工具咽喉点、记忆/HITL、代码地图、演示数据 |

门禁：typecheck 0 / Vitest **33**（+6）/ build 成功；云端 `/how-it-works` 200
（`logs/week-34/ci/*-hiw.log`）。

## 8. 追加交付（2026-12-12 19:40）：原理文档入库 + 问答质量修复

用户要求"把这些录进知识库、有问题可以问它"。已录入并绑定，过程中发现并修掉一个**答案质量缺陷**。

### 8.1 入库与绑定

| 项 | 结果 |
|----|------|
| 知识库 | `项目原理与文档`（企业端 **kb id=9**，新建） |
| 文档 | 7 篇：项目总览、Agent 运行原理、W32/W33/W34 规格、W34 接口、W34 运维 |
| 切片 | 16 + 11 + 19 + 9 + 7 + 11 + 24 = **97 个切片**（1024 维，逐块向量化） |
| 平台绑定 | `imported=1 updated=2`、`reconcile checked=3`、`syncStatus=ACTIVE` |
| 脚本 | `cloud-week34-seed-agent-docs.sh`（幂等；`FORCE=1` 重录）、`cloud-week34-ask.sh`（只读提问） |

### 8.2 缺陷：检索问答把"思考过程"当答案

首次自检（问题：Agent 运行分为哪几个阶段）返回的是：

```text
我们需要回答用户问题。我们需要仅用检索片段内容。问题：… 片段 15 和片段 1、片段 4 提供了一些内容。…
```

原因有两层：

1. 平台 `LLM_MODEL=deepseek-v4-pro` 是**推理模型**，会把 chain-of-thought 写进 `content`；
2. `OpenAiChatResponseMapper` 在 `content` 为空时会**回退取 `reasoning_content`**
   （`libs/ai-core/.../OpenAiChatResponseMapper.java:43`、`:99`），也就是说"只有思考"的响应会被当成正文。

修复（本次）：

- 知识库问答单独配模型：`PLATFORM_KNOWLEDGE_MODEL=deepseek-chat`（实测该端点把 deepseek-chat 路由到
  `deepseek-flash`，非推理、`content` 正常）；新增 `platform.knowledge.model` 配置项；
- 新增 `KnowledgeAnswerSanitizer`：行首「结论：/答案：」取终答；否则丢弃开头思考段；整篇思考 → 空 → 降级原文摘录；
- 检索上下文改为**带文档名**（`[1] 《文档名》第 N 片段：…`），回答引用可落到 `[文档名 第N片段]`；
- prompt 收紧：禁止输出思考/复述题目，引用格式显式给出；
- 顺带把 W33 P1 的清洗模型落到生产：`INGEST_CLEAN_MODEL=deepseek-chat`（企业端重启生效）。

### 8.3 修复后实测（线上）

| 问题 | 结果 |
|------|------|
| 这个项目的 Agent 运行分为哪几个阶段？各自做什么？ | 五阶段 + 每阶段职责，引用 `[Agent 运行原理… 第1片段]`，1448 token |
| 这个项目有哪些前端页面？ | 列出 `/login`/`/`/`/agents/…`/`/ent/knowledge` 等，长表格截断处写"文档未说明" |
| 知识库问答为什么要先检索再生成？ | RAG 链路 + 0 命中不调模型 + 降级策略，引用 3 条 |
| 额度耗尽后系统怎么处理？ | 分类/退避/指标/人工入口四段，引用 W34 两篇 |

门禁：平台 **742** 全绿（+8：`KnowledgeAnswerSanitizerTest` 6、`KnowledgeQaAgentTest` +2）、
ai-core **113**、根聚合 **1100** 全绿；线上 `model=deepseek-flash`、`hitCount=4`、`citations=4`、`degraded=false`。

### 8.4 仍未做（下周输入）

1. **`reasoning_content` 回退**仍是全局行为：其它 Agent（患者报告、运营日报、入库清洗）在推理模型
   只返回思考时，仍可能把思考当正文。建议给 `ChatResult` 加 `fromReasoning` 标记，消费者据此降级
   （本次为控制影响面只修了知识库问答；入库清洗已用非推理模型规避）；
2. 流式问答的 delta 无法撤回：若把推理模型改回来，浏览器会先看到思考过程，最终记录才是清洗后的答案；
3. 切片 500 字对"页面清单/表格"这类内容偏大，回答会截断；后续可做分块预览/按文档类型调 chunk。
