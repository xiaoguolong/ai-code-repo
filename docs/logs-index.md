# 日志归档索引

> 约定：根目录不再堆放 `target-*.log`；所有运行/测试/验收日志统一放到 `logs/`。
> `logs/` 已被 `.gitignore` 忽略（日志体积大、含环境输出），**本索引文件入库**，用于说明目录与证据位置。

## 1. 目录结构

```text
logs/
├── week-20/
│   ├── test/            # 第 20 周根聚合/模块测试
│   └── diagnostics/     # baseline / pair 等按日期归入的诊断日志
├── week-21/
│   ├── test/            # 第 21 周根聚合/模块测试
│   └── postgres/        # 第 21 周真实 PostgreSQL 迁移/启动验证
├── week-22/
│   └── test/            # 第 22 周根聚合测试
├── week-23/
│   ├── test/            # 本地根聚合 / 专项 / 复验
│   ├── deploy/          # V6/V7 发布、备份
│   ├── migration/       # 迁移前巡检、迁移后版本/角色/tenant 校验
│   ├── acceptance/      # 云端 HITL / 批次 2 / 回归验收
│   └── commit/          # 提交输出
├── week-24/
│   └── test/            # 第 24 周根聚合测试（885 用例 + V8 首次迁移）
├── week-25/
│   └── test/            # 第 25 周模块/根聚合测试（924 用例 + V9 首次迁移）
├── week-26/
│   ├── test/            # 收口前后根聚合 + 打包
│   ├── migration/       # 巡检/备份/pgvector 切换/collation/V6/V8V9/演练/TTL/最终状态
│   ├── deploy/          # 配置对齐、两模块发布、演示数据、故障现场
│   ├── acceptance/      # week24 / week25 / 三 Agent 回归
│   └── diagnose/        # 验收脚本与指标抓取缺陷的定位证据
├── week-27/
│   ├── test/            # 第 27 周新增用例 / platform 全量 / 根聚合（971 用例 + V10 首次迁移）
│   ├── deploy/          # 巡检、备份、enterprise/platform 发布
│   └── acceptance/      # 对账/提醒/问答/指标、配置恢复、终检
├── week-28/
│   ├── test/            # 第 28 周 platform 全量 / 根聚合（990 用例 + V11 首次迁移）
│   ├── deploy/          # 巡检、备份、platform 发布
│   └── acceptance/      # 停用/恢复/重启 seed/审计
├── week-29/             # 前端构建/单测/UI 冒烟/nginx 安装/部署
│   └── deployed/        # 云端部署版冒烟截图
├── week-30/
│   ├── ci/              # tools/web-ci.ps1 日志
│   ├── enterprise/      # 企业页冒烟与截图
│   └── platform/        # 平台部署版回归
└── legacy/
    └── 2026-10-06/      # 早期未按周命名的 all/gw/plat/package 日志
```

命名保持原文件名，便于与实现日志、聊天记录中的引用一一对应；新日志建议：

```text
logs/week-<NN>/<test|deploy|migration|acceptance|commit>/target-week<NN>-<用途>.log
```

## 2. 第 23 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-23/test/target-week23-baseline.log` | 改代码前基线：726 用例全绿 |
| `logs/week-23/test/target-week23-full.log` | 批次 1 后根聚合：777 全绿 + H2 V6 |
| `logs/week-23/test/target-week23-final3.log` | 批次 1 重构后最终回归：777 全绿 |
| `logs/week-23/test/target-week23-batch2-full.log` | 批次 2 后根聚合：798 全绿 + H2 V7 |
| `logs/week-23/test/target-week23-verify-local.log` | 上线后复验：798 全绿、H2 首次应用 7 个迁移 |
| `logs/week-23/deploy/target-week23-deploy.log` | 云端 V6 发布（平台 jar 切换/健康检查） |
| `logs/week-23/deploy/target-week23-b2-deploy-platform.log` | 云端 V7 平台发布 |
| `logs/week-23/deploy/target-week23-b2-deploy-enterprise.log` | enterprise 批次 2 发布 |
| `logs/week-23/deploy/target-week23-b2-backup.log` | V7 前角色四表/执行记录/用户/历史表备份 |
| `logs/week-23/deploy/target-week23-memory-tune.log` | 停 Langfuse web/worker + 降 OAP/UI 堆的前后内存对比 |
| `logs/week-23/deploy/target-week23-memory-tune-langfuse-off.log` | platform 关闭 Langfuse 导出并重启 |
| `logs/week-23/migration/target-week23-cloud-precheck-after3.log` | V6 后：5 条记忆、向量来源、审批/审计 |
| `logs/week-23/migration/target-week23-b2-check.log` | V7 后：default/hospital-b 各 3 角色、执行 tenant 一致 |
| `logs/week-23/migration/target-week23-verify-precheck.log` | 上线后只读巡检（V7 + 资源） |
| `logs/week-23/migration/target-week23-verify-b2check.log` | 上线后角色租户/执行 tenant 复验 |
| `logs/week-23/acceptance/target-week23-cloud-accept.log` | V6 后 HITL 验收 PASS=21 |
| `logs/week-23/acceptance/target-week23-b2-accept.log` | 批次 2 验收 PASS=19（含 409/503） |
| `logs/week-23/acceptance/target-week23-b2-regression-hanitl.log` | V7 后 HITL 回归 PASS=21 |
| `logs/week-23/acceptance/target-week23-verify-hitl.log` | 上线后复验 HITL PASS=21（1807 tokens） |
| `logs/week-23/acceptance/target-week23-verify-b2accept.log` | 上线后复验批次 2 PASS=19 |
| `logs/week-23/commit/target-week23-commit.log` | 主提交 `ee55466` 输出 |
| `logs/week-23/commit/target-week23-verify-commit.log` | 验收记录提交 `723073b` 输出 |

## 3. 第 24 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-24/test/target-week24-full.log` | 根聚合 **885** 全绿（ai-core 90 / enterprise 55 / patient 21 / platform 619 / gateway 100），BUILD SUCCESS |
| 同上（`09:48:48` 行） | V8 首次启动 `Successfully applied 8 migrations ... now at version v8`，后续上下文只校验 |
| 同上（`platform` 模块段） | 本周新增 86 例：运营统计/异常/日报、随访计划/任务/状态机/提醒、审批联动、对账、Gauge |

> 云端发布（V8 真库 + `cloud-accept-week24.sh`）尚未执行；执行后按
> `docs/deploy/week-24-ops.md` 第 2–3 节补 `logs/week-24/deploy/`、`migration/`、`acceptance/`。

## 4. 第 25 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-25/test/target-week25-full.log` | 根聚合 **924** 全绿（ai-core 90 / enterprise 65 / patient 21 / platform 648 / gateway 100），BUILD SUCCESS |
| 同上（`10:27:42` 行） | V9 首次启动 `Successfully applied 9 migrations ... now at version v9` |

> 云端 pgvector、V6 补跑与 `cloud-accept-week25.sh` 已在**第 26 周**执行完成，证据见下一节。

## 5. 第 26 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-26/test/target-week26-baseline.log` | 变更前基线（924 全绿；首次因沙箱 ACL 失败，属环境问题） |
| `logs/week-26/test/target-week26-final.log` | 收口后根聚合 **924** 全绿，BUILD SUCCESS |
| `logs/week-26/test/target-week26-package*.log` | enterprise / platform 打包成功 |
| `logs/week-26/migration/target-week26-precheck*.log` | 变更前巡检：Flyway `1–7`、V6 跳过、无 pgvector、无令牌 |
| `logs/week-26/migration/target-week26-backup.log` | 两库 dump + jar + .env 备份（170MB） |
| `logs/week-26/migration/target-week26-pgvector-switch.log` | 换 `pgvector/pgvector:pg16`，数据行数不变，`CREATE EXTENSION` → 0.8.7 |
| `logs/week-26/migration/target-week26-collation-fix.log` + `...template-collation.log` | 4 库刷新 + REINDEX；补刷 `template1` 后建库冒烟通过 |
| `logs/week-26/migration/target-week26-v6-check.log` | V6 `[out of order]` 应用成功；`document_chunk` + hnsw；重启只校验 |
| `logs/week-26/migration/target-week26-v8v9-check.log` | 平台 `applied 2 migrations ... now at version v9`；V8/V9 表与索引 |
| `logs/week-26/deploy/target-week26-env.log` | 两侧令牌对齐（sha256 指纹）、Flyway/向量存储配置 |
| `logs/week-26/deploy/target-week26-deploy-enterprise*.log` | 第一次发布失败并自动回滚；补 `out-of-order` 后发布成功 |
| `logs/week-26/deploy/target-week26-deploy-platform.log` | 平台发布成功（健康 200） |
| `logs/week-26/deploy/target-week26-seed.log` | 企业侧 `kb=1 doc=1 chunk=2`、1024 维 |
| `logs/week-26/acceptance/target-week26-accept-week24c.log` | week24 验收 **PASS=23 FAIL=0**（修复后） |
| `logs/week-26/acceptance/target-week26-accept-week25.log` | week25 验收 **PASS=13 FAIL=0**（hitCount=2、citations=2） |
| `logs/week-26/acceptance/target-week26-regression.log` | 三 Agent + 404/429 回归 **PASS=8 FAIL=0** |
| `logs/week-26/migration/target-week26-drill*.log` | TD-04 演练：两库 PASS，生产行数不变，RTO=2s |
| `logs/week-26/migration/target-week26-ttl-backfill.log` | TD-05：5 行 NULL → 90 天，`null=0` |
| `logs/week-26/migration/target-week26-final-state.log` | 收口后服务/迁移/数据/配置/资源快照 |
| `logs/week-26/diagnose/target-week26-probe-*.log` | 4 个脚本缺陷的定位证据（pipefail/SIGPIPE、double-parse、指标、模板库） |

> 归档约定：`logs/week-26/{test,migration,deploy,acceptance,diagnose}/`。
> 本周日志含一次**数据库密码误打印**，该行已在本机替换为 `***REDACTED***`；`logs/` 不入库。

## 6. 第 27 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-27/test/target-week27-new-tests.log` | 新增用例过滤集 **69** 全绿（对账/提醒/指标/工具/知识库） |
| `logs/week-27/test/target-week27-enterprise-tests.log` | enterprise 内部知识库 **15** 全绿（含按企业用户列库、参数互斥） |
| `logs/week-27/test/target-week27-platform-full2.log` | platform 全量 **690** 全绿（Week 26 基线 648，+42）；首次 V10 迁移 |
| `logs/week-27/test/target-week27-full.log` | 根聚合 **971** 全绿（Week 26 基线 924，+47） |
| `logs/week-27/deploy/target-week27-precheck.log` | 变更前：平台 v9、无 V10 对象、绑定 1 条、无待审、令牌一致 |
| `logs/week-27/deploy/target-week27-backup.log` | 备份 `week27-20261025-145732`（171MB，两库 dump 非空） |
| `logs/week-27/deploy/target-week27-deploy-enterprise.log` | enterprise 14:59:15 发布，401 健康判据通过 |
| `logs/week-27/deploy/target-week27-deploy-platform.log` | platform 15:01:32 发布，health 200 |
| `logs/week-27/acceptance/target-week27-accept.log` | 对账 `updated=1/failed=0`、提醒视图、问答 `hitCount=2/citations=2`、指标（PASS=28） |
| `logs/week-27/acceptance/target-week27-reminder-metrics-check.log` | 15:04:00 提醒 `count=1` + 审计 + 指标 =1，审批仍 PENDING |
| `logs/week-27/acceptance/target-week27-cleanup-restore.log` | `created_at` 复原、临时 cron 移除、`.env` 与备份一致 |
| `logs/week-27/acceptance/target-week27-postcheck.log` | 终检 **PASS=29 FAIL=0** |

> 云端已于 2026-10-25 执行完成；过程与回滚见 `docs/deploy/week-27-ops.md`。
> 第 27 周没有单独的 migration 日志：V10 在 platform 发布日志中（`now at version v10`）。

## 7. 第 28 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-28/test/target-week28-platform-full.log` | platform **709** 全绿（Week 27 基线 690，+19）；首次 V11 迁移 |
| `logs/week-28/test/target-week28-full.log` | 根聚合 **990** 全绿（Week 27 基线 971，+19） |
| `logs/week-28/deploy/target-week28-precheck.log` | 变更前：v10、无 `disabled_at`、4 用户、服务 active |
| `logs/week-28/deploy/target-week28-backup.log` | 备份 `week28-20261025-160902`（95M，dump 非空） |
| `logs/week-28/deploy/target-week28-deploy-platform.log` | platform 16:20:25 发布，health 200 |
| `logs/week-28/acceptance/target-week28-accept.log` | 停用/旧 token/重启 seed/恢复/审计 **PASS=17 FAIL=0** |

> 云端 V11 已于 2026-10-25 执行完成；回滚与脚本见 `deploy/app/cloud-week28-*.sh`。

## 8. 第 29 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-29/frontend-install.log` | pnpm 依赖安装（core-js postinstall 被忽略，属预期） |
| `logs/week-29/ui-smoke2.log` | 本地 dev UI 冒烟 **PASS=7 FAIL=0**，无 console error |
| `logs/week-29/ui-smoke-deployed.log` | 云端部署版（nginx）冒烟 **PASS=7 FAIL=0** |
| `logs/week-29/ui-smoke-operator.log` | operator：knowledge-qa（1567 tokens）+ followup |
| `logs/week-29/ui-smoke-approval.log` | 审批详情 → 拒绝 → 确定 成功 |
| `logs/week-29/target-week29-nginx-check.log` | 变更前：nginx 未装、80 空闲、无 web 目录 |
| `logs/week-29/target-week29-install-nginx.log` | 安装 nginx 1.18.0 并启动 |
| `logs/week-29/target-week29-deploy-web.log` | 静态包解压、nginx 配置、trust-forwarded-for、健康检查 |
| `logs/week-29/smoke-01..09*.png`、`deployed/` | 工作台/Agent/审批/知识库/用户/viewer 截图 |

> 云端入口 `http://HOST/` 实测 200；仅 HTTP，TLS/域名未做。
> 后端本周未改 Java，沿用 Week 28 根聚合 **990**。

## 9. 第 30 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-30/ci-console.log`、`ci/web-ci-*.log` | 一键 CI：typecheck 0 / Vitest 11 / build 成功 |
| `logs/week-30/ui-smoke-enterprise.log` | 企业页 **PASS=9 FAIL=0**（建库/入库/删文档/删库/401 隔离） |
| `logs/week-30/enterprise/enterprise-page.png` | 企业知识库页布局 |
| `logs/week-30/ui-smoke-platform.log` | 平台部署版回归 **PASS=8 FAIL=0**（含 viewer 企业页拦截） |
| `logs/week-30/target-week30-deploy-web.log` | 企业页构建部署、平台 health 200 |
| `logs/week-30/target-week30-nginx-reload.log` | nginx 改为只代理 `/ent/api/` |

> 企业冒烟临时库已清理（既有库 1 / 文档 1 未变）；云端 `/ent/knowledge` 200。
> 后端本周无 Java 改动，沿用 Week 28 根聚合 **990**。

## 10. 第 31 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-31/aicore-test.log` | ai-core **108** 用例全绿（流式契约/原生 SSE/取消/PII 结构化脱敏） |
| `logs/week-31/platform-test.log` | 平台 **734** 用例全绿（SSE 预检/事件/取消/统计） |
| `logs/week-31/root-test.log` | 根聚合 **1033** 全绿（ai-core 108 / enterprise 70 / patient 21 / platform 734 / gateway 100） |
| `logs/week-31/sse-http.log` | MockMvc SSE 主链路：`meta → delta → final`、final.traceId 非空 |
| `logs/week-31/web-ci.log` | 前端 typecheck 0 / Vitest **23** / build 成功 |

> 云端已发布并执行 `cloud-accept-week31.sh`：**PASS=15 FAIL=0**（首字知识库 **1225ms**、nginx **1125ms**、
> 患者分析 **1075ms**；COMPLETED/PENDING_APPROVAL/CANCELLED/同步回归/指标/无 RUNNING 全过）。
> 根因与最终链路（原生 SSE + Simple factory + 逐帧 flush）见 `notes/impl-logs/week-31.md` 7.3。

## 11. 早期日志
| 目录 | 内容 |
|------|------|
| `logs/week-20/test/` | `target-week20-full/full2/final` + 平台/网关分模块测试 |
| `logs/week-20/diagnostics/` | `target-baseline-test`、`target-pair`（按文件时间归入第 20 周） |
| `logs/week-21/test/` | `target-week21-full/final/final2` |
| `logs/week-21/postgres/` | `target-week21-pg..pg5`（真实 PostgreSQL 验证） |
| `logs/week-22/test/` | `target-week22-full/final/final2/final3` |
| `logs/legacy/2026-10-06/` | 早期 `all/gw/plat/package` 测试日志 |

## 12. 维护规则

1. 新日志按周/类别归档，**不要再写仓库根目录**；
2. 日志不得包含真实密钥、密码、完整 Prompt 或患者隐私正文；
3. 需要长期引用的结论写进 `notes/impl-logs/week-XX.md`，日志只作为原始证据；
4. `logs/` 不入库；如换机器需要保留，单独打包或上传对象存储。
## 11. 第 32 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-32/root-test.log` | 根聚合 **1041** 全绿（ai-core 108 / enterprise 78 / patient 21 / platform 734 / gateway 100） |
| `logs/week-32/enterprise-test.log` | enterprise **78** 全绿（新增 V8 作业/步骤 upsert 4、流水线 4） |

> 前端 `tools/web-ci.ps1` 全绿（typecheck 0 / Vitest 23 / build）。真机验收 **PASS**：20 页 PDF 入库成功
> （千帆单次 10 页、chunk 40），clean prompt 原文 + 3948/7120 token，重复上传幂等、文本入库回归正常；
> 发布/回滚/验收步骤见 `docs/deploy/week-32-ops.md`。
## 12. 第 33 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-33/root-test.log` | 根聚合 **1066** 全绿（ai-core 108 / enterprise 103 / patient 21 / platform 734 / gateway 100） |
| `logs/week-33/enterprise-test.log` | enterprise **103** 全绿（分批拆分/契约/恢复/清理 prompt/OCR 退避） |

> 前端 `tools/web-ci.ps1` 全绿（typecheck 0 / Vitest 23 / build）。
> 真机 **PASS**：20 页 PDF → `pageCount=20`、`分批=3`、59 块；clean prompt 8697/13312 token；
> 指标 `ingest_job_total` / `ingest_step_duration_seconds` 可见。
## 13. 第 34 周关键日志

| 日志 | 证明什么 |
|------|----------|
| `logs/week-34/test/target-week34-baseline.log` | 变更前基线 **1066** 全绿（ai-core 108 / enterprise 103 / patient 21 / platform 734 / gateway 100） |
| `logs/week-34/test/target-week34-enterprise-2.log` | 首次跑 enterprise：2 例批次续跑用例失败（模拟方式问题）与修复依据 |
| `logs/week-34/test/target-week34-enterprise-3.log` | enterprise **120** + ai-core **113** 全绿；V9 `now at version v9` |
| `logs/week-34/test/target-week34-full.log` | 根聚合 **1092** 全绿（ai-core 113 / enterprise 124 / patient 21 / platform 734 / gateway 100） |
| `logs/week-34/ci/typecheck*.log` / `test*.log` / `build*.log` | 前端 typecheck 0 / Vitest **27** / build 成功（首次与视图微调后两次均绿） |
| `logs/week-34/ci/*-hiw.log` | 追加「Agent 原理页」：typecheck 0 / Vitest **33**（+6）/ build 成功 |
| `logs/week-34/acceptance/target-week34-cloud-check.log` | 云端一键只读验收 **PASS=8 FAIL=0**（审计接口 403/200、V9、4 列 + 2 表、页面 200） |
| `logs/week-34/acceptance/target-week34-seed-docs.log` | 首次入库：kb id=9、7 篇 + 97 切片；平台绑定最初 401（脚本 header 用错） |
| `logs/week-34/acceptance/target-week34-seed-docs2.log` | 修复后：绑定 `ACTIVE`、问答 `hitCount=4`，答案仍含思考过程（缺陷证据） |
| `logs/week-34/acceptance/target-week34-qa-fix-deploy.log` | 平台 jar 发布（health 200）+ `PLATFORM_KNOWLEDGE_MODEL`/`INGEST_CLEAN_MODEL` 落盘 |
| `logs/week-34/test/target-week34-platform-qa.log` | 平台 **742** 全绿（新增 `KnowledgeAnswerSanitizerTest` 6、`KnowledgeQaAgentTest` +2） |
| `logs/week-34/test/target-week34-full2.log` | 修复后根聚合 **1100** 全绿（ai-core 113 / enterprise 124 / patient 21 / platform 742 / gateway 100） |

> 2026-12-12 16:34 已发布 enterprise jar + web（`app.jar.prev` / `web.prev` 可回滚）；
> 真实 429 → 自动重跑演练待配额耗尽时补做，证据补到 `logs/week-34/acceptance/`。

> 真机 429 → 自动重试演练待发布后执行，证据补到 `logs/week-34/acceptance/`；
> 步骤与 PromQL 见 `docs/deploy/week-34-ops.md`。
